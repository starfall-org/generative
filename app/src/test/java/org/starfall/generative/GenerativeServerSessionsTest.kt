package org.starfall.generative

import java.nio.file.Files
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.*
import org.junit.Test
import org.starfall.generative.integrations.generativeserver.*

class GenerativeServerSessionsTest {
    @Test fun workspaceBrowsingContinuesFromTheServerDirectoryAndCursor() = runBlocking {
        val calls = mutableListOf<RpcRequest>()
        val wire = object : GenerativeServerWire {
            override fun authenticate(identity: PairedIdentity) = AccessToken("bearer", 900)
            override fun events(token: AccessToken, sessionId: String, after: Long) = emptyList<SessionEvent>()
            override fun rpc(token: AccessToken, request: RpcRequest): RpcReply {
                calls += request
                val payload = if (calls.size == 1) {
                    """{"type":"workspace_list","pwd":"/work","workspaces":[{"name":"alpha","pwd":"/work/alpha"}],"next_after":"alpha"}"""
                } else {
                    """{"type":"workspace_list","pwd":"/work","workspaces":[{"name":"beta","pwd":"/work/beta"}]}"""
                }
                return RpcReply(request.id, true, Json.parseToJsonElement(payload))
            }
        }
        val api = GenerativeServerSessions(GenerativeServerClient(wire, PairedIdentity("c", "secret", "s")))
        val listing = api.workspaceDirectories(null)
        assertEquals("/work", listing.pwd)
        assertEquals(listOf("/work/alpha", "/work/beta"), listing.workspaces.map { it.pwd })
        assertEquals(listOf("workspace.list", "workspace.list"), calls.map { it.op })
        assertTrue(calls.all { it.sessionId == null })
        assertEquals(Json.parseToJsonElement("{}"), calls[0].data)
        assertEquals(Json.parseToJsonElement("""{"pwd":"/work","after":"alpha"}"""), calls[1].data)
    }

    @Test fun remoteFileChunksAndDiscoveredToolsUseTheVersionedContract() = runBlocking {
        val calls = mutableListOf<RpcRequest>()
        val wire = object : GenerativeServerWire {
            override fun authenticate(identity: PairedIdentity) = AccessToken("bearer", 900)
            override fun events(token: AccessToken, sessionId: String, after: Long) = emptyList<SessionEvent>()
            override fun rpc(token: AccessToken, request: RpcRequest): RpcReply {
                calls += request
                val payload = when (request.op) {
                    "attachment.upload_chunk" -> {
                        val data = requireNotNull(request.data)
                        val received = data.getValue("offset").jsonPrimitive.long +
                            Base64.getDecoder().decode(data.getValue("data_base64").jsonPrimitive.content).size
                        """{"upload_id":${data.getValue("upload_id")},"received_bytes":$received}"""
                    }
                    "tools.list" -> """{"version":1,"tools":[{"id":"dynamic-42","name":"Dynamic tool","description":"Provided by server"}]}"""
                    "tools.set_enabled" -> """{"version":1,"tools":[{"id":"dynamic-42","name":"Dynamic tool","enabled":false,"configurable":true}]}"""
                    else -> "{}"
                }
                return RpcReply(request.id, true, Json.parseToJsonElement(payload))
            }
        }
        val api = GenerativeServerSessions(GenerativeServerClient(wire, PairedIdentity("c", "secret", "s")))
        val file = Files.createTempFile("server-attachment", ".txt").toFile()
        try {
            val original = ByteArray((256 shl 10) + 3) { (it % 251).toByte() }
            file.writeBytes(original)
            val id = api.uploadAttachment(ServerAttachmentSource(file, "text/plain", file.length()))
            api.run("chat", "run", "", listOf(id))
            assertEquals(listOf("attachment.upload_chunk", "attachment.upload_chunk", "session.run"), calls.map { it.op })
            val chunks = calls.take(2).map { requireNotNull(it.data) }
            assertEquals(listOf(0L, (256L shl 10)), chunks.map { it.getValue("offset").jsonPrimitive.long })
            assertTrue(chunks.all { it.getValue("upload_id").jsonPrimitive.content == id })
            assertTrue(chunks.all { it.getValue("name").jsonPrimitive.content == file.name })
            assertArrayEquals(original, chunks.map { Base64.getDecoder().decode(it.getValue("data_base64").jsonPrimitive.content) }
                .reduce { first, second -> first + second })
            assertEquals(id, calls.last().data!!.getValue("attachment_ids").jsonArray.single().jsonPrimitive.content)
            assertEquals(listOf(ServerTool("dynamic-42", "Dynamic tool", "Provided by server")), api.listTools())
            assertEquals(listOf(ServerTool("dynamic-42", "Dynamic tool", enabled = false, configurable = true)),
                api.setToolEnabled("dynamic-42", false))
            assertEquals("tools.set_enabled", calls.last().op)
            assertEquals(null, calls.last().sessionId)
            assertEquals(Json.parseToJsonElement("""{"id":"dynamic-42","enabled":false}"""), calls.last().data)
        } finally {
            file.delete()
        }
    }

