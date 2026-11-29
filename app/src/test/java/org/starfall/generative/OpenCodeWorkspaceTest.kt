package org.starfall.generative

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.starfall.generative.features.home.chat.model.RemoteActionFailure
import org.starfall.generative.features.home.chat.logic.remote.RemoteWorkspace
import org.starfall.generative.integrations.generativeserver.ServerAttachmentSource
import org.starfall.generative.integrations.opencode.OpenCodeApi
import org.starfall.generative.integrations.opencode.OpenCodeCredentials

class OpenCodeWorkspaceTest {
    @Test fun selectedDirectoryScopesOpenCodeChatsAndIsRestored() = runBlocking {
        MockWebServer().use { server ->
            fun enqueue(body: String) = server.enqueue(MockResponse().setBody(body))
            fun catalog(id: String) {
                enqueue("""{"data":[]}""")
                enqueue("""{"data":[]}""")
                enqueue("""{"data":[{"id":"$id","time":{"created":1,"updated":2}}],"cursor":{}}""")
            }
            enqueue("""{"directory":"/work"}""")
            catalog("default")
            enqueue("""{"data":[{"path":"project space","type":"directory"},{"path":"ignore.txt","type":"file"}]}""")
            server.enqueue(MockResponse().setResponseCode(404))
            catalog("project")
            enqueue("""{"directory":"/work"}""")
            catalog("project")
            var savedPath: String? = null
            val workspace = RemoteWorkspace(
                sessionFactory = { error("Unexpected protocol") },
                scope = this,
                openCodeFactory = { OpenCodeApi(server.url("/").toString(), OpenCodeCredentials("opencode", "secret")) },
                loadWorkspaceDirectory = { savedPath },
                saveWorkspaceDirectory = { _, path -> savedPath = path },
            )

            try {
                workspace.enable("server")
                val initial = withTimeout(5_000) { workspace.state.first { !it.busy } }
                assertEquals("default", initial.items.single().id)
                val directory = workspace.workspaceDirectories("server", null).children.single().path
                assertEquals("/work/project space", directory)

                val failed = runCatching { workspace.selectWorkspaceDirectory("server", directory) }
                assertTrue(failed.isFailure)
                assertEquals(initial, workspace.state.value)
                assertEquals(null, savedPath)

                workspace.selectWorkspaceDirectory("server", directory)
                assertEquals(directory, savedPath)
                assertEquals(directory, workspace.state.value.openCodeDirectory)
                assertEquals("project", workspace.state.value.items.single().id)

                workspace.disable()
                workspace.enable("server")
                val restored = withTimeout(5_000) { workspace.state.first { !it.busy } }
                assertEquals(directory, restored.workspaceDirectory)
                assertEquals(directory, restored.openCodeDirectory)
                assertEquals("project", restored.items.single().id)
                val requests = List(server.requestCount) { server.takeRequest().requestUrl }
                assertEquals(listOf("/work", directory, directory),
                    requests.filter { it?.encodedPath == "/api/session" }.map { it?.queryParameter("directory") })
            } finally {
                workspace.disable()
            }
        }
    }

