package org.starfall.generative

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Credentials
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.starfall.generative.features.serverconnection.logic.generativeRuntimeTerminals
import org.starfall.generative.integrations.generativeserver.AccessToken
import org.starfall.generative.integrations.generativeserver.GenerativeServerClient
import org.starfall.generative.integrations.generativeserver.GenerativeServerWire
import org.starfall.generative.integrations.generativeserver.PairedIdentity
import org.starfall.generative.integrations.generativeserver.RpcReply
import org.starfall.generative.integrations.generativeserver.RpcRequest
import org.starfall.generative.integrations.generativeserver.SessionEvent
import org.starfall.generative.integrations.opencode.OpenCodeApi
import org.starfall.generative.integrations.opencode.OpenCodeCredentials
import org.starfall.generative.shared.model.remote.RuntimeTerminalUnavailable

class RuntimeTerminalsTest {
    @Test fun openCodeUsesLocationForCatalogAndAuthenticatedInteractivePty() = runBlocking {
        MockWebServer().use { server ->
            val session = """{"id":"pty_1","title":"Shell","cwd":"/work tree","status":"running"}"""
            server.enqueue(MockResponse().setBody("""{"data":[$session]}"""))
            server.enqueue(MockResponse().setBody("""{"data":$session}"""))
            val received = CompletableDeferred<ByteString>()
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                    webSocket.send("00127b7d".decodeHex()) // Replay metadata, never terminal output.
                    webSocket.send("hello")
                }
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    received.complete(bytes)
                    webSocket.close(1000, null)
                }
            }))
            server.enqueue(MockResponse().setBody("""{"data":$session}"""))
            server.enqueue(MockResponse().setResponseCode(204))
            val backend = OpenCodeApi(server.url("/").toString(), OpenCodeCredentials("opencode", "secret"))
                .terminals("/work tree")
            assertEquals("Shell", backend.list().single().title)
            backend.open().use { terminal ->
                assertEquals("pty_1", terminal.id)
                withContext(Dispatchers.IO) {
                    val data = ByteArray(5)
                    java.io.DataInputStream(terminal.input).readFully(data)
                    assertArrayEquals("hello".toByteArray(), data)
                    terminal.resize(92, 31)
                    terminal.output.write(byteArrayOf(3))
                }
                assertEquals("03".decodeHex(), withTimeout(5_000) { received.await() })
            }
            backend.delete("pty_1")
            val requests = List(5) { checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
            assertEquals(
                listOf("GET", "POST", "GET", "PUT", "DELETE"),
                requests.map { it.method },
            )
            assertEquals("/api/pty/pty_1/connect", requests[2].requestUrl?.encodedPath)
            assertEquals("""{"cwd":"/work tree"}""", requests[1].body.readUtf8())
            assertEquals("""{"size":{"cols":92,"rows":31}}""", requests[3].body.readUtf8())
            requests.forEach {
                assertEquals("/work tree", it.requestUrl?.queryParameter("location[directory]"))
                assertEquals(Credentials.basic("opencode", "secret", Charsets.UTF_8), it.getHeader("Authorization"))
            }
        }
    }

    @Test fun generativeServerReadsByOffsetAndDetachesWithoutDeletingTheSession() = runBlocking {
        val calls = mutableListOf<RpcRequest>()
        val backend = generativeRuntimeTerminals({ client(calls) }, "/work")
        assertEquals("existing", backend.list().single().id)
        backend.open().use { terminal ->
            assertEquals("term_1", terminal.id)
            withContext(Dispatchers.IO) {
                terminal.output.write(byteArrayOf(3))
                terminal.resize(80, 24)
                assertArrayEquals(byteArrayOf(1, 2), terminal.input.readBytes())
            }
            assertEquals(0, terminal.exitStatus)
        }
        assertFalse(calls.any { it.op == "terminal.delete" })
        backend.delete("term_1")

        assertEquals(
            listOf("capabilities.get", "terminal.list", "terminal.create", "terminal.input", "terminal.resize",
                "terminal.read", "terminal.read", "terminal.delete"),
            calls.map { it.op }
        )
        assertEquals("/work", calls[2].data?.get("pwd")?.jsonPrimitive?.content)
        assertEquals("Aw==", calls[3].data?.get("data_base64")?.jsonPrimitive?.content)
        assertEquals(listOf("0", "2"), calls.filter { it.op == "terminal.read" }.map {
            it.data?.get("offset")?.jsonPrimitive?.content
        })
    }

    @Test fun generativeServerRequiresInteractiveCapabilities() = runBlocking {
        val calls = mutableListOf<RpcRequest>()
        val error = runCatching { generativeRuntimeTerminals({ client(calls, enabled = false) }, null) }.exceptionOrNull()
        assertEquals(RuntimeTerminalUnavailable::class.java, error?.javaClass)
        assertEquals(listOf("capabilities.get"), calls.map { it.op })
    }

    private fun client(calls: MutableList<RpcRequest>, enabled: Boolean = true) = GenerativeServerClient(
        object : GenerativeServerWire {
            override fun authenticate(identity: PairedIdentity) = AccessToken("bearer", 900)
            override fun events(token: AccessToken, sessionId: String, after: Long) = emptyList<SessionEvent>()
            override fun rpc(token: AccessToken, request: RpcRequest): RpcReply {
                calls += request
                val body = when (request.op) {
                    "capabilities.get" -> if (enabled) {
                        """{"operations":["terminal.create","terminal.list","terminal.read","terminal.input","terminal.resize","terminal.delete"]}"""
                    } else """{"operations":["terminal.create","terminal.list","terminal.read","terminal.execute"]}"""
                    "terminal.list" -> """{"terminals":[{"terminal_id":"existing","running":true,"pwd":"/work"}]}"""
                    "terminal.create" -> """{"terminal_id":"term_1"}"""
                    "terminal.input" -> """{"bytes_accepted":1}"""
                    "terminal.read" -> if (request.data?.get("offset")?.jsonPrimitive?.content == "0") {
                        """{"offset":0,"next_offset":2,"data_base64":"AQI=","running":true}"""
                    } else """{"offset":2,"next_offset":2,"data_base64":"","running":false,"exit_code":0}"""
                    "terminal.resize", "terminal.delete" -> "{}"
                    else -> error("Unexpected operation: ${request.op}")
                }
                return RpcReply(request.id, true, Json.parseToJsonElement(body))
            }
        },
        PairedIdentity("client", "secret", "server"),
    )
}
