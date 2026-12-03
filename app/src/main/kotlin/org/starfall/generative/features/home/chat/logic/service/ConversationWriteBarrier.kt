package org.starfall.generative.features.home.chat.logic.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.starfall.generative.shared.state.LocalWriteErrors

/** Serializes writes and prevents new operations during a full restore. */
internal class ConversationWriteBarrier(
    private val scope: CoroutineScope,
    private val onWritesDrained: () -> Unit
) {
    @Volatile private var pendingWrites = 0
    @Volatile private var activeAdmissions = 0
    @Volatile private var restoreInProgress = false
    private val writeStateLock = Any()
    private val activeOperationsFlow = MutableStateFlow(0)
    private val serializedWrites = Mutex()

    val pendingConversationWrites: Int get() = pendingWrites
    val isRestoreInProgress: Boolean get() = restoreInProgress

    /**
     * Atomically rejects synchronous chat mutations and generation starts once [beginRestore] has
     * begun, and keeps [beginRestore] waiting until an admitted start registers its background work.
     */
    inline fun <T> withRestoreGuard(onRejected: () -> T, block: () -> T): T {
        if (!tryAcquireAdmission()) return onRejected()
        return try {
            block()
        } finally {
            releaseAdmission()
        }
    }

    @PublishedApi
    internal fun tryAcquireAdmission(): Boolean = synchronized(writeStateLock) {
        if (restoreInProgress) {
            false
        } else {
            activeAdmissions++
            activeOperationsFlow.value = pendingWrites + activeAdmissions
            true
        }
    }

    @PublishedApi
    internal fun releaseAdmission() {
        synchronized(writeStateLock) {
            activeAdmissions--
            activeOperationsFlow.value = pendingWrites + activeAdmissions
        }
    }

    fun writeConversation(
        serialize: Boolean = false,
        beforeLaunch: () -> Unit = {},
        block: suspend () -> Unit
    ): Boolean {
        val accepted = synchronized(writeStateLock) {
            if (restoreInProgress || !scope.isActive) {
                false
            } else {
                pendingWrites++
                activeOperationsFlow.value = pendingWrites + activeAdmissions
                true
            }
        }
        if (!accepted) return false

        try {
            beforeLaunch()
        } catch (error: Throwable) {
            completeWrite()
            throw error
        }

        scope.launch(LocalWriteErrors.handler) {
            if (serialize) serializedWrites.withLock { block() } else block()
        }.invokeOnCompletion {
            completeWrite()
            if (scope.isActive) onWritesDrained()
        }
        return true
    }

    private fun completeWrite() {
        synchronized(writeStateLock) {
            pendingWrites--
            activeOperationsFlow.value = pendingWrites + activeAdmissions
        }
    }

    /** Blocks new conversation actions/writes and waits for all admitted work to stop and drain. */
    suspend fun beginRestore(stopAdmittedWork: suspend () -> Unit) {
        synchronized(writeStateLock) {
            check(!restoreInProgress) { "A full restore is already in progress." }
            restoreInProgress = true
        }
        try {
            activeOperationsFlow.first { it == 0 }
            serializedWrites.withLock {
                stopAdmittedWork()
            }
            activeOperationsFlow.first { it == 0 }
        } catch (error: Throwable) {
            endRestore()
            throw error
        }
    }

    /** Re-enables conversation writes after a restore has either committed or rolled back. */
    fun endRestore() {
        synchronized(writeStateLock) { restoreInProgress = false }
        onWritesDrained()
    }

    suspend fun withSerializedWrites(block: suspend () -> Unit) {
        serializedWrites.withLock { block() }
    }
}