    @Test fun aLateOpenCodeRestoreCannotPublishIntoAnotherRuntime() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"directory":"/old"}"""))
            server.enqueue(MockResponse().setBody("""{"data":[]}"""))
            server.enqueue(MockResponse().setBody("""{"data":[]}"""))
            server.enqueue(MockResponse().setBody("""{"data":[],"cursor":{}}"""))
            val restoring = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val finished = CompletableDeferred<Unit>()
            val workspace = RemoteWorkspace(
                sessionFactory = { error("Unexpected protocol") },
                scope = this,
                loadLastSession = {
                    restoring.complete(Unit)
                    withContext(NonCancellable) { release.await() }
                    finished.complete(Unit)
                    null
                },
                openCodeFactory = { OpenCodeApi(server.url("/").toString(), OpenCodeCredentials("opencode", "secret")) }
            )
            try {
                workspace.enable("old")
                withTimeout(5_000) { restoring.await() }
                assertTrue(workspace.state.value.connecting)
                workspace.disable()
                release.complete(Unit)
                withTimeout(5_000) { finished.await() }
                assertFalse(workspace.state.value.enabled)
                assertEquals(null, workspace.state.value.openCodeDirectory)
            } finally {
                release.complete(Unit)
                workspace.disable()
            }
        }
    }

    @Test fun selectingAnotherOpenCodeChatSupersedesAPendingOpen() = runBlocking {
        MockWebServer().use { server ->
            fun session(id: String) = """{"id":"$id","title":"$id","time":{"created":1,"updated":2}}"""
            fun enqueue(body: String) = server.enqueue(MockResponse().setBody(body))
            enqueue("""{"directory":"/work"}""")
            enqueue("""{"data":[]}""")
            enqueue("""{"data":[]}""")
            enqueue("""{"data":[${session("a")},${session("b")}],"cursor":{}}""")
            for (id in listOf("a", "b")) {
                enqueue("""{"data":${session(id)}}""")
                enqueue("""{"data":[],"cursor":{}}""")
            }
            val openingA = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            var remembered: String? = null
            val workspace = RemoteWorkspace(
                sessionFactory = { error("Unexpected protocol") },
                scope = this,
                saveLastSession = { _, sessionId ->
                    if (sessionId == "a") {
                        openingA.complete(Unit)
                        release.await()
                    }
                    remembered = sessionId
                },
                openCodeFactory = { OpenCodeApi(server.url("/").toString(), OpenCodeCredentials("opencode", "secret")) }
            )
            try {
                workspace.enable("server")
                withTimeout(5_000) { workspace.state.first { !it.busy } }
                workspace.select("a")
                withTimeout(5_000) { openingA.await() }
                workspace.select("b")
                assertEquals("b", workspace.state.value.loadingConversationId)
                assertEquals(null, workspace.state.value.conversation)
                val selected = withTimeout(5_000) { workspace.state.first { !it.busy } }
                assertEquals("b", selected.conversation?.id)
                assertEquals("b", remembered)
                assertEquals(null, selected.loadingConversationId)
            } finally {
                release.complete(Unit)
                workspace.disable()
            }
        }
    }

    @Test fun sendsAnAttachmentOnlyPromptAndRestoresItsFileFromHistory() = runBlocking {
        val file = File.createTempFile("opencode-", ".txt").apply { writeText("hello") }
        try {
            MockWebServer().use { server ->
                val session = """{"id":"ses_a","title":"Chat","time":{"created":1,"updated":2},"model":{"providerID":"p","id":"m"}}"""
                val history = """{"data":[
                    {"id":"msg_a","type":"user","text":"","files":[{"data":"aGVsbG8=","mime":"text/plain"}]},
                    {"id":"idle","type":"idle","outcome":"succeeded"}
                ],"cursor":{}}"""
                fun enqueue(body: String) = server.enqueue(MockResponse().setBody(body))
                fun catalog(sessions: String) {
                    enqueue("""{"directory":"/work"}""")
                    enqueue("""{"data":[{"id":"p","name":"Provider"}]}""")
                    enqueue("""{"data":[{"id":"m","providerID":"p","name":"Model","enabled":true}]}""")
                    enqueue("""{"data":$sessions,"cursor":{}}""")
                }
                fun events() = server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
                    .setBody("""data: {"type":"server.connected","data":{}}""" + "\n\n"))

                catalog("[]")
                enqueue("""{"data":$session}""")
                events()
                enqueue("""{"data":{"id":"msg_a"}}""")
                enqueue(history)
                enqueue("""{"data":$session}""")
                events()
                server.enqueue(MockResponse().setResponseCode(400))
                catalog("[$session]")
                enqueue("""{"data":$session}""")
                enqueue(history)

                var lastSession: String? = null
                val workspace = RemoteWorkspace(
                    sessionFactory = { error("Unexpected protocol") },
                    scope = this,
                    loadLastSession = { lastSession },
                    saveLastSession = { _, sessionId -> lastSession = sessionId },
                    openCodeFactory = { OpenCodeApi(server.url("/").toString(), OpenCodeCredentials("opencode", "secret")) },
                    resolveAttachment = { reference ->
                        if (reference == file.path) ServerAttachmentSource(file, "text/plain", file.length()) else null
                    },
                    restoreOpenCodeAttachment = { data, mime ->
                        assertEquals("aGVsbG8=", data)
                        assertEquals("text/plain", mime)
                        "/cache/restored.txt"
                    }
                )
                try {
                    workspace.enable("server")
                    withTimeout(5_000) { workspace.state.first { !it.busy } }
                    assertFalse(withTimeout(5_000) { workspace.send("", listOf("missing")) })
                    assertEquals(RemoteActionFailure.ATTACHMENT_UPLOAD_FAILED, workspace.state.value.actionFailure)
                    assertTrue(withTimeout(5_000) { workspace.send("", listOf(file.path)) })
                    val finished = withTimeout(5_000) { workspace.state.first { !it.busy } }
                    assertEquals(listOf("/cache/restored.txt"), finished.conversation?.messages?.single()?.files)
                    assertFalse(withTimeout(5_000) { workspace.send("Rejected", listOf(file.path)) })
                    assertEquals(listOf("msg_a"), workspace.state.value.conversation?.messages?.map { it.id })

                    workspace.disable()
                    workspace.enable("server")
                    val reopened = withTimeout(5_000) { workspace.state.first { !it.busy } }
                    assertEquals(listOf("/cache/restored.txt"), reopened.conversation?.messages?.single()?.files)
                    repeat(6) { server.takeRequest() }
                    val prompt = server.takeRequest()
                    assertEquals("/api/session/ses_a/prompt", prompt.path)
                    assertEquals(
                        Json.parseToJsonElement("""{"text":"","files":[{"uri":"data:text/plain;base64,aGVsbG8=","name":"${file.name}"}]}"""),
                        Json.parseToJsonElement(prompt.body.readUtf8())
                    )
                } finally {
                    workspace.disable()
                }
            }
        } finally {
            file.delete()
        }
    }

    @Test fun sendsAndRestoresTextChatThroughTheSelectedOpenCodeConnection() =
        sendsAndRestoresTextChat(TerminalHistory.COMPLETE)

    @Test fun retainsStreamedReplyWhenTerminalHistoryOmitsIt() =
        sendsAndRestoresTextChat(TerminalHistory.MISSING)

    @Test fun retainsStreamedReplyWhenTerminalHistoryIsTruncated() =
        sendsAndRestoresTextChat(TerminalHistory.PARTIAL)

    @Test fun reconcilesLaggingTerminalHistoryWhenItCatchesUp() =
        sendsAndRestoresTextChat(TerminalHistory.PARTIAL, catchUp = true)

    private enum class TerminalHistory { COMPLETE, MISSING, PARTIAL }

    private fun sendsAndRestoresTextChat(terminal: TerminalHistory, catchUp: Boolean = false) = runBlocking {
        MockWebServer().use { server ->
            val session = """{"id":"ses_a","title":"Chat","time":{"created":1,"updated":2},"model":{"providerID":"p","id":"m"}}"""
            val history = """{"data":[
                {"id":"older","type":"idle","outcome":"failed"},
                {"id":"msg_a","type":"user","text":"Hello"},
                {"id":"msg_b","type":"assistant","model":{"providerID":"p","id":"m"},"content":[
                    {"type":"reasoning","text":"Check the input"},
                    {"type":"tool","id":"tool_a","name":"lookup","state":{"status":"completed","input":{"key":"a"},"content":[{"type":"text","text":"found"}]}},
                    {"type":"text","text":"Hi"}
                ]},
                {"id":"idle","type":"idle","outcome":"succeeded"}
            ],"cursor":{}}"""
            val liveText = if (terminal == TerminalHistory.COMPLETE) "H" else "Hi"
            val terminalHistory = when (terminal) {
                TerminalHistory.COMPLETE -> history
                TerminalHistory.MISSING -> """{"data":[
                    {"id":"msg_a","type":"user","text":"Hello"},
                    {"id":"idle","type":"idle","outcome":"succeeded"}
                ],"cursor":{}}"""
                TerminalHistory.PARTIAL -> history.replace(""""text":"Hi"""", """"text":"H"""")
            }
            val restoredHistory = if (catchUp) history.replace(""""text":"Hi"""", """"text":"Hi there"""") else history
            val finalText = if (catchUp) "Hi there" else "Hi"
            fun enqueue(body: String) = server.enqueue(MockResponse().setBody(body))
            fun catalog(sessions: String) {
                enqueue("""{"directory":"/work"}""")
                enqueue("""{"data":[{"id":"p","name":"Provider"}]}""")
                enqueue("""{"data":[{"id":"m","providerID":"p","name":"Model","type":"chat","enabled":true},
                    {"id":"off","providerID":"p","name":"Disabled","enabled":false}]}""")
                enqueue("""{"data":$sessions,"cursor":{}}""")
            }
            catalog("[]")
            enqueue("""{"data":$session}""")
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(listOf(
                """{"type":"server.connected","data":{}}""",
                """{"type":"session.inbox.delivered","data":{"sessionID":"ses_a","inboxID":"msg_a"}}""",
                """{"type":"session.text.delta","data":{"sessionID":"other","assistantMessageID":"irrelevant","ordinal":0,"delta":"Wrong session"}}""",
                """{"type":"session.reasoning.delta","data":{"sessionID":"ses_a","assistantMessageID":"msg_b","ordinal":0,"delta":"Check the input"}}""",
                """{"type":"session.tool.input.started","data":{"sessionID":"ses_a","assistantMessageID":"msg_b","id":"tool_a","name":"lookup"}}""",
                """{"type":"session.tool.called","data":{"sessionID":"ses_a","assistantMessageID":"msg_b","id":"tool_a","input":{"key":"a"}}}""",
                """{"type":"session.tool.success","data":{"sessionID":"ses_a","assistantMessageID":"msg_b","id":"tool_a","content":[{"type":"text","text":"found"}]}}""",
                """{"type":"session.text.delta","data":{"sessionID":"ses_a","assistantMessageID":"msg_b","ordinal":0,"delta":"$liveText"}}"""
            ).joinToString("") { "data: $it\n\n" }))
            enqueue("""{"data":{"id":"msg_a"}}""")
            server.enqueue(MockResponse().setBody("""{"data":[],"cursor":{}}""")
                .setBodyDelay(200, java.util.concurrent.TimeUnit.MILLISECONDS))
            enqueue(terminalHistory)
            if (terminal != TerminalHistory.COMPLETE) {
                enqueue(if (catchUp) restoredHistory else terminalHistory)
            }
            enqueue("""{"data":$session}""")
            catalog("[$session]")
            enqueue("""{"data":$session}""")
            enqueue(restoredHistory)

            var lastSession: String? = null
            val workspace = RemoteWorkspace(
                sessionFactory = { error("OpenCode must use its own HTTP API") },
                scope = this,
                loadLastSession = { lastSession },
                saveLastSession = { _, sessionId -> lastSession = sessionId },
                openCodeFactory = { OpenCodeApi(server.url("/").toString(), OpenCodeCredentials("opencode", "secret")) }
            )
            workspace.enable("connection")
            val connected = withTimeout(5_000) { workspace.state.first { !it.busy } }
            assertTrue(connected.openCode)
            assertFalse(connected.error)
            assertEquals(listOf("m"), connected.providers.single().config.modelIds)
            workspace.setLocalProviders("connection", emptyList())
            assertEquals(connected.providers, workspace.state.value.providers)
            assertTrue(workspace.send("Hello", emptyList()))
            val submitted = withTimeout(5_000) {
                workspace.state.first { it.running && it.conversation?.messages?.firstOrNull()?.id == "msg_a" }
            }
            assertEquals("ses_a", submitted.items.single().id)
            assertTrue(submitted.items.single().hasMessages)
            assertEquals("Hello", submitted.conversation?.messages?.first()?.content)
            val streaming = withTimeout(5_000) {
                workspace.state.first { it.running && it.conversation?.messages?.lastOrNull()?.content == liveText }
            }
            assertEquals(listOf("msg_a", "msg_b"), streaming.conversation?.messages?.map { it.id })
            val live = requireNotNull(streaming.conversation).messages.last().activeVersion
            assertEquals("Check the input", live.reasoningContent)
            assertEquals("lookup", live.toolActivity.single().name)
            assertEquals("success", live.toolActivity.single().status)
            assertEquals("found", live.toolActivity.single().response.textBlocking())
            assertEquals("Check the input".length, live.toolActivity.single().reasoningOffset)
            val finished = withTimeout(5_000) { workspace.state.first { !it.busy } }
            assertFalse(finished.running)
            assertEquals(listOf("msg_a", "msg_b"), finished.conversation?.messages?.map { it.id })
            assertEquals(listOf("Hello", finalText), finished.conversation?.messages?.map { it.content })
            val stored = requireNotNull(finished.conversation).messages.last().activeVersion
            assertEquals(live.reasoningContent, stored.reasoningContent)
            assertEquals(live.toolActivity, stored.toolActivity)
            assertEquals("ses_a", finished.items.single().id)
            assertEquals(null, finished.actionFailure)

            workspace.disable()
            workspace.enable("connection")
            val reopened = withTimeout(5_000) { workspace.state.first { !it.busy } }
            assertEquals(finished.conversation?.copy(structuralRevision = 0), reopened.conversation)

            workspace.newChat()
            withTimeout(5_000) { workspace.state.first { !it.busy && it.conversation == null } }
            server.enqueue(MockResponse().setResponseCode(503))
            assertTrue(workspace.send("New chat", emptyList()))
            val failed = withTimeout(5_000) { workspace.state.first { !it.busy } }
            assertEquals(RemoteActionFailure.CONVERSATION_CREATE_FAILED, failed.actionFailure)
            assertEquals(null, failed.conversation)
            assertEquals(listOf("ses_a"), failed.items.map { it.id })

            repeat(4) { server.takeRequest() }
            val create = server.takeRequest()
            assertEquals("POST", create.method)
            assertEquals("/api/session", create.path)
            assertEquals(Json.parseToJsonElement("""{"location":{"directory":"/work"},"model":{"providerID":"p","id":"m"}}"""),
                Json.parseToJsonElement(create.body.readUtf8()))
            assertEquals("/api/event", server.takeRequest().path)
            val prompt = server.takeRequest()
            assertEquals("/api/session/ses_a/prompt", prompt.path)
            assertEquals(Json.parseToJsonElement("""{"text":"Hello"}"""), Json.parseToJsonElement(prompt.body.readUtf8()))
            workspace.disable()
        }
    }
}
