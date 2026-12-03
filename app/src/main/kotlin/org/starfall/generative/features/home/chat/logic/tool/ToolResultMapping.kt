package org.starfall.generative.features.home.chat.logic.tool

import org.starfall.generative.shared.model.resolveMediaProfile
import org.starfall.generative.shared.model.media.MediaGenerationMode
import org.starfall.generative.shared.model.media.modelIndependent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import org.starfall.generative.shared.subfeatures.media.logic.configuredMediaOptions
import org.starfall.generative.shared.subfeatures.media.logic.effectiveMediaDisabledParams
import org.starfall.generative.shared.helpers.media.imagePreviewAspectRatio
import org.starfall.generative.shared.model.ToolSettings
import org.starfall.generative.shared.model.provider.ModelProvider
import org.starfall.generative.shared.helpers.networking.obj
import org.starfall.generative.shared.helpers.networking.text

internal fun sentFileNames(result: JsonObject): List<String> {
    val listed = (result["files"] as? JsonArray).orEmpty().mapNotNull { value ->
        when (value) {
            is JsonObject -> value.text("uri")
            is JsonPrimitive -> value.content
            else -> null
        }.orEmpty().removePrefix("tool-file:").takeIf { it.isNotBlank() }
    }
    val legacy = result.text("uri").removePrefix("tool-file:").takeIf { it.isNotBlank() }
    return (listed + legacy.orEmpty()).distinct()
}

/** Resolve the preview shape from the same saved defaults and per-call overrides as the request.
 * Store it on the running activity so a subsequent settings change cannot resize the tile. */
internal fun imageToolPreviewRatio(
    rawArguments: String,
    toolSettings: ToolSettings,
    providers: List<ModelProvider>
): Float? {
    val args = runCatching { Json.parseToJsonElement(rawArguments) as? JsonObject }.getOrNull() ?: obj()
    val config = toolSettings.system["generate_image"] ?: return imagePreviewAspectRatio(args)
    val provider = providers.firstOrNull { it.id == config.providerId }
    val profile = toolSettings.resolveMediaProfile(false, provider?.config?.modelConfigs?.get(config.modelId))
    if (provider == null && !profile.modelIndependent) return imagePreviewAspectRatio(args)
    val defaults = if (profile.id == org.starfall.generative.shared.model.media.DEFAULT_IMAGE_GEN_PROFILE_ID &&
        profile.options.isEmpty()) config.imageOptions else profile.options
    val effective = if (profile.mode == MediaGenerationMode.DEFAULT) {
        configuredMediaOptions("generate_image", requireNotNull(provider), config.modelId, defaults, args,
            effectiveMediaDisabledParams(profile, "generate_image", config.disabledParams))
    } else defaults
    return imagePreviewAspectRatio(effective) ?: if (profile.mode == MediaGenerationMode.CUSTOM) {
        profile.chain.steps.firstNotNullOfOrNull { step ->
            runCatching { Json.parseToJsonElement(step.body) as? JsonObject }.getOrNull()
                ?.let(::imagePreviewAspectRatio)
        }
    } else null
}
