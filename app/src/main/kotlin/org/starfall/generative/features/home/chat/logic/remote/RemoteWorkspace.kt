package org.starfall.generative.features.home.chat.logic.remote

import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.starfall.generative.features.home.chat.model.RemoteActionFailure
import org.starfall.generative.features.home.chat.model.RemoteConnectionFailure
import org.starfall.generative.features.home.chat.model.RemoteWorkspaceState
import org.starfall.generative.features.home.chat.model.VoiceChatReply
import org.starfall.generative.features.home.chat.model.VoiceChatRuntime
import org.starfall.generative.features.home.shared.model.WorkspaceDirectory
import org.starfall.generative.features.home.shared.model.WorkspaceDirectoryListing
import org.starfall.generative.integrations.opencode.OpenCodeApi
import org.starfall.generative.integrations.generativeserver.RemoteCacheScope
import org.starfall.generative.integrations.generativeserver.RemoteConversationCache
import org.starfall.generative.integrations.generativeserver.*
import org.starfall.generative.shared.model.ChatRole
import org.starfall.generative.shared.model.Conversation
import org.starfall.generative.shared.model.provider.ModelProvider

class RemoteWorkspace(private val sessionFactory: suspend (String) -> GenerativeServerSessions, private val scope: CoroutineScope,
    private val loadLastSession: suspend (String) -> String? = { null },
    private val saveLastSession: suspend (String, String?) -> Unit = { _, _ -> },
    private val loadActivation: (suspend () -> String?)? = null,
    private val saveActivation: suspend (String?) -> Unit = {},
    cache: RemoteConversationCache? = null,
    private val cacheScope: suspend (String) -> RemoteCacheScope? = { null },
    private val resolveLocalProvider: suspend (ModelProvider) -> ModelProvider = { it },
    private val openCodeFactory: suspend (String) -> OpenCodeApi? = { null },
    private val resolveAttachment: (String) -> ServerAttachmentSource? = { null },
    private val resolveOpenCodeAttachment: (String) -> ServerAttachmentSource? = resolveAttachment,
    private val restoreOpenCodeAttachment: suspend (String, String) -> String? = { _, _ -> null },
    private val loadWorkspaceDirectory: suspend (String) -> String? = { null },
    private val saveWorkspaceDirectory: suspend (String, String) -> Unit = { _, _ -> }) {
    private val mutable = MutableStateFlow(RemoteWorkspaceState(restoring = loadActivation != null))
    val state: StateFlow<RemoteWorkspaceState> = mutable.asStateFlow()
    private var generation = 0L
    private var sessions: GenerativeServerSessions? = null
    private var stream: Job? = null
    private var attachmentUpload: Job? = null
    private var loadingConversation: Job? = null
    private var openingConnection: Job? = null
    private var openCode: OpenCodeWorkspace? = null
    private var requestId: String? = null
    private var serverProviders = emptyList<ModelProvider>()
    private var localProviders = emptyList<ModelProvider>()
    private var providerKeys = emptyMap<String, List<ServerProviderKey>>()
    private var pendingSelection: Pair<String, String>? = null
    private val lastSession = mutableMapOf<String, String?>()
    // Event sequence numbers belong to the active server session, not the durable chat.
    // Keep cursors only while this connection is active; never restore them after reconnect.
    private val eventCursors = mutableMapOf<String, Long>()
    private var activeCacheScope: RemoteCacheScope? = null
    private val workspaceCache = RemoteWorkspaceCache(cache)

    private data class VoiceRuntimeIdentity(
        val connectionId: String,
        val credentialRevision: Long,
        val openCodeDirectory: String?,
        val workspaceDirectory: String?,
        val providerId: String,
        val modelId: String,
        val keyId: String?,
    )

    internal fun voiceRuntime(connectionId: String, credentialRevision: Long, speaking: Boolean): VoiceChatRuntime? {
        val current = state.value
        if (!current.enabled || current.restoring || current.connectionId != connectionId ||
            current.loadingConversationId != null) return null

        val reply = current.conversation?.messages?.lastOrNull { it.role == ChatRole.MODEL }
        val version = reply?.activeVersion
        return VoiceChatRuntime(
            identity = VoiceRuntimeIdentity(connectionId, credentialRevision, current.openCodeDirectory,
                current.workspaceDirectory, current.providerId, current.modelId, current.keyId),
            conversationId = current.conversation?.id,
            selectionRevision = generation to openCode?.selectionRevision,
            ready = current.canSubmit && current.providerId.isNotBlank() && current.pendingKeys.isEmpty(),
            busy = current.busy || current.running,
            failed = current.error || current.actionFailure != null || version?.generationError != null,
            reply = reply?.takeUnless { version?.generationInterrupted == true || version?.generationError != null }
                ?.let { VoiceChatReply(it.id, it.content) },
            speaking = speaking,
        )
    }

    /** Local metadata is scoped to the active connection and never includes resolved credentials. */
    fun setLocalProviders(connectionId: String, providers: List<ModelProvider>) {
        if (mutable.value.connectionId != connectionId || mutable.value.openCode) return
        localProviders = providers
        mutable.update { state ->
            val (combined, localIds) = combinedProviders(serverProviders, localProviders, state.capabilities.mobileProviders, state.capabilities.providerOptions)
            val valid = combined.any { it.id == state.providerId && it.config.modelIds?.contains(state.modelId) == true }
            val selection = if (valid) state.providerId to state.modelId
                else state.snapshot?.let { selectionFor(it, combined) } ?: ("" to "")
            state.copy(providers = combined, localProviderIds = localIds,
                providerId = selection.first, modelId = selection.second,
                keyId = state.keyId.takeIf { valid })
        }
    }

    private val activationWrites = Mutex()
    private val workspaceDirectoryWrites = Mutex()
    private var activationError = false
    init {
        if (loadActivation != null) scope.launch {
            try {
                val id = loadActivation()
                if (generation != 0L) return@launch
                if (id == null) mutable.value = RemoteWorkspaceState() else enable(id)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (generation == 0L) mutable.value = RemoteWorkspaceState(enabled = true, error = true) }
        }
    }
    private fun persistActivation(id: String?, epoch: Long): Job = scope.launch {
            try { activationWrites.withLock { if (epoch == generation) saveActivation(id) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (epoch == generation) { activationError = true; mutable.update { it.copy(error = true) } } }
    }

    private fun resetConnection() {
        generation++
        attachmentUpload?.cancel()
        loadingConversation?.cancel()
        loadingConversation = null
        openingConnection?.cancel()
        openingConnection = null
        openCode?.close()
        openCode = null
        stream?.cancel()
        stream = null
        sessions?.close()
        sessions = null
        requestId = null
        eventCursors.clear()
        activeCacheScope = null
        providerKeys = emptyMap()
        pendingSelection = null
        serverProviders = emptyList()
        localProviders = emptyList()
    }

    fun disable() {
        resetConnection()
        mutable.value = RemoteWorkspaceState()
        persistActivation(null, generation)
    }
    fun profileRemoved() {
        resetConnection()
        mutable.value = RemoteWorkspaceState(enabled = true, error = true)
    }
    fun enable(id: String) {
        resetConnection()
        val epoch = generation
        activationError = false
        mutable.value = RemoteWorkspaceState(enabled = true, connectionId = id, busy = true, connecting = true)
        val activation = persistActivation(id, epoch)
        openingConnection = scope.launch {
            var opening: GenerativeServerSessions? = null
            var verified = false
            try {
                activation.join()
                if (epoch != generation) return@launch
                if (activationError) { mutable.update { it.copy(busy = false, connecting = false, error = true) }; return@launch }
                val directory = cacheOrNull { workspaceDirectoryWrites.withLock { loadWorkspaceDirectory(id) } }
                if (epoch != generation) return@launch
                mutable.update { it.copy(workspaceDirectory = directory) }
                val openCodeApi = openCodeFactory(id)
                if (epoch != generation) return@launch
                if (openCodeApi != null) {
                    val workspace = OpenCodeWorkspace(
                        id, openCodeApi, scope, mutable, loadLastSession, saveLastSession, resolveOpenCodeAttachment,
                        restoreOpenCodeAttachment
                    )
                    openCode = workspace
                    mutable.update { it.copy(openCode = true) }
                    workspace.connect(directory)
                    return@launch
                }
                // Private, encrypted cache provides an immediate read-only view while
                // the server is checked; the server list/revision is authoritative.
                val owner = cacheOrNull { cacheScope(id) }
                val remembered = if (lastSession.containsKey(id)) lastSession[id] else cacheOrNull { loadLastSession(id) }
                val localList = workspaceCache.list(owner)
                val initial = remembered?.let { previous ->
                    localList?.firstOrNull { it.id == previous && it.deletedAt == null }
                        ?.let { row -> workspaceCache.cached(previous, owner)?.takeIf { it.revision == row.revision } }
                }
                if (epoch != generation) return@launch
                activeCacheScope = owner
                if (localList != null) mutable.update { it.copy(
                    items = localList.filter { row -> row.deletedAt == null }.map { row -> row.ui() },
                    revisions = localList.filter { row -> row.deletedAt == null }.associate { row -> row.id to row.revision },
                    snapshot = initial, conversation = initial?.ui()) }

                val api = sessionFactory(id)
                opening = api
                if (epoch != generation) return@launch
                api.withConnection {
                    val capabilities = api.verifyCapabilities()
                    verified = true
                    val catalog = api.catalog()
                    val providers = catalog.textProviders()
                    val list = api.list().filter { it.deletedAt == null }
                    val prior = remembered?.takeIf { previous ->
                        mutable.value.loadingConversationId == null && list.any { it.id == previous }
                    }
                    val hint = prior?.let { previous ->
                        (initial?.takeIf { it.sessionId == previous } ?: workspaceCache.cached(previous, owner))
                            ?.takeIf { item -> list.any { it.id == previous && it.revision == item.revision } }
                    }
                    val opened = prior?.let {
                        try {
                            api.open(it, hint).also { snapshot -> snapshot.ui() }
                        } catch (failure: Exception) {
                            if (!isConversationLoadFailure(failure)) throw failure
                            null
                        }
                    }
                    if (epoch != generation) return@withConnection
                    // Complete the cache checkpoint before declaring activation ready,
                    // so an immediate app close/reconnect cannot lose the fetched chat.
                    workspaceCache.storeList(list, owner)
                    if (opened != null) workspaceCache.store(opened, owner)
                    if (epoch != generation) return@withConnection
                    sessions = api
                    providerKeys = catalog.providers.filter { it.keySelectionRequired }.associate { p -> p.id to p.keys.filter { it.availability == "available" } }
                    serverProviders = providers
                    val (combined, localIds) = combinedProviders(serverProviders, localProviders, capabilities.mobileProviders, capabilities.providerOptions)
                    val diagnostics = catalog.modelDiagnostics()
                    val defaultSelection = providers.asSequence().filter { it.id !in providerKeys }
                        .flatMap { provider -> provider.config.modelIds.orEmpty().asSequence().map { provider.id to it } }
                        .firstOrNull { it !in diagnostics }
                    // A tap on a cached drawer row takes precedence over automatic restoration.
                    val requested = mutable.value.loadingConversationId
                    val revisions = list.associate { it.id to it.revision }
                    val next = requested?.takeIf { it != prior && it in revisions }
                    val target = requested ?: prior
                    val visible = opened?.takeIf { it.sessionId == target } ?: mutable.value.snapshot?.takeIf {
                        next != null && it.sessionId == next && it.revision == revisions[next]
                    }
                    val selected = if (visible != null) selectionFor(visible, combined)
                        else defaultSelection ?: ("" to "")
                    val missing = target != null && visible == null && next == null
                    mutable.value = RemoteWorkspaceState(enabled = true, connectionId = id, items = list.map { it.ui() }, revisions = revisions, providers = combined, localProviderIds = localIds,
                        providerId = selected.first, modelId = selected.second, snapshot = visible,
                        conversation = visible?.ui(), busy = next != null, capabilities = capabilities, catalogDiagnostics = diagnostics,
                        workspaceDirectory = directory,
                        actionFailure = RemoteActionFailure.CONVERSATION_LOAD_FAILED.takeIf { missing })
                    if (next != null) select(next)
                }
            } catch (e: CancellationException) { throw e }
            catch (failure: Exception) {
                val reason = remoteConnectionFailure(failure)
                if (epoch != generation) return@launch
                val requested = mutable.value.loadingConversationId
                mutable.update { it.copy(busy = false, connecting = false, loadingConversationId = null, error = true,
                    connectionFailure = if (verified && reason == RemoteConnectionFailure.UNAVAILABLE &&
                        failure !is IOException) {
                        RemoteConnectionFailure.CHAT_LOAD_FAILED
                    } else reason) }
                if (requested != null) select(requested)
            }
            finally { if (sessions !== opening) opening?.close() }
        }
    }

    internal suspend fun workspaceDirectories(connectionId: String, path: String?): WorkspaceDirectoryListing {
        val current = mutable.value
        val epoch = generation
        check(current.connectionId == connectionId && !current.connecting)
        val listing = openCode?.directories(path) ?: run {
            check(current.capabilities.workspaceBrowsing)
            val page = checkNotNull(sessions).workspaceDirectories(path)
            WorkspaceDirectoryListing(page.pwd, page.workspaces.map { WorkspaceDirectory(it.name, it.pwd) })
        }
        check(epoch == generation)
        return listing
    }

    internal suspend fun selectWorkspaceDirectory(connectionId: String, path: String) {
        val current = mutable.value
        val epoch = generation
        check(current.connectionId == connectionId && !current.connecting && path.isNotBlank())
        if (current.workspaceDirectory == path && !current.error) return
        suspend fun persist() = workspaceDirectoryWrites.withLock {
            check(epoch == generation)
            saveWorkspaceDirectory(connectionId, path)
            check(epoch == generation)
        }
        val workspace = openCode
        if (workspace != null) {
            workspace.switchDirectory(path, ::persist)
        } else {
            check(current.capabilities.workspaceBrowsing && sessions != null)
            persist()
        }
        mutable.update { it.copy(workspaceDirectory = path) }
    }

    fun selectModel(provider: String, model: String) {
        openCode?.let { return it.selectModel(provider, model) }
        val current = mutable.value
        if (current.busy || current.running || !current.providers.any { it.id == provider && it.config.modelIds?.contains(model) == true }) return
        // A rejected catalog model is selectable for inspection but never sent to the server.
        if (current.catalogDiagnostics.containsKey(provider to model)) {
            applyModelSelection(provider, model, null)
            return
        }
        val keys = providerKeys[provider]
        if (keys != null) {
            if (keys.isEmpty()) {
                mutable.update { it.copy(actionFailure = RemoteActionFailure.OPERATION_FAILED,
                    providerDiagnostic = "auth_required: provider.keyId") }
                return
            }
            pendingSelection = provider to model
            mutable.update { it.copy(pendingKeys = keys) }
        } else applyModelSelection(provider, model, null)
    }
    private fun applyModelSelection(provider: String, model: String, key: String?) {
        pendingSelection = null
        val current = mutable.value
        mutable.update { it.copy(providerId = provider, modelId = model, keyId = key, pendingKeys = emptyList(), actionFailure = null, providerDiagnostic = null) }
        if (current.snapshot != null && (current.providerId != provider || current.modelId != model)) {
            change(current.snapshot.sessionId) { snap -> JsonObject(snap.conversation +
                ("provider_id" to JsonPrimitive(provider)) + ("model_id" to JsonPrimitive(model))) }
        }
    }
    fun selectKey(id: String) {
        val selection = pendingSelection ?: return
        if (mutable.value.pendingKeys.none { it.id == id }) return
        applyModelSelection(selection.first, selection.second, id)
    }
    fun dismissKeySelection() { pendingSelection = null; mutable.update { it.copy(pendingKeys = emptyList()) } }
    fun select(id: String) {
        openCode?.let { return it.select(id) }
        val connecting = mutable.value.connecting
        val connection = mutable.value.connectionId ?: return
        val owner = activeCacheScope
        val api = sessions
        if (api == null && owner == null) return
        val expected = mutable.value.revisions[id] ?: return
        if (mutable.value.loadingConversationId == id) return
        loadingConversation?.cancel()
        // Browsing the cache during a handshake must keep the activation job alive.
        val epoch = if (connecting) generation else ++generation
        attachmentUpload?.cancel()
        stream?.cancel(); requestId = null
        val current = mutable.value.snapshot?.takeIf { it.sessionId == id && it.revision == expected }
        mutable.update { it.copy(snapshot = current, conversation = it.conversation.takeIf { current != null },
            loadingConversationId = id, busy = true, running = false, error = !connecting && api == null) }
        loadingConversation = scope.launch { try {
            val hint = current ?: workspaceCache.cached(id, owner)?.takeIf { it.revision == expected }
            currentCoroutineContext().ensureActive()
            if (epoch != generation || mutable.value.loadingConversationId != id) return@launch
            if (connecting) {
                // A malformed cache entry can still be recovered from the server.
                if (hint != null) cacheOrNull { mutable.update { setSnapshot(it, hint) } }
                return@launch
            }
            if (hint != null) mutable.update { setSnapshot(it, hint) }
            if (api == null) {
                // Offline browsing stays read-only, but remembers the last viewed chat.
                lastSession[connection] = id
                cacheOrNull { saveLastSession(connection, id) }
                if (epoch == generation) mutable.update { it.copy(loadingConversationId = null, busy = false, error = true) }
                return@launch
            }
            val snap = api.withConnection { api.open(id, hint) }
            if (epoch != generation) return@launch
            lastSession[connection] = id
            cacheOrNull { saveLastSession(connection, id) }
            if (epoch != generation) return@launch
            workspaceCache.store(snap, owner)
            if (epoch == generation) mutable.update { setSnapshot(it, snap).copy(loadingConversationId = null, busy = false, error = false, actionFailure = null, providerDiagnostic = null, connectionFailure = null) }
        } catch (e: CancellationException) { throw e }
        catch (failure: Exception) {
            val conversationFailed = api != null && isConversationLoadFailure(failure)
            if (epoch == generation) mutable.update { it.copy(loadingConversationId = null, busy = false, error = !conversationFailed,
                connectionFailure = if (conversationFailed) null else remoteConnectionFailure(failure),
                actionFailure = if (conversationFailed) RemoteActionFailure.CONVERSATION_LOAD_FAILED else null) }
        } }
    }
    fun newChat() {
        openCode?.let { return it.newChat() }
        if (sessions == null && mutable.value.busy) return
        loadingConversation?.cancel()
        generation++
        attachmentUpload?.cancel()
        stream?.cancel(); requestId = null
        mutable.value.connectionId?.let { connection ->
            lastSession[connection] = null
            val epoch = generation
            scope.launch {
                try { saveLastSession(connection, null) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { if (epoch == generation) mutable.update { it.copy(error = true) } }
            }
        }
        mutable.update { it.copy(snapshot = null, conversation = null, running = false, loadingConversationId = null, busy = false, error = sessions == null, actionFailure = null, providerDiagnostic = null) }
    }
    suspend fun send(text: String, files: List<String>): Boolean {
        openCode?.let { return it.send(text, files) }
        val current = mutable.value; val api = sessions ?: return false
        if (!current.canSubmit || (text.isBlank() && files.isEmpty()) ||
            (files.isNotEmpty() && current.capabilities.attachmentUpload == null) ||
            current.providers.none { it.id == current.providerId && it.config.modelIds?.contains(current.modelId) == true }) return false
        if (providerKeys.containsKey(current.providerId) && current.keyId == null) {
            selectModel(current.providerId, current.modelId)
            return false
        }
        if (text.toByteArray(Charsets.UTF_8).size > current.capabilities.maxRunContentBytes) return false
        // The server currently runs only whole snapshots. Keep the draft if the
        // existing history and new turn cannot safely fit that bounded envelope.
        val size = current.snapshot?.conversation?.toString()?.toByteArray(Charsets.UTF_8)?.size ?: 0
        if (size.toLong() + text.toByteArray(Charsets.UTF_8).size + 16 * 1024 > current.capabilities.maxConversationBytes) return false
        val epoch = generation
        val owner = activeCacheScope
        val runtime = if (current.providerId in current.localProviderIds) {
            val provider = localProviders.firstOrNull { "local:" + it.id == current.providerId } ?: return false
            fun selectionIsCurrent(): Boolean {
                val latest = mutable.value
                return epoch == generation && !latest.busy && !latest.running && !latest.error &&
                    latest.providerId == current.providerId && latest.modelId == current.modelId && latest.keyId == current.keyId &&
                    current.providerId in latest.localProviderIds && localProviders.any { it == provider }
            }
            try {
                val resolved = resolveLocalProvider(provider)
                currentCoroutineContext().ensureActive()
                if (!selectionIsCurrent()) return false
                mobileProviderRuntime(resolved, current.providerId, current.modelId, current.capabilities.providerOptions)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (selectionIsCurrent()) {
                    mutable.update { it.copy(actionFailure = localProviderFailure(failure),
                        providerDiagnostic = (failure as? MobileProviderConfigurationException)?.diagnostic) }
                }
                return false
            }
        } else null
        val attachmentIds = if (files.isEmpty()) emptyList()
            else uploadAttachments(api, epoch, requireNotNull(current.capabilities.attachmentUpload), files) ?: return false
        val latest = mutable.value
        if (epoch != generation || !latest.canSubmit || latest.providerId != current.providerId ||
            latest.modelId != current.modelId || latest.keyId != current.keyId ||
            (runtime != null && current.providerId !in latest.localProviderIds)
        ) return false
        val id = current.snapshot?.sessionId ?: UUID.randomUUID().toString()
        val request = UUID.randomUUID().toString()
        requestId = request
        mutable.update { it.copy(busy = true, error = false, actionFailure = null, providerDiagnostic = null) }
        stream = launchConnected(api) {
            try {
                // Reopen to obtain the server's *current* in-memory event cursor.
                // A retained cursor may refer to an expired/restarted session.
                val snap = api.open(id, current.snapshot)
                val startingCursor = snap.eventSeq ?: eventCursors[id] ?: 0L
                if (epoch != generation) return@launchConnected
                mutable.update { publishRunSnapshot(it, snap) }
                if (runtime != null) {
                    if (current.providerId !in mutable.value.localProviderIds) {
                        mutable.update { it.copy(busy = false, actionFailure = RemoteActionFailure.OPERATION_FAILED) }
                        return@launchConnected
                    }
                    api.configureRuntime(id, runtime)
                } else api.configure(id, current.providerId, current.modelId, current.keyId)
                if (epoch != generation) return@launchConnected
                lastSession[current.connectionId!!] = id
                cacheOrNull { saveLastSession(current.connectionId, id) }
                if (epoch != generation) return@launchConnected
                mutable.update { it.copy(running = true, busy = false) }
                // A failed run acknowledgement is ambiguous and is never replayed.
                api.run(id, request, text, attachmentIds)
                api.events(id, startingCursor).collect { event ->
                    if (epoch != generation) return@collect
                    // Advance on every event, including those from another request. The
                    // server expires old events, so restarting at zero would create a gap.
                    eventCursors[id] = event.seq
                    if (event.requestId != request) return@collect
                    when (event.kind) {
                        "delta", "reasoning_delta", "tool_activity" -> {
                            val data = event.data as? JsonObject ?: return@collect
                            mutable.update { state ->
                                state.copy(conversation = state.conversation?.applyRunEvent(event.kind, data))
                            }
                        }
                        "conversation" -> {
                            val data = event.data?.jsonObject ?: return@collect
                            val revision = data.getValue("revision").jsonPrimitive.long
                            val conversation = data.getValue("conversation").jsonObject
                            if (revision <= 0 || conversation["id"]?.jsonPrimitive?.content != id) {
                                throw GenerativeServerProtocolException("Invalid conversation event")
                            }
                            if (revision > (mutable.value.snapshot?.revision ?: 0)) {
                                val update = ServerSnapshot(id, revision, conversation)
                                mutable.update { publishRunSnapshot(it, update) }
                            }
                        }
                        "completed", "error" -> {
                            val updated = api.get(id, mutable.value.snapshot?.takeIf { it.sessionId == id })
                            val list = cacheOrNull { api.list().filter { it.deletedAt == null } }
                            if (epoch == generation) {
                                mutable.update { current ->
                                    val refreshed = if (list == null) current else current.copy(
                                        items = list.map { row -> row.ui() },
                                        revisions = list.associate { row -> row.id to row.revision }
                                    )
                                    publishRunSnapshot(refreshed, updated).copy(
                                        running = false, error = false,
                                        actionFailure = RemoteActionFailure.GENERATION_FAILED.takeIf { event.kind == "error" },
                                        providerDiagnostic = if (event.kind == "error") (event.data as? JsonObject)?.let { data ->
                                            val code = (data["code"] as? JsonPrimitive)?.content ?: return@let null
                                            RpcError(code, "", field = (data["field"] as? JsonPrimitive)?.content).diagnostic
                                        } else null
                                    )
                                }
                                workspaceCache.store(updated, owner)
                                if (list != null && list.any { it.id == id }) workspaceCache.storeList(list, owner)
                            }
                            throw FinishedStream()
                        }
                    }
                }
            } catch (_: FinishedStream) { }
            catch (e: CancellationException) { throw e }
            catch (failure: Exception) {
                // Reload once for authoritative state, without resending the prompt.
                val recovered = cacheOrNull { api.get(id, mutable.value.snapshot?.takeIf { it.sessionId == id }) }
                if (epoch == generation) {
                    mutable.update {
                        val refreshed = if (recovered == null) it else publishRunSnapshot(it, recovered)
                        val providerFailure = remoteProviderFailure(failure)
                        val diagnostic = (failure as? GenerativeServerRpcException)?.rpcError?.diagnostic
                        refreshed.copy(busy = false, running = false, error = providerFailure == null,
                            actionFailure = providerFailure?.takeIf { runtime != null } ?: RemoteActionFailure.GENERATION_FAILED,
                            providerDiagnostic = diagnostic)
                    }
                    if (recovered != null) workspaceCache.store(recovered, owner)
                }
            } finally { if (epoch == generation) requestId = null }
        }
        return true
    }

    internal suspend fun listTools(connectionId: String): List<ServerTool>? {
        val current = mutable.value
        if (current.connectionId != connectionId || !current.capabilities.serverTools) return null
        return sessions?.listTools()
    }

    internal suspend fun setToolEnabled(connectionId: String, id: String, enabled: Boolean): List<ServerTool> {
        val current = mutable.value
        check(current.connectionId == connectionId && current.capabilities.serverToolSettings)
        return checkNotNull(sessions).setToolEnabled(id, enabled)
    }

    private suspend fun uploadAttachments(
        api: GenerativeServerSessions, epoch: Long, limits: ServerAttachmentUploadLimits, files: List<String>,
    ): List<String>? {
        val job = currentCoroutineContext()[Job]
        attachmentUpload = job
        mutable.update { it.copy(busy = true, actionFailure = null, providerDiagnostic = null) }
        try {
            val references = files.distinct()
            require(references.size <= limits.maxFiles)
            val sources = withContext(Dispatchers.IO) {
                references.map { requireNotNull(resolveAttachment(it)) }
            }
            require(sources.all { it.sizeBytes in 0..limits.maxFileBytes } &&
                sources.sumOf { it.sizeBytes } <= limits.maxTotalBytes)
            return api.withConnection { sources.map { api.uploadAttachment(it) } }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (epoch == generation) mutable.update { it.copy(actionFailure = RemoteActionFailure.ATTACHMENT_UPLOAD_FAILED) }
            return null
        } finally {
            if (attachmentUpload === job) attachmentUpload = null
            if (epoch == generation) mutable.update { it.copy(busy = false) }
        }
    }
    fun stop() {
        openCode?.let { return it.stop() }
        val api = sessions ?: return; val id = mutable.value.snapshot?.sessionId ?: return; val request = requestId ?: return
        scope.launch { runCatching { api.cancel(id, request) } }
    }
    fun rename(id: String, title: String) {
        openCode?.let { return it.rename(id, title) }
        change(id) { snap -> JsonObject(snap.conversation + ("title" to JsonPrimitive(title))) }
    }
    fun editMessage(id: String, content: String, files: List<String>): Boolean {
        val snapshot = mutable.value.snapshot ?: return false
        if (files.isNotEmpty() || mutable.value.running || mutable.value.busy) return false
        change(snapshot.sessionId) { snap ->
            editRemoteMessage(snap.conversation, id, content)
        }
        return true
    }
    /**
     * Branch-reset resend: drop the user message and everything after it, then run its text again.
     * The server only appends a new user turn to a run, so a retry must remove the old turn first.
     * Messages with attachments are not replayed because the server cannot reattach them.
     */
    fun resend(messageId: String): Boolean {
        val current = mutable.value
        val message = current.conversation?.messages?.firstOrNull { it.id == messageId } ?: return false
        if (message.role != ChatRole.USER || message.isQueued || message.content.isBlank() || message.files.isNotEmpty()) return false
        if (!current.enabled || current.busy || current.running || current.connectionFailure != null) return false
        // A failed run leaves `error` set; retrying is exactly how it is meant to be cleared.
        if (current.error) mutable.update { it.copy(error = false) }
        val text = message.content
        openCode?.let { workspace -> scope.launch { workspace.send(text, emptyList()) }; return true }
        val sessionId = current.snapshot?.sessionId ?: return false
        if (!mutable.value.canSubmit) return false
        scope.launch {
            val reset = change(sessionId) { snap -> resetRemoteConversationAt(snap.conversation, messageId) } ?: return@launch
            reset.join()
            if (mutable.value.actionFailure == null) send(text, emptyList())
        }
        return true
    }
    /** Regenerate (or retry after an error) by resending the user message that precedes [messageId]. */
    fun regenerate(messageId: String): Boolean {
        val messages = mutable.value.conversation?.messages ?: return false
        val index = messages.indexOfFirst { it.id == messageId && it.role == ChatRole.MODEL }
        if (index < 0) return false
        val user = messages.subList(0, index).lastOrNull { it.role == ChatRole.USER && !it.isQueued } ?: return false
        return resend(user.id)
    }
    fun switchVersion(messageId: String, versionIndex: Int) =
        changeConversation { it.withActiveVersion(messageId, versionIndex) }
    fun deleteMessageVersion(messageId: String) = changeConversation { it.withoutActiveVersion(messageId) }
    fun deleteAssistantBlock(messageId: String, blockNumber: Int) =
        changeConversation { it.withoutAssistantBlock(messageId, blockNumber, System.currentTimeMillis()) }
    fun setReasoningEffort(effort: String?) {
        val snapshot = mutable.value.snapshot ?: return
        change(snapshot.sessionId) { snap -> editRemoteReasoningEffort(snap.conversation, effort) }
    }
    private fun changeConversation(transform: (Conversation) -> Conversation) {
        val snapshot = mutable.value.snapshot ?: return
        change(snapshot.sessionId) { snap -> editRemoteConversation(snap.conversation, transform) }
    }
    fun deleteMessage(id: String) {
        val snapshot = mutable.value.snapshot ?: return
        if (mutable.value.running || mutable.value.busy) return
        change(snapshot.sessionId) { snap ->
            deleteRemoteMessage(snap.conversation, id)
        }
    }
    private fun expectedRevision(id: String): Long? = mutable.value.let { state ->
        if (state.snapshot?.sessionId == id) state.snapshot.revision else state.revisions[id]
    }
    private fun change(id: String, transform: (ServerSnapshot) -> JsonObject): Job? {
        val api = sessions ?: return null
        if (mutable.value.busy || mutable.value.running) return null
        val epoch = generation; val expected = expectedRevision(id) ?: return null
        val owner = activeCacheScope
        mutable.update { it.copy(busy = true, actionFailure = null, providerDiagnostic = null) }
        return launchConnected(api) {
            try {
                val snap = api.open(id, workspaceCache.cached(id, owner))
                if (snap.revision != expected) throw GenerativeServerRpcException(RpcError("revision_conflict", "Conversation changed on the server"))
                val edited = transform(snap)
                val previous = snap.conversation["updated_at"]?.jsonPrimitive?.long ?: 0
                val changed = JsonObject(edited + ("updated_at" to JsonPrimitive(maxOf(previous, System.currentTimeMillis()))))
                val updated = api.save(id, expected, UUID.randomUUID().toString(), changed)
                val list = api.list().filter { it.deletedAt == null }
                if (epoch == generation) {
                    mutable.update { state ->
                        val next = state.copy(items = list.map { it.ui() }, revisions = list.associate { it.id to it.revision }, busy = false)
                        if (state.snapshot?.sessionId == id) setSnapshot(next, updated) else next
                    }
                    workspaceCache.store(updated, owner); workspaceCache.storeList(list, owner)
                }
            } catch (e: CancellationException) { throw e }
            catch (failure: Exception) {
                // A CAS conflict is recoverable; never replay an ambiguous write.
                val refreshed = runCatching { api.get(id) }.getOrNull()
                if (epoch == generation) {
                    mutable.update { state ->
                        val next = state.copy(busy = false, actionFailure = if (failure is GenerativeServerRpcException && failure.rpcError.code == "revision_conflict")
                            RemoteActionFailure.REVISION_CONFLICT else RemoteActionFailure.OPERATION_FAILED)
                        if (refreshed != null && state.snapshot?.sessionId == id) setSnapshot(next, refreshed) else next
                    }
                    if (refreshed != null) workspaceCache.store(refreshed, owner)
                }
            }
        }
    }
    fun delete(id: String) {
        openCode?.let { return it.delete(id) }
        val api = sessions ?: return; val epoch = generation; val expected = expectedRevision(id) ?: return
        val owner = activeCacheScope
        launchConnected(api) {
            try {
                api.delete(id, expected, UUID.randomUUID().toString())
                val list = api.list().filter { it.deletedAt == null }
                if (epoch == generation) {
                    eventCursors.remove(id)
                    mutable.update { state ->
                        val updated = state.copy(
                            items = list.map { it.ui() },
                            revisions = list.associate { it.id to it.revision },
                        )
                        if (state.snapshot?.sessionId == id) updated.copy(snapshot = null, conversation = null) else updated
                    }
                    workspaceCache.remove(owner, id)
                    workspaceCache.storeList(list, owner)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (epoch == generation) mutable.update { it.copy(actionFailure = RemoteActionFailure.OPERATION_FAILED) }
            }
        }
    }
    private fun launchConnected(api: GenerativeServerSessions, block: suspend () -> Unit): Job =
        scope.launch { api.withConnection(block) }

    private class FinishedStream : Exception()
}
