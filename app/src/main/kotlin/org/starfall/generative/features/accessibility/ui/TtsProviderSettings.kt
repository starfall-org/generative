package org.starfall.generative.features.accessibility.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.starfall.generative.R
import org.starfall.generative.shared.model.SpeechEngine
import org.starfall.generative.shared.model.iconMatchName
import org.starfall.generative.shared.model.SpeechService
import org.starfall.generative.shared.model.effectiveTtsProviderId
import org.starfall.generative.shared.model.provider.ModelProvider
import org.starfall.generative.shared.subfeatures.icons.ui.EntityIcon
import org.starfall.generative.shared.subfeatures.icons.ui.providerInitials
import org.starfall.generative.shared.ui.icons.FluentUi
import org.starfall.generative.shared.ui.sheets.ItemListSheet
import org.starfall.generative.shared.ui.sheets.selectionSheetItem

/** Selects the saved speech service used when reading messages aloud. */
@Composable
internal fun TtsProviderSettings(
    speechServices: List<SpeechService>,
    providers: List<ModelProvider>,
    selectedSpeechServiceId: String?,
    onProviderChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedId = speechServices.effectiveTtsProviderId(selectedSpeechServiceId)
    val selectedService = speechServices.firstOrNull { it.id == selectedId }
    val title = stringResource(R.string.tts_service)
    val emptyMessage = stringResource(R.string.tts_service_empty)

    SpeechServiceSettings(
        title = title,
        description = stringResource(R.string.tts_service_description),
        selectionLabel = selectedService?.name ?: stringResource(R.string.tts_service_none),
        emptyMessage = emptyMessage.takeIf { speechServices.isEmpty() },
        icon = FluentUi.Regular.Speaker2,
        selectionIcon = {
            EntityIcon(
                image = selectedService?.icon,
                modifier = Modifier.size(48.dp),
                text = providerInitials(selectedService?.name.orEmpty()),
                fallback = FluentUi.Regular.Speaker2,
                matchName = selectedService?.engine?.iconMatchName ?: selectedService?.name
            )
        },
        modifier = modifier
    ) { dismiss ->
        ItemListSheet(
            title = title,
            onDismissRequest = dismiss,
            items = speechServices.map { service ->
                val provider = providers.firstOrNull { it.id == service.provider }
                val providerName = when (service.engine) {
                    SpeechEngine.SYSTEM -> stringResource(R.string.speech_android_system_tts)
                    SpeechEngine.PROVIDER -> provider?.name ?: service.provider
                    SpeechEngine.ELEVENLABS -> "ElevenLabs"
                    SpeechEngine.FISH_AUDIO -> "Fish Audio"
                    SpeechEngine.CARTESIA -> "Cartesia"
                    SpeechEngine.SPEECHIFY -> "Speechify"
                }
                val voice = service.voiceName.ifBlank { service.voice }
                val detail = service.modelId?.let {
                    stringResource(R.string.speech_card_model_voice_line, it, voice)
                } ?: stringResource(R.string.speech_card_voice_line, voice)
                selectionSheetItem(
                    key = service.id,
                    value = service,
                    title = service.name,
                    subtitle = providerName,
                    detail = detail,
                    selected = service.id == selectedId,
                    icon = {
                        EntityIcon(
                            image = service.icon ?: provider?.icon?.takeUnless { service.engine.standalone },
                            modifier = Modifier.size(42.dp),
                            text = providerInitials(provider?.name ?: service.name),
                            fallback = FluentUi.Regular.Speaker2,
                            matchName = service.engine.iconMatchName ?: provider?.name ?: service.name
                        )
                    },
                    onClick = {
                        onProviderChange(service.id)
                        dismiss()
                    },
                    modifier = Modifier.testTag("tts-service-option-${service.id}")
                )
            },
            emptyMessage = emptyMessage
        )
    }
}
