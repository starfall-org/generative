package org.starfall.generative.features.accessibility.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.starfall.generative.R
import org.starfall.generative.shared.model.SpeechService
import org.starfall.generative.shared.model.VoiceService
import org.starfall.generative.shared.model.provider.ModelProvider
import org.starfall.generative.shared.ui.layout.scrollableScaffoldPadding
import org.starfall.generative.shared.ui.lists.FadingLazyColumn
import org.starfall.generative.shared.ui.screens.EditorScreenTemplate

/** Selects the default TTS speech service and STT recognition service. */
@Composable
fun AccessibilityConfigurationScreen(
    providers: List<ModelProvider>,
    speechServices: List<SpeechService>,
    selectedSpeechServiceId: String?,
    onSetTtsProvider: (String) -> Unit,
    availableVoiceServices: List<VoiceService>,
    systemVoiceEngines: Map<String, String>,
    selectedVoiceServiceId: String?,
    onSetSttService: (String) -> Unit,
    onBack: () -> Unit
) {
    EditorScreenTemplate(
        title = stringResource(R.string.accessibility_configuration),
        onBack = onBack
    ) { scaffoldPadding ->
        FadingLazyColumn(
            modifier = Modifier.fillMaxSize().testTag("accessibility-configuration-list"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = scrollableScaffoldPadding(scaffoldPadding, horizontal = 16.dp, top = 8.dp, bottom = 24.dp)
        ) {
            item {
                TtsProviderSettings(
                    speechServices = speechServices,
                    providers = providers,
                    selectedSpeechServiceId = selectedSpeechServiceId,
                    onProviderChange = onSetTtsProvider
                )
            }
            item {
                SttServiceSettings(
                    services = availableVoiceServices,
                    providers = providers,
                    systemEngines = systemVoiceEngines,
                    selectedServiceId = selectedVoiceServiceId,
                    onServiceChange = onSetSttService
                )
            }
        }
    }
}
