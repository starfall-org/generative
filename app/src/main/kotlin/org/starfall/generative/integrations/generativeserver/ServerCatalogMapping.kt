package org.starfall.generative.integrations.generativeserver

import kotlinx.serialization.json.JsonObject
import org.starfall.generative.shared.model.McpInfo
import org.starfall.generative.shared.model.language.ModelConfiguration
import org.starfall.generative.shared.model.provider.ProviderConfiguration

/**
 * What the server reports for a provider: its text models and their context limits. The catalog never
 * exposes credentials or endpoints, so capabilities the server does not state are not claimed.
 */
internal fun ServerProvider.catalogConfiguration(): ProviderConfiguration {
    val text = models.filter { it.textGeneration }
    val defaults = ModelConfiguration()
    return ProviderConfiguration(
        modelIds = text.map { it.id },
        modelConfigs = text.associate { model ->
            model.id to defaults.copy(
                displayName = model.name,
                contextWindowTokens = model.contextLimit?.takeIf { it > 0 } ?: defaults.contextWindowTokens,
                supportsVision = false, supportsThinking = false, supportsToolCalls = false,
            )
        },
    )
}

/** The server stores connectors in the app's own shape; fall back to the bare identity if it differs. */
internal fun JsonObject.catalogMcp(): McpInfo? = try {
    GenerativeServerCodec.json.decodeFromJsonElement(McpInfo.serializer(), this)
} catch (_: Exception) {
    null
}
