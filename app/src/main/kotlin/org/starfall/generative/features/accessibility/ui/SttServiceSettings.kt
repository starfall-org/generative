package org.starfall.generative.features.accessibility.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.starfall.generative.R
import org.starfall.generative.shared.model.VoiceService
import org.starfall.generative.shared.model.VoiceSource
import org.starfall.generative.shared.model.provider.ModelProvider
import org.starfall.generative.shared.subfeatures.icons.ui.EntityIcon
import org.starfall.generative.shared.subfeatures.icons.ui.providerInitials
import org.starfall.generative.shared.ui.icons.FluentUi
import org.starfall.generative.shared.ui.sheets.ItemListSheet
import org.starfall.generative.shared.ui.sheets.selectionSheetItem

@Composable
internal fun SttServiceSettings(
    services: List<VoiceService>,
    providers: List<ModelProvider>,
    systemEngines: Map<String, String>,
    selectedServiceId: String?,
    onServiceChange: (String) -> Unit
) {
    val selectedService = services.firstOrNull { it.id == selectedServiceId }
    val selectedProvider = providers.firstOrNull { it.id == selectedService?.providerId }
    val title = stringResource(R.string.stt_service)
    val emptyMessage = stringResource(R.string.stt_service_empty)

    SpeechServiceSettings(
        title = title,
        description = stringResource(R.string.stt_service_description),
        selectionLabel = selectedService?.name ?: stringResource(R.string.stt_service_none),
        emptyMessage = emptyMessage.takeIf { services.isEmpty() },
        icon = FluentUi.Regular.PersonVoice,
        selectionIcon = {
            EntityIcon(
                image = selectedService?.icon ?: selectedProvider?.icon,
                modifier = Modifier.size(48.dp),
                text = providerInitials(selectedService?.name.orEmpty()),
                fallback = FluentUi.Regular.PersonVoice
            )
        }
    ) { dismiss ->
        ItemListSheet(
            title = title,
            onDismissRequest = dismiss,
            items = services.map { service ->
                val provider = providers.firstOrNull { it.id == service.providerId }
                val sourceLabel = when (service.source) {
                    VoiceSource.SYSTEM -> systemEngines[service.systemComponent] ?: stringResource(R.string.voice_system)
                    VoiceSource.PROVIDER -> provider?.name ?: stringResource(R.string.model_providers)
                }
                selectionSheetItem(
                    key = service.id,
                    value = service,
                    title = service.name,
                    subtitle = sourceLabel,
                    detail = service.modelId,
                    selected = service.id == selectedServiceId,
                    icon = {
                        EntityIcon(
                            image = service.icon ?: provider?.icon,
                            modifier = Modifier.size(42.dp),
                            text = providerInitials(service.name),
                            fallback = FluentUi.Regular.PersonVoice
                        )
                    },
                    onClick = {
                        onServiceChange(service.id)
                        dismiss()
                    },
                    modifier = Modifier.testTag("stt-service-option-${service.id}")
                )
            },
            emptyMessage = emptyMessage
        )
    }
}
