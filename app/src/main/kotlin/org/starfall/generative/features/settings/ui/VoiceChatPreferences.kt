package org.starfall.generative.features.settings.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import org.starfall.generative.R
import org.starfall.generative.shared.model.preferences.AppPreferences
import org.starfall.generative.shared.model.preferences.MAX_VOICE_AUTO_SEND_DELAY_SECONDS
import org.starfall.generative.shared.model.preferences.MIN_VOICE_AUTO_SEND_DELAY_SECONDS
import org.starfall.generative.shared.ui.inputs.ControlledSlider
import java.text.NumberFormat

@Composable
internal fun VoiceChatPreferences(
    prefs: AppPreferences,
    onEnabled: (Boolean) -> Unit,
    onDelay: (Float) -> Unit
) {
    SettingsSection(stringResource(R.string.voice_chat)) {
        PreferenceToggle(stringResource(R.string.voice_enable), null, prefs.voiceModeEnabled, onEnabled)
        if (prefs.voiceModeEnabled) {
            var draft by remember(prefs.voiceAutoSendDelaySeconds) { mutableFloatStateOf(prefs.voiceAutoSendDelaySeconds) }
            val number = NumberFormat.getNumberInstance(LocalResources.current.configuration.locales[0]).format(draft.toDouble())
            Text(stringResource(R.string.voice_auto_send_delay, number))
            ControlledSlider(
                value = draft,
                onValueChange = { draft = it },
                valueRange = MIN_VOICE_AUTO_SEND_DELAY_SECONDS..MAX_VOICE_AUTO_SEND_DELAY_SECONDS,
                steps = 18,
                onValueChangeFinished = { onDelay(draft) },
                modifier = Modifier.testTag("voice-auto-send-delay")
            )
        }
    }
}
