package org.starfall.generative.shared.subfeatures.terminal

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.starfall.generative.shared.model.remote.RemoteTerminalSession
import org.starfall.generative.shared.model.remote.RuntimeTerminalOwner

internal class TerminalSlot(val terminal: RemoteTerminalSession, val bridge: RemoteTerminalBridge) {
    var readerJob: Job? = null
}

internal data class TerminalSessionsState(
    val slots: List<TerminalSlot> = emptyList(),
    val activeId: String? = null,
    val connectionLost: Boolean = false,
    val exitedIds: Set<String> = emptySet(),
)

/** Process-wide viewer registry. Mutations run on Main and viewers survive leaving the terminal screen. */
internal object RemoteTerminalSessions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val targets = MutableStateFlow<Map<String, TerminalSessionsState>>(emptyMap())
    private val runtimeTargets = mutableMapOf<String, RuntimeTerminalOwner>()
    private val runtimeOwners = MutableStateFlow<Set<RuntimeTerminalOwner>?>(null)

    fun current(targetId: String): TerminalSessionsState = targets.value[targetId] ?: TerminalSessionsState()

    fun observe(targetId: String): Flow<TerminalSessionsState> =
        targets.map { it[targetId] ?: TerminalSessionsState() }.distinctUntilChanged()

    fun slotsFor(targetId: String): List<TerminalSlot> = current(targetId).slots

    fun isAvailable(owner: RuntimeTerminalOwner): Boolean = runtimeOwners.value?.contains(owner) != false

    fun observeOwner(owner: RuntimeTerminalOwner): Flow<Boolean> =
        runtimeOwners.map { it?.contains(owner) != false }.distinctUntilChanged()

    fun syncRuntimeOwners(owners: Set<RuntimeTerminalOwner>) {
        runtimeOwners.value = owners
        runtimeTargets.filterValues { it !in owners }.keys.forEach(::closeAll)
    }

    fun select(targetId: String, terminalId: String) {
        val state = current(targetId)
        if (state.slots.any { it.terminal.id == terminalId }) publish(targetId, state.copy(activeId = terminalId))
    }

    fun clearConnectionLost(targetId: String) = publish(targetId, current(targetId).copy(connectionLost = false))

    fun keepExitedIds(targetId: String, ids: Set<String>) {
        val state = current(targetId)
        publish(targetId, state.copy(exitedIds = state.exitedIds intersect ids))
    }

    /** Returns false when credentials changed while the viewer was opening. The caller releases it. */
    fun register(targetId: String, terminal: RemoteTerminalSession, bridge: RemoteTerminalBridge,
        owner: RuntimeTerminalOwner? = null): Boolean {
        if (owner != null) {
            if (!isAvailable(owner)) return false
            runtimeTargets[targetId] = owner
        }
        val slot = TerminalSlot(terminal, bridge)
        val state = current(targetId)
        publish(targetId, state.copy(slots = state.slots + slot, activeId = terminal.id,
            connectionLost = false, exitedIds = state.exitedIds - terminal.id))

        bridge.onRemoteLost = { end(targetId, slot) }
        slot.readerJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(4096)
            try {
                while (true) {
                    val count = terminal.input.read(buffer)
                    if (count < 0) break
                    val chunk = buffer.copyOf(count)
                    // Keep draining the stream if an individual chunk cannot be rendered.
                    withContext(Dispatchers.Main) { runCatching { bridge.append(chunk) } }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: java.io.IOException) {
                // Handle a closed stream like EOF.
            } catch (_: RuntimeException) {
                // JSch can throw unchecked errors from a half-closed channel.
            }
            if (isActive) withContext(Dispatchers.Main) { end(targetId, slot) }
        }
        return true
    }

    fun pruneDead(targetId: String) {
        slotsFor(targetId).filterNot { it.terminal.isOpen }.forEach { end(targetId, it) }
    }

    private fun end(targetId: String, slot: TerminalSlot) {
        val exited = slot.terminal.exitStatus >= 0
        remove(targetId, slot, connectionLost = !exited, exited = exited)
    }

    fun close(targetId: String, terminalId: String) {
        slotsFor(targetId).firstOrNull { it.terminal.id == terminalId }?.let { remove(targetId, it) }
        val state = current(targetId)
        publish(targetId, state.copy(exitedIds = state.exitedIds - terminalId))
    }

    fun closeAll(targetId: String) {
        val slots = slotsFor(targetId)
        publish(targetId, TerminalSessionsState())
        slots.forEach(::release)
    }

    private fun remove(targetId: String, slot: TerminalSlot, connectionLost: Boolean = false, exited: Boolean = false) {
        val state = current(targetId)
        val index = state.slots.indexOf(slot)
        if (index == -1) return
        val remaining = state.slots - slot
        val active = if (state.activeId != slot.terminal.id) state.activeId
            else remaining.getOrNull(index.coerceAtMost(remaining.lastIndex))?.terminal?.id
        val exitedIds = if (exited && targetId in runtimeTargets) state.exitedIds + slot.terminal.id else state.exitedIds
        publish(targetId, TerminalSessionsState(remaining, active,
            state.connectionLost || (connectionLost && remaining.isEmpty()), exitedIds))
        release(slot)
    }

    private fun publish(targetId: String, state: TerminalSessionsState) {
        if (state == TerminalSessionsState()) {
            runtimeTargets.remove(targetId)
            targets.value = targets.value - targetId
        } else {
            targets.value = targets.value + (targetId to state)
        }
    }

    private fun release(slot: TerminalSlot) {
        slot.readerJob?.cancel()
        runCatching { slot.bridge.close() }
        runCatching { slot.terminal.close() }
    }
}
