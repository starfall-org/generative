package org.starfall.generative.features.menu.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.starfall.generative.R
import org.starfall.generative.shared.ui.icons.FluentUi
import org.starfall.generative.shared.ui.layout.componentGroupItemShape
import org.starfall.generative.shared.ui.screens.PreviewScreenTemplate

/** Accessibility submenu opened from the App Menu; lists speech synthesis, speech recognition and their configuration as standalone buttons. */
@Composable
fun AccessibilityMenuScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onNavigateToSpeech: () -> Unit = {},
    onNavigateToVoice: () -> Unit = {},
    onNavigateToConfiguration: () -> Unit = {}
) {
    PreviewScreenTemplate(
        title = stringResource(R.string.app_menu_accessibility),
        onBack = onBack,
        modifier = modifier.testTag("accessibility-menu-root")
    ) {
        val single = componentGroupItemShape(0, 1)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FeatureButton(stringResource(R.string.speech_synthesis_services), FluentUi.Regular.Speaker2,
                onNavigateToSpeech, Modifier.fillMaxWidth(), single, "speech")
            FeatureButton(stringResource(R.string.voice_services), FluentUi.Regular.PersonVoice,
                onNavigateToVoice, Modifier.fillMaxWidth(), single, "voice")
            FeatureButton(stringResource(R.string.accessibility_configuration), FluentUi.Regular.Settings,
                onNavigateToConfiguration, Modifier.fillMaxWidth(), single, "accessibility-configuration")
        }
    }
}
