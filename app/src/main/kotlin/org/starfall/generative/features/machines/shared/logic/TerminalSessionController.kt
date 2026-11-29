package org.starfall.generative.features.machines.shared.logic

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.starfall.generative.features.machines.shared.model.TerminalSessionRow
import org.starfall.generative.shared.model.remote.RemoteSecretPrompt
import org.starfall.generative.shared.model.remote.RemoteSecretRequest
import org.starfall.generative.shared.model.remote.RemoteTerminalSession
import org.starfall.generative.shared.model.remote.RuntimeTerminalEntry
import org.starfall.generative.shared.model.remote.RuntimeTerminalOwner
import org.starfall.generative.shared.model.remote.RuntimeTerminalUnavailable
import org.starfall.generative.shared.model.remote.RuntimeTerminals
import org.starfall.generative.shared.subfeatures.terminal.PendingRemoteSecretRequest
import org.starfall.generative.shared.subfeatures.terminal.RemoteTerminalBridge
import org.starfall.generative.shared.subfeatures.terminal.RemoteTerminalSessions
import org.starfall.generative.shared.subfeatures.terminal.TerminalSessionsState

internal sealed interface TerminalConnection {
    class Machine(
        val open: suspend (RemoteSecretPrompt) -> RemoteTerminalSession,
        val disconnect: () -> Unit,
    ) : TerminalConnection

    class Runtime(
        val owner: RuntimeTerminalOwner,
        val load: suspend () -> RuntimeTerminals,
    ) : TerminalConnection
}

internal sealed interface TerminalFailure {
    data object ConnectionLost : TerminalFailure
    data object Unavailable : TerminalFailure
    data object RuntimeAction : TerminalFailure
    data class MachineConnection(val message: String?) : TerminalFailure
}