    private class Wire : GenerativeServerWire {
        val requests = mutableListOf<RpcRequest>()
        override fun authenticate(identity: PairedIdentity) = AccessToken("bearer", 900)
        override fun events(token: AccessToken, sessionId: String, after: Long) = emptyList<SessionEvent>()
        override fun rpc(token: AccessToken, request: RpcRequest): RpcReply {
            requests += request
            val payload = when (request.op) {
                "provider.import", "mcp.import" -> """{"imported":true}"""
                "session.save" -> """{"session_id":"chat","revision":8,"conversation":{"id":"chat","future":{"keep":true}}}"""
                else -> """{"session_id":"chat"}"""
            }
            return RpcReply(request.id, true, Json.parseToJsonElement(payload))
        }
    }
    @Test fun importSendsFullSelectedConfigurationAndCredentials() = runBlocking {
        val wire = Wire()
        val sessions = GenerativeServerSessions(GenerativeServerClient(wire, PairedIdentity("c", "secret", "s")))
        val provider = Json.decodeFromString<org.starfall.generative.shared.model.provider.ModelProvider>(
            """{"id":"provider","name":"Provider","type":"openai","baseUrl":"https://example.invalid/v1","auth":{"method":"bearer_token","value":"dummy-key"},"config":{"modelIds":["a","b"],"maxTokens":8192,"headers":{"X-Extra":"test-value"},"customEndpoints":{"chat":"https://example.invalid/custom"},"multipleApiKeys":true,"apiKeys":[{"id":"k1","value":"dummy-key"},{"id":"k2","label":"Backup","value":"backup-key"}],"modelConfigs":{"a":{"reasoning_effort":"high","model_json":{"family":"fixture"}}}}}"""
        )
        val mcp = Json.decodeFromString<org.starfall.generative.shared.model.McpInfo>(
            """{"id":"mcp","name":"Tools","url":"https://example.invalid/mcp","auth":{"method":"CUSTOM_HEADER","key":"X-Token","value":"dummy-mcp-key"}}"""
        )
        sessions.importProvider(provider)
        sessions.importMcp(mcp)
        assertEquals(listOf("provider.import", "mcp.import"), wire.requests.map { it.op })
        val keys = wire.requests[0].data!!.getValue("config").jsonObject.getValue("apiKeys").jsonArray
        assertEquals("", keys[0].jsonObject.getValue("label").jsonPrimitive.content)
        assertEquals(provider, GenerativeServerCodec.json.decodeFromString<org.starfall.generative.shared.model.provider.ModelProvider>(wire.requests[0].data.toString()))
        assertEquals(mcp, GenerativeServerCodec.json.decodeFromString<org.starfall.generative.shared.model.McpInfo>(wire.requests[1].data.toString()))
    }

    @Test fun providerSerializerAcceptsOmittedAndExplicitDefaults() {
        val minimal = """{"id":"p","name":"P","type":"anthropic","baseUrl":"https://example.invalid","config":{"apiKeys":[{"id":"key","value":"secret"}]}}"""
        val explicit = """{"id":"p","name":"P","type":"anthropic","baseUrl":"https://example.invalid","auth":{"method":"platform_default"},"config":{"supportStream":true,"maxTokens":4000,"apiKeys":[{"id":"key","label":"","value":"secret"}],"anthropicPromptCache":{"enabled":true,"ttl":"FIVE_MINUTES","cacheSystem":true,"cacheTools":true,"cacheConversation":true}}}"""
        val first = GenerativeServerCodec.json.decodeFromString<org.starfall.generative.shared.model.provider.ModelProvider>(minimal)
        val second = GenerativeServerCodec.json.decodeFromString<org.starfall.generative.shared.model.provider.ModelProvider>(explicit)
        assertEquals(first, second)
        assertFalse(GenerativeServerCodec.json.encodeToString(first).contains("\"label\""))
        val full = Json { encodeDefaults = true; explicitNulls = false }.encodeToString(first)
        assertEquals(first, GenerativeServerCodec.json.decodeFromString<org.starfall.generative.shared.model.provider.ModelProvider>(full))
        assertTrue(full.contains("\"label\":\"\""))
    }

