package org.starfall.generative.integrations.speech

import org.starfall.generative.shared.model.language.ModelType
import org.starfall.generative.shared.model.provider.ModelProvider

const val TRANSCRIPTION_ENDPOINT = "transcription"

fun supportsVoiceModel(provider: ModelProvider, modelId: String): Boolean =
    provider.type.isOpenAi && !provider.isHidden && modelId.isNotBlank() &&
        (provider.config.modelIds?.contains(modelId) != false) &&
        provider.config.modelConfigs[modelId]?.modelType == ModelType.SPEECH_TO_TEXT
