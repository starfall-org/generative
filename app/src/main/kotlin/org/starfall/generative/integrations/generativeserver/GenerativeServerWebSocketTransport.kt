package org.starfall.generative.integrations.generativeserver

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.CertificatePinner
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

internal fun generativeServerWebSocketTransport(endpoint: String, pin: String, identity: PairedIdentity): GenerativeServerWire {
    val base = validatedGenerativeServerHttpsEndpoint(endpoint)
    val request = Request.Builder().url(base.newBuilder().encodedPath("/v1/ws").build()).build()
    val client = OkHttpClient.Builder()
        .certificatePinner(CertificatePinner.Builder().add(base.host, pin).build())
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .pingInterval(20, TimeUnit.SECONDS).build()
    return GenerativeServerFramedTransport(identity) { WebSocketFrameConnection(client, request) }
}

internal class WebSocketFrameConnection(client: OkHttpClient, request: Request) : GenerativeServerFrameConnection {
    private val opened = CompletableDeferred<Unit>()
    private val replies = Channel<String>(capacity = 2)
    private val socket = client.newWebSocket(request, object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            opened.complete(Unit)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            try {
                if (text.length > MAX_GENERATIVE_SERVER_FRAME_BYTES ||
                    text.toByteArray(Charsets.UTF_8).size > MAX_GENERATIVE_SERVER_FRAME_BYTES) {
                    throw GenerativeServerProtocolException("WebSocket frame too large")
                }
                val frame = parseFrame(text)
                // The app already consumes session output via session.events with a cursor.
                if (frame.containsKey("kind") && !frame.containsKey("id")) return
                if (replies.trySend(text).isFailure) throw GenerativeServerProtocolException("Unexpected WebSocket reply")
            } catch (failure: Exception) {
                fail(failure)
                webSocket.cancel()
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            fail(GenerativeServerProtocolException("Expected a WebSocket text frame"))
            webSocket.cancel()
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            fail(IOException("Generative Server WebSocket closed"))
            webSocket.close(code, null)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            fail(t)
        }
    })

    override suspend fun send(message: String) {
        waitForFrame { opened.await() }
        require(message.toByteArray(Charsets.UTF_8).size in 1..MAX_GENERATIVE_SERVER_FRAME_BYTES)
        if (!socket.send(message)) throw IOException("Generative Server WebSocket closed")
    }

    override suspend fun receive(): String = waitForFrame { replies.receive() }

    private suspend fun <T : Any> waitForFrame(block: suspend () -> T): T =
        withTimeoutOrNull(30_000) { block() } ?: throw SocketTimeoutException("Generative Server WebSocket timed out")

    private fun fail(failure: Throwable) {
        opened.completeExceptionally(failure)
        replies.close(failure)
    }

    override fun close() {
        fail(IOException("Generative Server WebSocket closed"))
        socket.cancel()
    }
}
