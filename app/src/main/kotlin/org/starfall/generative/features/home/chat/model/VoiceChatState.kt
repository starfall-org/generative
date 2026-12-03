package org.starfall.generative.features.home.chat.model

import org.starfall.generative.shared.model.VoiceRecognitionFailure

internal enum class VoiceChatPhase { LISTENING, SILENCE, TRANSCRIBING, SENDING, REPLY, PLAYING, ERROR }
internal enum class VoiceChatProblem { SEND, REPLY, PLAYBACK }

internal data class VoiceChatState(
    val phase: VoiceChatPhase,
    val transcript: String = "",
    val failure: VoiceRecognitionFailure? = null,
    val problem: VoiceChatProblem? = null,
)

internal data class VoiceChatReply(val id: String, val text: String)

internal data class VoiceChatRuntime(
    val identity: Any,
    val conversationId: String?,
    val ready: Boolean,
    val busy: Boolean,
    val failed: Boolean = false,
    val reply: VoiceChatReply? = null,
    val speaking: Boolean = false,
    val selectionRevision: Any = 0L,
)