/** Coordinates the terminal screen's actions on Main. The viewer registry owns attached streams. */
internal class TerminalSessionController(
    parentScope: CoroutineScope,
    private val targetId: String,
    private val connection: () -> TerminalConnection,
    private val createBridge: suspend () -> RemoteTerminalBridge,
) {
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val registry = RemoteTerminalSessions
    private val runtime = connection() as? TerminalConnection.Runtime
    private val actions = MutableStateFlow(Actions())
    private var backend: RuntimeTerminals? = null
    private var actionJob: Job? = null
    private var retryAction: (suspend () -> Unit)? = null

    val canRefresh: Boolean get() = runtime != null
    val state = combine(registry.observe(targetId), actions, ::presentation)
        .stateIn(scope, SharingStarted.WhileSubscribed(), presentation(registry.current(targetId), actions.value))

    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            while (true) {
                registry.pruneDead(targetId)
                delay(3_000)
            }
        }
        runtime?.let { runtime ->
            scope.launch {
                registry.observeOwner(runtime.owner).collect { available ->
                    if (!available) {
                        cancelPending()
                        backend = null
                        actions.value = Actions(failure = TerminalFailure.Unavailable)
                    }
                }
            }
        }
        runAction(::initialize)
    }

    fun newSession() = runAction { open() }

    fun select(id: String) {
        if (registry.slotsFor(targetId).any { it.terminal.id == id }) registry.select(targetId, id)
        else runAction { open(id) }
    }

    fun closeSession(id: String) {
        if (runtime == null) {
            registry.close(targetId, id)
        } else {
            runAction {
                runtimeBackend().delete(id)
                registry.close(targetId, id)
                actions.update { state -> state.copy(entries = state.entries.filterNot { it.id == id }) }
            }
        }
    }

    fun refresh() = runAction { refreshCatalog() }

    fun retry() = runAction(retryAction ?: ::initialize)

    fun resume() = registry.pruneDead(targetId)

    fun disconnect() {
        cancelPending()
        registry.closeAll(targetId)
        (connection() as? TerminalConnection.Machine)?.disconnect?.invoke()
    }

    fun cancelPending() {
        actionJob?.cancel()
        actions.value.secretRequest?.answer?.complete(null)
    }

    fun dispose() = scope.cancel()

    private suspend fun initialize() {
        if (runtime == null) {
            if (registry.slotsFor(targetId).isEmpty()) open()
            return
        }
        val entries = refreshCatalog()
        if (registry.slotsFor(targetId).isNotEmpty()) return
        val exited = registry.current(targetId).exitedIds
        val running = entries.firstOrNull { it.running && it.id !in exited }
        if (running != null) attach(runtimeBackend().open(running.id))
        else if (entries.isEmpty()) open()
    }

    private suspend fun open(id: String? = null) {
        when (val target = connection()) {
            is TerminalConnection.Machine -> attach(target.open(::askSecret))
            is TerminalConnection.Runtime -> {
                attach(runtimeBackend().open(id))
                // If the viewer opened successfully, a catalog failure only needs another list.
                retryAction = { refreshCatalog() }
                refreshCatalog()
            }
        }
    }

    private suspend fun attach(session: RemoteTerminalSession) {
        var bridge: RemoteTerminalBridge? = null
        var registered = false
        try {
            val created = createBridge()
            bridge = created
            currentCoroutineContext().ensureActive()
            created.attachRemote(session)
            registered = registry.register(targetId, session, created, runtime?.owner)
            if (!registered) throw RuntimeTerminalUnavailable()
        } finally {
            if (!registered) {
                bridge?.close()
                session.close()
            }
        }
    }

    private suspend fun runtimeBackend(): RuntimeTerminals {
        val target = checkNotNull(runtime)
        if (!registry.isAvailable(target.owner)) throw RuntimeTerminalUnavailable()
        return backend ?: target.load().also { backend = it }
    }

    private suspend fun refreshCatalog(): List<RuntimeTerminalEntry> {
        val entries = runtimeBackend().list()
        currentCoroutineContext().ensureActive()
        registry.keepExitedIds(targetId, entries.mapTo(mutableSetOf()) { it.id })
        actions.update { it.copy(entries = entries) }
        return entries
    }

    private suspend fun askSecret(request: RemoteSecretRequest): String? {
        val pending = PendingRemoteSecretRequest(request, CompletableDeferred())
        return try {
            withContext(Dispatchers.Main.immediate) { actions.update { it.copy(secretRequest = pending) } }
            pending.answer.await()
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                actions.update { if (it.secretRequest === pending) it.copy(secretRequest = null) else it }
            }
        }
    }

    private fun runAction(action: suspend () -> Unit) {
        if (actionJob?.isActive == true) return
        registry.clearConnectionLost(targetId)
        actions.update { it.copy(connecting = true, failure = null) }
        retryAction = action
        actionJob = scope.launch {
            try {
                action()
                retryAction = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeTerminalUnavailable) {
                actions.update { it.copy(failure = TerminalFailure.Unavailable) }
            } catch (failure: Exception) {
                actions.update { state ->
                    val error = if (runtime != null) TerminalFailure.RuntimeAction
                        else TerminalFailure.MachineConnection(failure.message?.takeIf(String::isNotBlank))
                    state.copy(failure = error)
                }
            } finally {
                actions.update { it.copy(connecting = false) }
            }
        }
    }

    private fun presentation(sessions: TerminalSessionsState, actions: Actions): TerminalPresentation {
        val attachedIds = sessions.slots.mapTo(mutableSetOf()) { it.terminal.id }
        val knownIds = actions.entries.mapTo(mutableSetOf()) { it.id }
        val rows = actions.entries.map { entry ->
            val attached = entry.id in attachedIds
            TerminalSessionRow(entry.id, entry.title, entry.directory, attached,
                attached || (entry.running && entry.id !in sessions.exitedIds))
        } + sessions.slots.filterNot { it.terminal.id in knownIds }.map { slot ->
            TerminalSessionRow(slot.terminal.id, null, null, attached = true, running = true)
        }
        return TerminalPresentation(
            sessions, rows, actions.connecting, actions.secretRequest,
            actions.failure ?: TerminalFailure.ConnectionLost.takeIf { sessions.connectionLost },
        )
    }

    private data class Actions(
        val entries: List<RuntimeTerminalEntry> = emptyList(),
        val connecting: Boolean = false,
        val secretRequest: PendingRemoteSecretRequest? = null,
        val failure: TerminalFailure? = null,
    )
}

internal data class TerminalPresentation(
    val sessions: TerminalSessionsState,
    val rows: List<TerminalSessionRow>,
    val connecting: Boolean,
    val secretRequest: PendingRemoteSecretRequest?,
    val failure: TerminalFailure?,
)