    @Test fun configureAndCasPreserveUnknownFields() = runBlocking {
        val wire = Wire(); val sessions = GenerativeServerSessions(GenerativeServerClient(wire, PairedIdentity("c", "secret", "s")))
        sessions.configure("chat", "provider", "model", "key")
        val runtime = wire.requests.last().data!!.getValue("runtime").jsonObject
        assertEquals("stored", runtime.getValue("source").jsonPrimitive.content)
        assertEquals("key", runtime.getValue("key_id").jsonPrimitive.content)
        val original = Json.parseToJsonElement("""{"id":"chat","future":{"keep":true}}""").jsonObject
        val saved = sessions.save("chat", 7, "operation", original)
        assertEquals(8L, saved.revision)
        val sent = wire.requests.last().data!!
        assertEquals("7", sent.getValue("expected_revision").jsonPrimitive.content)
        assertEquals("operation", sent.getValue("idempotency_key").jsonPrimitive.content)
        assertEquals(original, sent.getValue("conversation"))
        assertEquals(original, saved.conversation)
    }

    @Test fun rejectsSnapshotsFromAnotherSession() = runBlocking {
        for (payload in listOf(
            """{"session_id":"other","revision":1,"conversation":{"id":"chat"}}""",
            """{"session_id":"chat","revision":1,"conversation":{"id":"other"}}""",
            """{"session_id":"chat","revision":0,"conversation":{"id":"chat"}}"""
        )) {
            val wire = object : GenerativeServerWire {
                override fun authenticate(identity: PairedIdentity) = AccessToken("bearer", 900)
                override fun events(token: AccessToken, sessionId: String, after: Long) = emptyList<SessionEvent>()
                override fun rpc(token: AccessToken, request: RpcRequest) = RpcReply(request.id, true, Json.parseToJsonElement(payload))
            }
            val sessions = GenerativeServerSessions(GenerativeServerClient(wire, PairedIdentity("c", "secret", "s")))
            try { sessions.open("chat"); fail("Accepted invalid snapshot") }
            catch (_: GenerativeServerProtocolException) { }
        }
    }

    @Test fun snapshotsExposeServerLiveEventCursorAndRejectInvalidCursor() = runBlocking {
        var raw = """{"session_id":"chat","revision":7,"event_seq":4096,"conversation":{"id":"chat"}}"""
        val wire = object : GenerativeServerWire {
            override fun authenticate(identity: PairedIdentity) = AccessToken("bearer", 900)
            override fun events(token: AccessToken, sessionId: String, after: Long) = emptyList<SessionEvent>()
            override fun rpc(token: AccessToken, request: RpcRequest) = RpcReply(request.id, true, Json.parseToJsonElement(raw))
        }
        val sessions = GenerativeServerSessions(GenerativeServerClient(wire, PairedIdentity("c", "secret", "s")))
        assertEquals(4096L, sessions.open("chat").eventSeq)
        assertEquals(4096L, sessions.get("chat").eventSeq)
        raw = """{"session_id":"chat","revision":7,"conversation":{"id":"chat"}}"""
        assertNull(sessions.open("chat").eventSeq) // Older v5 servers omit the optional field.
        raw = """{"session_id":"chat","revision":7,"event_seq":-1,"conversation":{"id":"chat"}}"""
        try { sessions.open("chat"); fail("Accepted invalid cursor") }
        catch (_: GenerativeServerProtocolException) { }
    }

