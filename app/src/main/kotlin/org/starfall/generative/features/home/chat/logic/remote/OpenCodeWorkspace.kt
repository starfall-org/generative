package org.starfall.generative.features.home.chat.logic.remote

import org.starfall.generative.features.home.chat.model.RemoteActionFailure
import org.starfall.generative.features.home.chat.model.RemoteWorkspaceState
import org.starfall.generative.features.home.shared.model.WorkspaceDirectory
import org.starfall.generative.features.home.shared.model.WorkspaceDirectoryListing
import org.starfall.generative.features.home.shared.model.workspaceChildPath
import org.starfall.generative.features.home.shared.model.workspacePathName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.DataInputStream
import java.util.Base64
import org.starfall.generative.integrations.generativeserver.ServerAttachmentSource
import org.starfall.generative.integrations.opencode.OPEN_CODE_MAX_ATTACHMENT_BYTES
import org.starfall.generative.integrations.opencode.OpenCodeApi
import org.starfall.generative.integrations.opencode.OpenCodeChat
import org.starfall.generative.integrations.opencode.OpenCodeHttpException
import org.starfall.generative.integrations.opencode.OpenCodePromptFile
import org.starfall.generative.integrations.opencode.OpenCodeReplyEvents
import org.starfall.generative.integrations.opencode.eventType
import org.starfall.generative.integrations.opencode.listItem
import org.starfall.generative.shared.model.ChatRole
import org.starfall.generative.shared.model.Conversation
import org.starfall.generative.shared.model.MessageVersion
import org.starfall.generative.shared.model.StoredMessage

