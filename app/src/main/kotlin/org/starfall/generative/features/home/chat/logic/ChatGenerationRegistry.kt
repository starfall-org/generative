package org.starfall.generative.features.home.chat.logic

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Owns the generation instances and observers keyed by conversation, not by the mounted UI. */
internal class ChatGenerationRegistry(
    private val scope: CoroutineScope,
    private val createGeneration: () -> ChatGeneration,
    private val onGenerationIdle: () -> Unit,
    private val onGenerationRemoved: (String) -> Unit
) {
    internal data class GenerationUiState(
        val busy: Boolean = false,
        val error: String? = null,
        val waitingForTool: Boolean = false
    )

    /** Each conversation owns its stream so changing chats never changes another chat's controls. */
    private val generations = mutableMapOf<String, ChatGeneration>()
    private val generationObservers = mutableMapOf<String, Job>()
    private val generationLock = Any()
    private val _generationStates = MutableStateFlow<Map<String, GenerationUiState>>(emptyMap())
    val states = _generationStates.asStateFlow()

    fun generationFor(conversationId: String): ChatGeneration = synchronized(generationLock) {
        generations.getOrPut(conversationId) {
            createGeneration().also { generation ->
                generationObservers[conversationId] = scope.launch {
                    combine(generation.busy, generation.error, generation.waitingForTool) { busy, error, waitingForTool ->
                        GenerationUiState(busy, error, waitingForTool)
                    }.collect { state ->
                        _generationStates.update { it + (conversationId to state) }
                        if (!state.busy) {
                            onGenerationIdle()
                        }
                    }
                }
            }
        }
    }

    fun releaseTemporaryGeneration(conversationId: String) {
        synchronized(generationLock) {
            generationObservers.remove(conversationId)?.cancel()
            generations.remove(conversationId)
        }
        _generationStates.update { it - conversationId }
        onGenerationRemoved(conversationId)
    }

    fun existingGeneration(conversationId: String): ChatGeneration? =
        synchronized(generationLock) { generations[conversationId] }

    fun generationsFor(ids: Set<String>): List<ChatGeneration> = synchronized(generationLock) {
        generations.filterKeys { it in ids }.values.toList()
    }

    fun allGenerations(): List<ChatGeneration> = synchronized(generationLock) {
        generations.values.toList()
    }

    fun clear() {
        synchronized(generationLock) {
            generationObservers.values.forEach { it.cancel() }
            generationObservers.clear()
            generations.clear()
        }
        _generationStates.value = emptyMap()
    }
}