    @Test fun conditionalOpenReusesOnlyVerifiedSameSessionRevision() = runBlocking {
        val conversation = Json.parseToJsonElement("""{"id":"chat","title":"Offline copy","future":{"preserved":true}}""").jsonObject
        val cached = ServerSnapshot("chat", 7, conversation)
        var reply = """{"session_id":"chat","revision":7,"event_seq":123,"unchanged":true}"""
        val requests = mutableListOf<RpcRequest>()
        val wire = object : GenerativeServerWire {
            override fun authenticate(identity: PairedIdentity) = AccessToken("bearer", 900)
            override fun events(token: AccessToken, sessionId: String, after: Long) = emptyList<SessionEvent>()
            override fun rpc(token: AccessToken, request: RpcRequest): RpcReply {
                requests += request
                return RpcReply(request.id, true, Json.parseToJsonElement(reply))
            }
        }
        val api = GenerativeServerSessions(GenerativeServerClient(wire, PairedIdentity("c", "secret", "s")))
        val accepted = api.open("chat", cached)
        assertEquals(7L, accepted.revision)
        assertEquals(123L, accepted.eventSeq)
        assertEquals(conversation, accepted.conversation)
        assertEquals("7", requests.last().data?.get("if_revision")?.jsonPrimitive?.content)

        // Server-provided 'unchanged' without an eligible cache entry is untrusted.
        try { api.open("chat"); fail("Accepted omitted conversation without cache") }
        catch (_: GenerativeServerProtocolException) { }
        try { api.open("another", cached); fail("Accepted wrong-session cache") }
        catch (_: GenerativeServerProtocolException) { }
        reply = """{"session_id":"chat","revision":8,"event_seq":125,"unchanged":true}"""
        try { api.open("chat", cached); fail("Accepted changed revision as unchanged") }
        catch (_: GenerativeServerProtocolException) { }
        reply = """{"session_id":"chat","revision":8,"event_seq":125,"conversation":{"id":"chat","title":"Updated","future":{"new":true}}}"""
        val updated = api.open("chat", cached)
        assertEquals(8L, updated.revision)
        assertEquals("Updated", updated.conversation.getValue("title").jsonPrimitive.content)
        assertEquals(125L, updated.eventSeq)
        // Legacy server replies containing full snapshots remain supported.
        reply = """{"session_id":"chat","revision":8,"conversation":{"id":"chat","title":"Legacy"}}"""
        assertEquals("Legacy", api.open("chat", cached).conversation.getValue("title").jsonPrimitive.content)
    }

    @Test fun readsServerGenerationLimitsAndRejectsImpossibleBounds() = runBlocking {
        var runLimit = 64 * 1024
        val wire = object : GenerativeServerWire {
            override fun authenticate(identity: PairedIdentity) = AccessToken("bearer", 900)
            override fun events(token: AccessToken, sessionId: String, after: Long) = emptyList<SessionEvent>()
            override fun rpc(token: AccessToken, request: RpcRequest) = RpcReply(request.id, true, Json.parseToJsonElement(
                """{"protocol":5,"operations":["session.list","session.open","session.get","session.configure","session.run","session.cancel","session.events","session.save","session.delete","provider.catalog"],"chat_features":{"version":1,"text_generation":true,"streaming":true,"conversation_max_bytes":3145728,"attachments":false,"negotiation":{"generation":{"max_run_content_bytes":$runLimit,"max_history_messages":256}}}}"""))
        }
        val api = GenerativeServerSessions(GenerativeServerClient(wire, PairedIdentity("c", "secret", "s")))
        assertEquals(64 * 1024, api.verifyCapabilities().maxRunContentBytes)
        assertEquals(3 * 1024 * 1024, api.verifyCapabilities().maxConversationBytes)
        assertFalse(api.verifyCapabilities().attachments)
        runLimit = -1
        try { api.verifyCapabilities(); fail("Accepted an invalid size") }
        catch (_: GenerativeServerProtocolException) { }
    }

    @Test fun rejectsCapabilitiesWithoutConfigurationOrEvents() = runBlocking {
        val wire = object : GenerativeServerWire {
            override fun authenticate(identity: PairedIdentity) = AccessToken("bearer", 900)
            override fun events(token: AccessToken, sessionId: String, after: Long) = emptyList<SessionEvent>()
            override fun rpc(token: AccessToken, request: RpcRequest) = RpcReply(request.id, true, Json.parseToJsonElement(
                """{"protocol":5,"operations":["session.list","session.open","session.get","session.run","session.cancel","session.save","session.delete","provider.catalog"],"chat_features":{"version":1,"text_generation":true,"streaming":true}}"""))
        }
        val sessions = GenerativeServerSessions(GenerativeServerClient(wire, PairedIdentity("c", "secret", "s")))
        try { sessions.verifyCapabilities(); fail("Accepted incomplete capabilities") }
        catch (_: GenerativeServerProtocolException) { }
    }
}
