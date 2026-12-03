package org.starfall.generative

import java.util.concurrent.TimeUnit
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import org.starfall.generative.integrations.generativeserver.GenerativeServerFrameConnection
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.starfall.generative.integrations.generativeserver.GenerativeServerClient
import org.starfall.generative.integrations.generativeserver.GenerativeServerFramedTransport
import org.starfall.generative.integrations.generativeserver.PairedIdentity
import org.starfall.generative.integrations.generativeserver.RpcRequest
import org.starfall.generative.integrations.generativeserver.WebSocketFrameConnection
import org.starfall.generative.integrations.generativeserver.parseFrame
import org.starfall.generative.integrations.generativeserver.validateGenerativeServerTcpEndpoint

class GenerativeServerDataTransportTest {
    @Test fun websocketAuthenticatesOnceAndUsesCursorPollingForEvents() = runBlocking {
        MockWebServer().use { server ->
            val received = Channel<String>(Channel.UNLIMITED)
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    received.trySend(text)
                    val frame = parseFrame(text)
                    val id = frame["id"]?.jsonPrimitive?.content
                    if (id == null) {
                        webSocket.send("""{"type":"paired","protocol":5,"client_id":"device"}""")
                    } else {
                        val event = """{"session_id":"chat","seq":4,"kind":"delta"}"""
                        webSocket.send(event)
                        val data = if (frame["op"]?.jsonPrimitive?.content == "session.events") "[$event]" else "{}"
                        webSocket.send("""{"id":"$id","ok":true,"data":$data}""")
                    }
                }
            }))
            val identity = PairedIdentity("device", "test-secret", "server")
            val http = OkHttpClient()
            val request = Request.Builder().url(server.url("/v1/ws")).build()
            val wire = GenerativeServerFramedTransport(identity) { WebSocketFrameConnection(http, request) }
            val client = GenerativeServerClient(wire, identity)
            try {
                withTimeout(5_000) {
                    client.withConnection {
                        assertTrue(client.rpc(RpcRequest("check", "capabilities.get")).ok)
                        assertEquals(4L, client.events("chat", 3).first().seq)
                    }
                    val auth = parseFrame(received.receive())
                    assertEquals("auth", auth.getValue("type").jsonPrimitive.content)
                    assertEquals("test-secret", auth.getValue("secret").jsonPrimitive.content)
                    assertEquals("capabilities.get", parseFrame(received.receive()).getValue("op").jsonPrimitive.content)
                    val poll = parseFrame(received.receive())
                    assertEquals("session.events", poll.getValue("op").jsonPrimitive.content)
                    assertEquals("chat", poll.getValue("session_id").jsonPrimitive.content)
                }
                assertEquals("/v1/ws", server.takeRequest(5, TimeUnit.SECONDS)?.path)
                assertEquals(1, server.requestCount)
            } finally { client.close() }
        }
    }

    @Test fun cancelledExchangeClosesFrameAndNextRequestReauthenticates() = runBlocking {
        val identity = PairedIdentity("device", "test-secret", "server")
        val entered = CompletableDeferred<Unit>()
        val frames = mutableListOf<String>()
        var opened = 0
        var closed = 0
        val wire = GenerativeServerFramedTransport(identity) {
            val number = ++opened
            object : GenerativeServerFrameConnection {
                private var reads = 0
                override suspend fun send(message: String) { frames += message }
                override suspend fun receive(): String {
                    if (++reads == 1) return """{"type":"paired","protocol":5,"client_id":"device"}"""
                    if (number == 1) {
                        entered.complete(Unit)
                        return CompletableDeferred<String>().await()
                    }
                    return """{"id":"next","ok":true,"data":{}}"""
                }
                override fun close() { closed++ }
            }
        }
        val client = GenerativeServerClient(wire, identity)
        try {
            withTimeout(5_000) {
                client.withConnection {
                    val cancelled = launch { client.rpc(RpcRequest("first", "session.run")) }
                    entered.await()
                    cancelled.cancelAndJoin()
                    assertEquals(1, closed)
                    assertTrue(client.rpc(RpcRequest("next", "capabilities.get")).ok)
                }
            }
            assertEquals(2, opened)
            assertEquals(2, closed)
            assertEquals(listOf("first", "next"), frames.mapNotNull { parseFrame(it)["id"]?.jsonPrimitive?.content })
        } finally { client.close() }
    }

    @Test fun failedWriteIsNotReplayedAndReadCanUseFreshConnection() = runBlocking {
        val identity = PairedIdentity("device", "test-secret", "server")
        var opened = 0
        val operations = mutableListOf<String>()
        val client = GenerativeServerClient(GenerativeServerFramedTransport(identity) {
            val number = ++opened
            object : GenerativeServerFrameConnection {
                private var reads = 0
                override suspend fun send(message: String) {
                    parseFrame(message)["op"]?.jsonPrimitive?.content?.let { operations += it }
                }
                override suspend fun receive(): String {
                    if (++reads == 1) return """{"type":"paired","protocol":5,"client_id":"device"}"""
                    if (number == 1) throw IOException("Reply lost after dispatch")
                    return """{"id":"read","ok":true,"data":{}}"""
                }
                override fun close() = Unit
            }
        }, identity)
        try {
            client.withConnection {
                val failure = runCatching { client.rpc(RpcRequest("write", "session.run")) }.exceptionOrNull()
                assertTrue(failure is IOException)
                assertTrue(client.rpc(RpcRequest("read", "capabilities.get")).ok)
            }
            assertEquals(2, opened)
            assertEquals(listOf("session.run", "capabilities.get"), operations)
        } finally { client.close() }
    }

    @Test fun tcpEndpointRequiresAnExplicitPortAndAcceptsBracketedIpv6() {
        validateGenerativeServerTcpEndpoint("server.example:7090")
        validateGenerativeServerTcpEndpoint("[2001:db8::1]:7090")
        listOf("server.example", "server.example:0", "user@server.example:7090", "server.example:7090/path").forEach { value ->
            assertThrows(IllegalArgumentException::class.java) { validateGenerativeServerTcpEndpoint(value) }
        }
    }
}
