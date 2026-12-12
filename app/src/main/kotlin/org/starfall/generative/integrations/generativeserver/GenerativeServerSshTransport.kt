package org.starfall.generative.integrations.generativeserver

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.starfall.generative.integrations.remote.RemoteMachineService
import org.starfall.generative.integrations.remote.RemoteExecStream

/** Opens a leased SSH exec stream for the common framed RPC protocol. */
class GenerativeServerSshTransport internal constructor(
    openStream: suspend (String) -> RemoteExecStream,
    identity: PairedIdentity,
) : GenerativeServerWire by GenerativeServerFramedTransport(identity, open = {
    val stream = openStream(cliCommand(STREAM_COMMAND))
    object : GenerativeServerFrameConnection {
        override suspend fun send(message: String) = frameIO {
            writeGenerativeServerFrame(stream.output, message)
        }

        override suspend fun receive() = frameIO {
            readGenerativeServerFrame(stream.input)
        }

        private suspend fun <T : Any> frameIO(operation: () -> T): T = try {
            withTimeoutOrNull(30_000) { cancellableFrameIO(stream::cancel, operation) }
                ?: throw SocketTimeoutException("Generative Server SSH frame timed out")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            withContext(NonCancellable) { delay(20) }
            val diagnostic = cleanSshDiagnostic(stream.errorText())
            if (diagnostic.isBlank() || failure.message?.contains(diagnostic) == true) throw failure
            throw IOException("${failure.message ?: "SSH stdio command failed"}: $diagnostic", failure)
        }

        override fun close() = stream.close()
    }
}) {
    constructor(
        remote: RemoteMachineService, machineId: String, identity: PairedIdentity,
    ) : this({ command ->
        remote.openExecStream(machineId.also { require(it.isNotBlank()) }, command)
    }, identity)

    companion object {
        // SSH exec shells often omit user-local and Homebrew directories from PATH.
        private val findCli = """
            export PATH="${'$'}PATH:${'$'}HOME/.local/bin:${'$'}HOME/bin:/usr/local/bin:/opt/homebrew/bin"
            cli=${'$'}(command -v generative)
        """.trimIndent()

        // The CLI owns waiting for and starting its service, including startup diagnostics.
        private const val STREAM_COMMAND = "exec \"\$cli\" stream --stdio"
        private const val CLI_READY = "generative-cli-ready\n"

        private val pairCommand = """
            $findCli
            if [ -z "${'$'}cli" ]; then
                script=${'$'}(mktemp) || exit 1
                trap 'rm -f "${'$'}script"' EXIT
                trap 'exit 1' HUP INT TERM
                curl -fsSL --proto '=https' --proto-redir '=https' \
                    https://raw.githubusercontent.com/starfall-org/generative-server/main/install.sh \
                    -o "${'$'}script" || exit 1
                INSTALL_DIR="${'$'}HOME/.local/bin" SERVERSIDE_INSTALL_SERVICE=1 sh "${'$'}script" >&2 || exit 1
                rm -f "${'$'}script"
                cli="${'$'}HOME/.local/bin/generative"
                [ -x "${'$'}cli" ] || exit 1
            fi
            printf 'generative-cli-ready\n'
            exec "${'$'}cli" pair --stdio --transport tcp
        """.trimIndent()

        private fun shellCommand(script: String) = "sh -c '${script.replace("'", "'\"'\"'")}'"

        private fun cliCommand(command: String) =
            shellCommand("$findCli\n[ -n \"\$cli\" ] || { printf 'Generative CLI not found in PATH\\n' >&2; exit 127; }\n$command")

        suspend fun pair(remote: RemoteMachineService, machineId: String): SshPairing =
            pairUsing { command -> remote.openExecStream(machineId.also { require(it.isNotBlank()) }, command) }

        internal suspend fun pairUsing(openStream: suspend (String) -> RemoteExecStream): SshPairing {
            var stderr = ""
            val response = withTimeoutOrNull(180_000) {
                openStream(shellCommand(pairCommand)).use { command ->
                    try {
                        cancellableFrameIO(command::cancel) {
                            readLimited(command.input, 16 * 1024).toString(Charsets.UTF_8)
                        }
                    } finally {
                        withContext(NonCancellable) { delay(20) }
                        stderr = command.errorText()
                    }
                }
            } ?: throw GenerativeCliSetupException(stderr)
            if (!response.startsWith(CLI_READY)) throw GenerativeCliSetupException(stderr.ifBlank { response })
            val paired = try { GenerativeServerCodec.json.decodeFromString<FramedPairing>(response.removePrefix(CLI_READY)) }
                catch (_: Exception) {
                    val diagnostic = cleanSshDiagnostic(stderr)
                    throw GenerativeServerProtocolException(
                        if (diagnostic.isBlank()) "Invalid SSH pairing response"
                        else "Invalid SSH pairing response: $diagnostic"
                    )
                }
            if (paired.protocol != 5 || paired.transport != "tcp" || paired.clientId.isBlank() ||
                paired.secret.isBlank() || paired.fingerprint.isBlank()) {
                throw GenerativeServerProtocolException("Incompatible SSH pairing response")
            }
            return SshPairing(PairedIdentity(paired.clientId, paired.secret, paired.fingerprint), paired.endpoint)
        }

        internal fun writeFrame(output: OutputStream, payload: String) = writeGenerativeServerFrame(output, payload)
        internal fun readFrame(input: InputStream): String = readGenerativeServerFrame(input)

        private fun readLimited(input: InputStream, limit: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (out.size() + count > limit) throw GenerativeServerProtocolException("SSH pairing response too large")
                out.write(buffer, 0, count)
            }
            return out.toByteArray()
        }
    }
}

internal class GenerativeCliSetupException(detail: String = "") : IOException(
    cleanSshDiagnostic(detail).let {
        if (it.isBlank()) "Generative CLI setup failed" else "Generative CLI setup failed: $it"
    }
)

private fun cleanSshDiagnostic(value: String): String =
    value.filter { it == '\n' || it == '\t' || it >= ' ' }.trim().take(1024)

class SshPairing(val identity: PairedIdentity, val endpoint: String)

@Serializable
private data class FramedPairing(val protocol: Int, @SerialName("client_id") val clientId: String,
    val secret: String, val fingerprint: String, val endpoint: String = "", val transport: String)
