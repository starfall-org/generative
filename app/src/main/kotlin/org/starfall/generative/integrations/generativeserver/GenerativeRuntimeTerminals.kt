package org.starfall.generative.integrations.generativeserver

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.starfall.generative.shared.model.remote.RemoteTerminalSession
import org.starfall.generative.shared.model.remote.RuntimeTerminalEntry
import org.starfall.generative.shared.model.remote.RuntimeTerminals

/** Uses the bounded terminal.read cursor over the runtime's selected transport. */
internal class GenerativeRuntimeTerminals(
    private val client: suspend () -> GenerativeServerClient,
    private val directory: String?,
    private val deleteOperation: String,
) : RuntimeTerminals {
    override suspend fun list(): List<RuntimeTerminalEntry> = request { api ->
        api.terminalRequest("terminal.list").getValue("terminals").jsonArray.map { element ->
            val entry = element.jsonObject
            RuntimeTerminalEntry(
                id = entry.terminalId(),
                running = entry.getValue("running").jsonPrimitive.booleanOrNull == true,
                directory = entry["pwd"]?.jsonPrimitive?.contentOrNull,
            )
        }
    }

    override suspend fun open(id: String?): RemoteTerminalSession {
        val api = GenerativeServerSessions(client())
        try {
            val terminalId = id ?: api.terminalRequest("terminal.create") {
                put("rows", 24)
                put("cols", 80)
                directory?.let { put("pwd", it) }
            }.terminalId()
            return TerminalViewer(terminalId, api)
        } catch (failure: Throwable) {
            api.close()
            throw failure
        }
    }

    override suspend fun delete(id: String) {
        try {
            request { api -> api.terminalRequest(deleteOperation) { put("terminal_id", id) } }
        } catch (failure: GenerativeServerRpcException) {
            if (failure.rpcError.code != "not_found") throw failure
        }
    }

    private suspend fun <T> request(block: suspend (GenerativeServerSessions) -> T): T {
        val api = GenerativeServerSessions(client())
        return try { block(api) } finally { api.close() }
    }

    private fun JsonObject.terminalId(): String =
        get("terminal_id")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw GenerativeServerProtocolException("Missing terminal ID")

    private class TerminalViewer(
        override val id: String,
        private val api: GenerativeServerSessions,
    ) : RemoteTerminalSession {
        private val closed = AtomicBoolean()
        private val lifetime = SupervisorJob()
        private val lease = CoroutineScope(lifetime + Dispatchers.IO).launch(start = CoroutineStart.UNDISPATCHED) {
            // Keep the framed connection leased while this viewer is attached.
            api.withConnection { awaitCancellation() }
        }
        @Volatile override var exitStatus: Int = -1
            private set
        override val isOpen: Boolean get() = !closed.get()

        override val input = object : InputStream() {
            private var offset = 0L
            private var pending = ByteArray(0).inputStream()
            private var ended = false

            override fun read(): Int {
                val byte = ByteArray(1)
                return if (read(byte, 0, 1) < 0) -1 else byte[0].toInt() and 0xff
            }

            override fun read(buffer: ByteArray, start: Int, count: Int): Int {
                if (count == 0) return 0
                while (isOpen) {
                    val bytes = pending.read(buffer, start, count)
                    if (bytes >= 0) return bytes
                    if (ended) return -1
                    val page = call("terminal.read") {
                        put("offset", offset)
                        put("max_bytes", 16 * 1024)
                        put("wait_ms", 200)
                    }
                    val first = page["offset"]?.jsonPrimitive?.longOrNull ?: throw IOException("Missing terminal offset")
                    val next = page["next_offset"]?.jsonPrimitive?.longOrNull ?: throw IOException("Missing terminal offset")
                    val data = Base64.getDecoder().decode(page.getValue("data_base64").jsonPrimitive.content)
                    if (first < offset || next < first || next - first != data.size.toLong()) {
                        throw IOException("Invalid terminal offset")
                    }
                    offset = next
                    pending = data.inputStream()
                    if (page["running"]?.jsonPrimitive?.booleanOrNull == false && data.isEmpty()) {
                        exitStatus = page["exit_code"]?.jsonPrimitive?.intOrNull ?: 0
                        ended = true
                    } else if (data.isEmpty()) {
                        runBlocking(lifetime) { delay(100) }
                    }
                }
                return -1
            }
        }

        override val output = object : OutputStream() {
            override fun write(value: Int) = write(byteArrayOf(value.toByte()))

            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                var consumed = 0
                while (consumed < length) {
                    val count = minOf(length - consumed, 16 * 1024)
                    val encoded = Base64.getEncoder().encodeToString(bytes.copyOfRange(offset + consumed, offset + consumed + count))
                    val reply = call("terminal.input") { put("data_base64", encoded) }
                    if (reply["bytes_accepted"]?.jsonPrimitive?.intOrNull != count) {
                        throw IOException("Terminal input was rejected")
                    }
                    consumed += count
                }
            }
        }

        override fun resize(columns: Int, rows: Int) {
            if (isOpen) runCatching {
                call("terminal.resize") {
                    put("rows", rows.coerceIn(10, 200))
                    put("cols", columns.coerceIn(20, 400))
                }
            }
        }

        private fun call(operation: String, body: JsonObjectBuilder.() -> Unit): JsonObject {
            if (!isOpen) throw IOException("Terminal viewer is closed")
            return runBlocking(lifetime) {
                api.terminalRequest(operation) { put("terminal_id", id); body() }
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            lifetime.cancel()
            lease.invokeOnCompletion { api.close() }
        }
    }
}
