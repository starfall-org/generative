package org.starfall.generative.integrations.generativeserver

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal interface GenerativeServerFrameConnection : Closeable {
    suspend fun send(message: String)
    suspend fun receive(): String
}

/** Serializes v5 framed RPCs and keeps the authenticated connection only while it is in use. */
internal class GenerativeServerFramedTransport(
    private val identity: PairedIdentity,
    private val open: suspend () -> GenerativeServerFrameConnection,
) : GenerativeServerWire {
    private val exchanges = Mutex()
    private val lifecycle = Any()
    private var connection: GenerativeServerFrameConnection? = null
    private var closed = false
    private var users = 0

    override suspend fun <T> withConnection(block: suspend () -> T): T {
        synchronized(lifecycle) { users++ }
        try {
            return block()
        } finally {
            val idle = synchronized(lifecycle) {
                if (--users == 0) connection.also { connection = null } else null
            }
            if (idle != null) withContext(NonCancellable + Dispatchers.IO) { idle.closeQuietly() }
        }
    }

    override fun close() {
        val active = synchronized(lifecycle) {
            closed = true
            connection.also { connection = null }
        }
        active?.closeQuietly()
    }

    // Authentication happens on the connection itself. This token only satisfies the wire contract.
    override fun authenticate(identity: PairedIdentity): AccessToken {
        require(identity.clientId == this.identity.clientId && identity.serverId == this.identity.serverId)
        return AccessToken("framed", 3600)
    }

    override fun rpc(token: AccessToken, request: RpcRequest): RpcReply = runBlocking { rpcAsync(token, request) }
    override fun events(token: AccessToken, sessionId: String, after: Long): List<SessionEvent> =
        runBlocking { eventsAsync(token, sessionId, after) }

    override suspend fun rpcAsync(token: AccessToken, request: RpcRequest): RpcReply = withConnection {
        exchanges.withLock { exchange(request) }
    }

    private suspend fun exchange(request: RpcRequest): RpcReply {
        val existing = synchronized(lifecycle) {
            if (closed) throw IOException("Generative Server connection closed")
            connection
        }
        val active = existing ?: open()
        try {
            if (existing == null) {
                synchronized(lifecycle) {
                    if (closed) throw IOException("Generative Server connection closed")
                    connection = active
                }
                active.send(GenerativeServerCodec.json.encodeToString(FramedAuth("auth", 5, identity.clientId, identity.secret)))
                val reply = parseFrame(active.receive())
                if (reply["type"]?.jsonPrimitive?.content != "paired" || reply["protocol"]?.jsonPrimitive?.content != "5" ||
                    reply["client_id"]?.jsonPrimitive?.content != identity.clientId) {
                    throw GenerativeServerProtocolException("Generative Server authentication rejected")
                }
            }
            active.send(GenerativeServerCodec.encode(request))
            repeat(4096) {
                val raw = active.receive()
                val frame = parseFrame(raw)
                if (frame.containsKey("id")) return GenerativeServerCodec.decodeReply(raw, request.id)
                // Session output is consumed by the cursor RPC, including after a reconnect.
                if (!frame.containsKey("kind")) throw GenerativeServerProtocolException("Unexpected RPC frame")
            }
            throw GenerativeServerProtocolException("Event flood interrupted RPC reply")
        } catch (failure: Throwable) {
            synchronized(lifecycle) { if (connection === active) connection = null }
            active.closeQuietly()
            throw failure
        }
    }

    override suspend fun eventsAsync(token: AccessToken, sessionId: String, after: Long): List<SessionEvent> {
        require(sessionId.isNotBlank() && after >= 0)
        val reply = rpcAsync(token, RpcRequest(UUID.randomUUID().toString(), "session.events", sessionId,
            buildJsonObject { put("after", after) }))
        val data = GenerativeServerCodec.requireSuccess(reply) ?: throw GenerativeServerProtocolException("Missing events")
        val events = try { GenerativeServerCodec.json.decodeFromString<List<SessionEvent>>(data.toString()) }
            catch (_: Exception) { throw GenerativeServerProtocolException("Invalid session events") }
        if (events.isEmpty()) delay(500)
        return events
    }

    override suspend fun revokeAsync(token: AccessToken) {
        val reply = rpcAsync(token, RpcRequest(UUID.randomUUID().toString(), "identity.revoke"))
        val data = GenerativeServerCodec.requireSuccess(reply)?.jsonObject
        if (data?.get("revoked")?.jsonPrimitive?.boolean != true) {
            throw GenerativeServerProtocolException("Server did not confirm identity revocation")
        }
        close()
    }

    private fun Closeable.closeQuietly() {
        runCatching { close() }
    }
}

@Serializable
private data class FramedAuth(val type: String, val protocol: Int,
    @SerialName("client_id") val clientId: String, val secret: String)

internal fun parseFrame(raw: String): JsonObject = try {
    GenerativeServerCodec.json.parseToJsonElement(raw) as? JsonObject
        ?: throw GenerativeServerProtocolException("Invalid RPC frame")
} catch (_: SerializationException) {
    throw GenerativeServerProtocolException("Invalid RPC frame")
}

internal const val MAX_GENERATIVE_SERVER_FRAME_BYTES = 4 * 1024 * 1024

internal fun writeGenerativeServerFrame(output: OutputStream, payload: String) {
    val bytes = payload.toByteArray(Charsets.UTF_8)
    require(bytes.size in 1..MAX_GENERATIVE_SERVER_FRAME_BYTES)
    DataOutputStream(output).apply { writeInt(bytes.size); write(bytes); flush() }
}

internal fun readGenerativeServerFrame(input: InputStream): String {
    val stream = DataInputStream(input)
    val size = stream.readInt()
    if (size !in 1..MAX_GENERATIVE_SERVER_FRAME_BYTES) throw IOException("Invalid RPC frame size")
    return ByteArray(size).also(stream::readFully).toString(Charsets.UTF_8)
}

/** Interrupts a blocking stream operation by closing its underlying channel on cancellation. */
internal suspend fun <T> cancellableFrameIO(interrupt: () -> Unit, operation: () -> T): T =
    suspendCancellableCoroutine { continuation ->
        val worker = CoroutineScope(Dispatchers.IO).launch {
            try {
                val result = operation()
                if (continuation.isActive) continuation.resume(result)
            } catch (failure: Throwable) {
                if (continuation.isActive) continuation.resumeWithException(failure)
            }
        }
        continuation.invokeOnCancellation { interrupt(); worker.cancel() }
    }
