package org.starfall.generative.shared.model

import kotlinx.serialization.Serializable

@Serializable
enum class VoiceSource { SYSTEM, PROVIDER }

@Serializable
data class VoiceService(
    val id: String,
    val name: String,
    val icon: String? = null,
    val source: VoiceSource = VoiceSource.SYSTEM,
    val providerId: String? = null,
    val modelId: String? = null,
    val systemComponent: String? = null,
    val language: String = "",
    val sortOrder: Int = 0
)

enum class VoiceRecognitionFailure { PERMISSION, MICROPHONE, ENGINE_UNAVAILABLE, CONNECTION, EMPTY, TOO_LONG, LANGUAGE }