/** Owns the active OpenCode connection. All jobs are cancelled when the runtime changes. */
internal class OpenCodeWorkspace(
    private val id: String,
    private val api: OpenCodeApi,
    parentScope: CoroutineScope,
    private val state: MutableStateFlow<RemoteWorkspaceState>,
    private val loadLastSession: suspend (String) -> String?,
    private val saveLastSession: suspend (String, String?) -> Unit,
    private val resolveAttachment: (String) -> ServerAttachmentSource?,
    private val restoreAttachment: suspend (String, String) -> String?,
) {
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private var closed = false
    private lateinit var chat: OpenCodeChat
    private var defaultDirectory: String? = null
    private var sessionKey = id
    private var operation: Job? = null
    private var interrupt: Job? = null
    private var pendingDeletes = 0
    private var runningId: String? = null
    private var pendingNewSession: Conversation? = null
    var selectionRevision = 0L
        private set

    fun close() {
        closed = true
        scope.cancel()
    }

    suspend fun connect(directory: String?) {
        val defaultPath = api.defaultDirectory()
        defaultDirectory = defaultPath
        loadDirectory(directory ?: defaultPath)
    }

    suspend fun directories(path: String?): WorkspaceDirectoryListing {
        val directory = path ?: defaultDirectory ?: api.defaultDirectory()
        val children = api.directories(directory).map { child ->
            WorkspaceDirectory(workspacePathName(child), workspaceChildPath(directory, child))
        }.distinctBy { it.path }
        return WorkspaceDirectoryListing(directory, children)
    }

    suspend fun switchDirectory(directory: String, persist: suspend () -> Unit) {
        val current = state.value
        check(!closed && !current.busy && !current.running)
        state.update { it.copy(busy = true) }
        var switched = false
        try {
            if (directory == current.openCodeDirectory && !current.error) {
                persist()
            } else {
                loadDirectory(directory, persist)
                switched = true
            }
        } finally {
            if (!switched && !closed) state.update { it.copy(busy = false) }
        }
    }

    private suspend fun loadDirectory(directory: String, persist: suspend () -> Unit = {}) {
        val nextChat = OpenCodeChat(api, directory, restoreAttachment)
        val providers = nextChat.providers()
        val items = nextChat.list()
        val nextKey = if (directory == defaultDirectory) id else "opencode-directory:${id.length}:$id$directory"
        val remembered = loadLastSession(nextKey)?.takeIf { previous -> items.any { it.id == previous } }
        currentCoroutineContext().ensureActive()
        check(!closed)
        persist()
        currentCoroutineContext().ensureActive()
        check(!closed)
        selectionRevision++
        chat = nextChat
        sessionKey = nextKey
        pendingNewSession = null
        state.update { it.copy(items = items, providers = providers, openCodeDirectory = directory, connecting = false,
            conversation = null, loadingConversationId = remembered, actionFailure = null, error = false, connectionFailure = null,
            providerId = providers.firstOrNull()?.id.orEmpty(),
            modelId = providers.firstOrNull()?.config?.modelIds?.firstOrNull().orEmpty(),
            busy = remembered != null) }
        if (remembered != null) openConversation(remembered)
    }

    fun select(sessionId: String) {
        val current = state.value
        if (!::chat.isInitialized || current.running || (current.busy && current.loadingConversationId == null) ||
            current.items.none { it.id == sessionId } || current.loadingConversationId == sessionId) return
        if (current.loadingConversationId != null) operation?.cancel()
        openConversation(sessionId)
    }

    private fun openConversation(sessionId: String) {
        selectionRevision++
        state.update { it.copy(busy = true, conversation = null, loadingConversationId = sessionId) }
        perform(RemoteActionFailure.CONVERSATION_LOAD_FAILED) {
            val conversation = chat.open(sessionId)
            saveLastSession(sessionKey, sessionId)
            currentCoroutineContext().ensureActive()
            state.update { current ->
                val hasModel = conversation.providerId.isNotBlank() && conversation.modelId.isNotBlank()
                val available = current.providers.any {
                    it.id == conversation.providerId && it.config.modelIds?.contains(conversation.modelId) == true
                }
                current.copy(conversation = conversation,
                    providerId = if (!hasModel) current.providerId else conversation.providerId.takeIf { available }.orEmpty(),
                    modelId = if (!hasModel) current.modelId else conversation.modelId.takeIf { available }.orEmpty())
            }
        }
    }

    fun newChat() {
        val current = state.value
        if (!::chat.isInitialized || current.running || (current.busy && current.loadingConversationId == null)) return
        if (current.loadingConversationId != null) operation?.cancel()
        selectionRevision++
        pendingNewSession = null
        state.update { it.copy(conversation = null, loadingConversationId = null) }
        perform { saveLastSession(sessionKey, null) }
    }

    fun selectModel(provider: String, model: String) {
        state.update { current ->
            if (current.busy || current.running || current.providers.none {
                    it.id == provider && it.config.modelIds?.contains(model) == true
                }) current
            else current.copy(providerId = provider, modelId = model, actionFailure = null)
        }
    }

    suspend fun send(text: String, files: List<String>): Boolean {
        val current = state.value
        if (!::chat.isInitialized || !current.canSubmit || (text.isBlank() && files.isEmpty()) ||
            text.toByteArray(Charsets.UTF_8).size > current.capabilities.maxRunContentBytes ||
            current.providerId.isBlank()) return false
        val accepted = if (files.isNotEmpty()) CompletableDeferred<Boolean>() else null
        perform(RemoteActionFailure.GENERATION_FAILED) {
            val attachments = try {
                if (files.isEmpty()) emptyList() else prepareAttachments(files)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                state.update { it.copy(actionFailure = RemoteActionFailure.ATTACHMENT_UPLOAD_FAILED) }
                return@perform
            }
            val providerId = current.providerId
            val modelId = current.modelId
            val existing = current.conversation ?: pendingNewSession
            val session = if (existing == null) {
                val created = try {
                    chat.create(providerId, modelId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    state.update { it.copy(actionFailure = RemoteActionFailure.CONVERSATION_CREATE_FAILED) }
                    return@perform
                }
                if (accepted == null) {
                    publish(created)
                    rememberSession(created.id)
                } else {
                    pendingNewSession = created
                }
                created
            } else {
                if (existing.providerId != providerId || existing.modelId != modelId) {
                    chat.api.setModel(existing.id, providerId, modelId)
                }
                existing
            }
            streamTurn(session, providerId, modelId, text, files, attachments) {
                accepted?.complete(true)
            }
        }
        // A rejected attachment prompt leaves the current composer intact.
        if (accepted != null) operation?.invokeOnCompletion { accepted.complete(false) }
        return accepted?.await() ?: true
    }

    private suspend fun rememberSession(sessionId: String) {
        // The server already owns the session even if local preferences cannot be written.
        try { saveLastSession(sessionKey, sessionId) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { }
    }

    private suspend fun prepareAttachments(files: List<String>): List<OpenCodePromptFile> = withContext(Dispatchers.IO) {
        var remaining = OPEN_CODE_MAX_ATTACHMENT_BYTES
        files.map { reference ->
            currentCoroutineContext().ensureActive()
            val source = requireNotNull(resolveAttachment(reference))
            require(source.sizeBytes in 1..remaining)
            remaining -= source.sizeBytes
            val bytes = ByteArray(source.sizeBytes.toInt())
            DataInputStream(source.file.inputStream()).use { input ->
                input.readFully(bytes)
                require(input.read() == -1)
            }
            val data = Base64.getEncoder().encodeToString(bytes)
            OpenCodePromptFile("data:${source.mimeType};base64,$data", source.file.name)
        }
    }

    private suspend fun streamTurn(
        session: Conversation, providerId: String, modelId: String, text: String,
        references: List<String>, attachments: List<OpenCodePromptFile>, onAccepted: () -> Unit,
    ) = coroutineScope {
        val ready = CompletableDeferred<Unit>()
        val reply = CompletableDeferred<OpenCodeReplyEvents>()
        val events = launch {
            try {
                chat.api.events().collect { event ->
                    if (event.eventType() == "server.connected") {
                        ready.complete(Unit)
                    } else {
                        val message = reply.await().message(event) ?: return@collect
                        state.update { current ->
                            val active = current.conversation?.takeIf { it.id == session.id } ?: return@update current
                            val existing = active.messages.indexOfFirst { it.id == message.id }
                            val messages = if (existing < 0) active.messages + message
                            else active.messages.toMutableList().apply { this[existing] = message }
                            current.copy(conversation = active.copy(
                                messages = messages,
                                structuralRevision = active.structuralRevision + if (existing < 0) 1 else 0
                            ))
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // History polling remains authoritative when the event connection is unavailable.
            } finally {
                ready.complete(Unit)
            }
        }
        try {
            withTimeoutOrNull(1_000) { ready.await() }
            val prompt = try {
                if (attachments.isEmpty()) chat.api.prompt(session.id, text)
                else withContext(Dispatchers.Default) { chat.api.prompt(session.id, text, attachments) }
            } catch (failure: OpenCodeHttpException) {
                if (attachments.isEmpty() || failure.status !in setOf(400, 413, 415, 422)) throw failure
                state.update { it.copy(actionFailure = RemoteActionFailure.ATTACHMENT_UPLOAD_FAILED) }
                return@coroutineScope
            }
            val submitted = StoredMessage(prompt, ChatRole.USER, listOf(MessageVersion(content = text, files = references)))
            val newSession = state.value.conversation == null
            pendingNewSession = null
            onAccepted()
            runningId = session.id
            state.update { it.copy(running = true) }
            publish(session.copy(
                messages = session.messages + submitted, providerId = providerId, modelId = modelId,
                structuralRevision = session.structuralRevision + 1
            ))
            reply.complete(OpenCodeReplyEvents(session.id, prompt, providerId, modelId))
            if (newSession) rememberSession(session.id)

            val completed = withTimeoutOrNull(10 * 60 * 1000L) {
                while (true) {
                    val turn = chat.readTurn(session.id, prompt)
                    if (turn.outcome != null) return@withTimeoutOrNull turn
                    if (turn.messages.any { it.id == prompt }) {
                        state.update { current ->
                            val active = current.conversation?.takeIf { it.id == session.id } ?: return@update current
                            val messages = mergeHistory(turn.messages, active.messages)
                            current.copy(conversation = active.copy(
                                messages = messages,
                                structuralRevision = active.structuralRevision +
                                    if (messages.map { it.id } == active.messages.map { it.id }) 0 else 1
                            ))
                        }
                    }
                    delay(1_000)
                }
                @Suppress("UNREACHABLE_CODE")
                null
            }
            events.cancelAndJoin()
            if (completed != null) {
                // An idle record confirms execution ended, not that history includes every SSE reply.
                val active = state.value.conversation?.takeIf { it.id == session.id } ?: return@coroutineScope
                var messages = mergeHistory(completed.messages, active.messages)
                val revision = active.structuralRevision + 1
                publish(active.copy(messages = messages, structuralRevision = revision))
                if (messages != completed.messages) {
                    // Give a lagging history one bounded chance to catch up. Keep known content
                    // if the read fails or the server still has not caught up.
                    val refreshed = try {
                        withTimeoutOrNull(3_000) {
                            delay(1_000)
                            chat.readTurn(session.id, prompt)
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                    if (refreshed?.outcome != null) {
                        messages = mergeHistory(refreshed.messages, messages)
                        publish(active.copy(messages = messages, structuralRevision = revision + 1))
                    }
                }
                val metadata = try { chat.session(session.id) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
                if (metadata != null) {
                    val current = state.value.conversation?.takeIf { it.id == session.id } ?: return@coroutineScope
                    publish(metadata.copy(messages = messages, structuralRevision = current.structuralRevision))
                }
            }
            if (completed == null || completed.outcome == "failed") {
                state.update { it.copy(actionFailure = RemoteActionFailure.GENERATION_FAILED) }
            }
        } finally {
            events.cancel()
            runningId = null
            interrupt?.cancel()
        }
    }

    private fun mergeHistory(history: List<StoredMessage>, visible: List<StoredMessage>): List<StoredMessage> {
        val visibleById = visible.associateBy { it.id }
        val seen = history.mapTo(hashSetOf()) { it.id }
        return history.map { stored ->
            val live = visibleById[stored.id]
            when {
                live == null -> stored
                stored.role == ChatRole.MODEL -> mergeStreamingReply(stored, live)
                stored.files.isEmpty() && live.files.isNotEmpty() ->
                    stored.copy(versions = listOf(stored.activeVersion.copy(files = live.files)))
                else -> stored
            }
        } + visible.filter { it.id !in seen }
    }

    private fun mergeStreamingReply(stored: StoredMessage, visible: StoredMessage): StoredMessage {
        val durable = stored.activeVersion
        val live = visible.activeVersion
        val liveTools = live.toolActivity.associateBy { it.id }
        val durableIds = durable.toolActivity.mapTo(hashSetOf()) { it.id }
        val tools = durable.toolActivity.map { tool ->
            liveTools[tool.id]?.takeIf { tool.status == "running" } ?: tool
        } + live.toolActivity.filter { it.id !in durableIds }
        val reasoning = live.reasoningContent?.takeIf {
            it.startsWith(durable.reasoningContent.orEmpty())
        } ?: durable.reasoningContent
        return stored.copy(versions = listOf(durable.copy(
            content = live.content.takeIf { it.startsWith(durable.content) } ?: durable.content,
            reasoningContent = reasoning,
            reasoningContentOffset = if (durable.reasoningContent == null) live.reasoningContentOffset
                else durable.reasoningContentOffset,
            toolActivity = tools
        )))
    }

    fun stop() {
        val sessionId = runningId ?: return
        if (interrupt?.isActive == true) return
        interrupt = scope.launch {
            try { chat.api.interrupt(sessionId) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { state.update { it.copy(actionFailure = RemoteActionFailure.OPERATION_FAILED) } }
        }
    }

    fun rename(sessionId: String, title: String) {
        if (!::chat.isInitialized || state.value.busy || state.value.running || title.isBlank()) return
        perform {
            chat.api.rename(sessionId, title)
            state.update { current ->
                current.copy(
                    items = current.items.map { if (it.id == sessionId) it.copy(title = title) else it },
                    conversation = current.conversation?.let { if (it.id == sessionId) it.copy(title = title) else it }
                )
            }
        }
    }

    fun delete(sessionId: String) {
        if (!::chat.isInitialized || state.value.running || (state.value.busy && pendingDeletes == 0)) return
        // Queue drawer multi-selection deletions in the order they were requested.
        val previous = operation
        pendingDeletes++
        state.update { it.copy(busy = true, actionFailure = null) }
        operation = scope.launch {
            previous?.join()
            try {
                chat.api.delete(sessionId)
                val active = state.value.conversation?.id == sessionId
                state.update { it.copy(items = it.items.filterNot { row -> row.id == sessionId },
                    conversation = it.conversation?.takeUnless { conversation -> conversation.id == sessionId }) }
                if (active) saveLastSession(sessionKey, null)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { state.update { it.copy(actionFailure = RemoteActionFailure.OPERATION_FAILED) } }
            finally {
                pendingDeletes--
                if (!closed) state.update { it.copy(busy = pendingDeletes > 0) }
            }
        }
    }

    private fun publish(conversation: Conversation) {
        state.update { current ->
            current.copy(conversation = conversation, items =
                (listOf(conversation.listItem()) + current.items.filterNot { it.id == conversation.id })
                    .sortedByDescending { it.updatedAt })
        }
    }

    private fun perform(failure: RemoteActionFailure = RemoteActionFailure.OPERATION_FAILED, action: suspend () -> Unit) {
        state.update { it.copy(busy = true, actionFailure = null) }
        operation = scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                state.update { it.copy(actionFailure = failure) }
            } finally {
                if (isActive) state.update { it.copy(busy = false, running = false, loadingConversationId = null) }
            }
        }
    }
}
