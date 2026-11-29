package org.starfall.generative.integrations.opencode

import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import okio.Pipe
import okio.buffer
import org.starfall.generative.shared.model.remote.RemoteTerminalSession
import org.starfall.generative.shared.model.remote.RuntimeTerminalEntry
import org.starfall.generative.shared.model.remote.RuntimeTerminalUnavailable
import org.starfall.generative.shared.model.remote.RuntimeTerminals

/** Location-scoped OpenCode v2 PTY API. The WebSocket is detached when the viewer closes. */
internal class OpenCodeTerminals(
    private val transport: OpenCodeAuthentication,
    private val credentials: OpenCodeCredentials,
    private val directory: String?,
) : RuntimeTerminals {
    override suspend fun list(): List<RuntimeTerminalEntry> {
        val response = try { request().get().send() } catch (failure: OpenCodeHttpException) {
            if (failure.status == 404 || failure.status == 501) throw RuntimeTerminalUnavailable()
            throw failure
        }
        return Json.parseToJsonElement(response).jsonObject.getValue("data").jsonArray.map { raw ->
            val row = raw.jsonObject
            RuntimeTerminalEntry(
                id = row.id(),
                running = row["status"]?.jsonPrimitive?.contentOrNull == "running",
                title = row["title"]?.jsonPrimitive?.contentOrNull,
                directory = row["cwd"]?.jsonPrimitive?.contentOrNull,
            )
        }
    }

    override suspend fun open(id: String?): RemoteTerminalSession {
        val terminalId = id ?: request().post(buildJsonObject {
            directory?.let { put("cwd", it) }
        }.body()).send().let { Json.parseToJsonElement(it).jsonObject.getValue("data").jsonObject.id() }
        val viewer = Viewer(terminalId)
        val socket = transport.client.newWebSocket(request(terminalId, "connect").build(), viewer)
        viewer.socket = socket
        return try {
            viewer.ready.await()
            viewer
        } catch (failure: Throwable) {
            viewer.close()
            throw failure
        }
    }

    override suspend fun delete(id: String) {
        try { request(id).delete().send() } catch (failure: OpenCodeHttpException) {
            if (failure.status != 404) throw failure
        }
    }

    private fun request(id: String? = null, action: String? = null): Request.Builder {
        val url = transport.base.newBuilder().addPathSegments("api/pty").apply {
            id?.let { require(it.isNotBlank() && '/' !in it && it != "." && it != ".."); addPathSegment(it) }
            action?.let(::addPathSegment)
            directory?.let { addQueryParameter("location[directory]", it) }
        }.build()
        return Request.Builder().url(url).header("Authorization", credentials.authorization())
            .header("Accept", "application/json")
    }

    private suspend fun Request.Builder.send(): String = transport.request(build())
    private fun JsonObject.body() = toString().toRequestBody("application/json".toMediaType())
    private fun JsonObject.id(): String =
        get("id")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw OpenCodeProtocolException("Missing OpenCode terminal ID")

    private inner class Viewer(override val id: String) : WebSocketListener(), RemoteTerminalSession {
        private val pipe = Pipe(512 * 1024L)
        private val closed = AtomicBoolean()
        val ready = CompletableDeferred<Unit>()
        lateinit var socket: WebSocket
        override val input = pipe.source.buffer().inputStream()
        override val isOpen: Boolean get() = !closed.get()
        @Volatile override var exitStatus: Int = -1
            private set

        override val output = object : OutputStream() {
            override fun write(value: Int) = write(byteArrayOf(value.toByte()))

            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                if (!isOpen || !socket.send(bytes.toByteString(offset, length))) {
                    throw IOException("OpenCode terminal is disconnected")
                }
            }
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            ready.complete(Unit)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            append(webSocket, text.encodeUtf8())
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            // The binary NUL-prefixed control frame carries the replay cursor, not shell output.
            if (bytes.size == 0 || bytes[0] == 0.toByte()) return
            append(webSocket, bytes)
        }

        private fun append(webSocket: WebSocket, bytes: ByteString) {
            if (!isOpen) return
            try {
                val chunk = okio.Buffer().write(bytes)
                pipe.sink.write(chunk, chunk.size)
            } catch (_: IOException) {
                webSocket.cancel()
            } catch (_: IllegalStateException) {
                webSocket.cancel()
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (code == 1000) exitStatus = 0
            ready.completeExceptionally(IOException("OpenCode terminal closed"))
            runCatching { pipe.sink.close() }
        }

        override fun onFailure(webSocket: WebSocket, failure: Throwable, response: Response?) {
            response?.close()
            ready.completeExceptionally(IOException("OpenCode terminal connection failed", failure))
            runCatching { pipe.sink.close() }
        }

        override fun resize(columns: Int, rows: Int) {
            if (isOpen) runCatching {
                runBlocking {
                    request(id).put(buildJsonObject {
                        put("size", buildJsonObject {
                            put("cols", columns)
                            put("rows", rows)
                        })
                    }.body()).send()
                }
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            socket.cancel()
            pipe.source.close()
        }
    }
}
