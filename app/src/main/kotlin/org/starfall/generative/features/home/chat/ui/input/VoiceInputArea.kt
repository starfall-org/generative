package org.starfall.generative.features.home.chat.ui.input

import org.starfall.generative.shared.ui.inputs.hapticClick
import androidx.compose.foundation.layout.*
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.starfall.generative.R
import org.starfall.generative.features.home.chat.logic.VoiceChatCoordinator
import org.starfall.generative.features.home.chat.model.VoiceChatPhase
import org.starfall.generative.features.home.chat.model.VoiceChatProblem
import org.starfall.generative.features.home.chat.model.VoiceChatState
import org.starfall.generative.shared.ui.icons.FluentUi
import org.starfall.generative.shared.ui.icons.Icons
import org.starfall.generative.shared.ui.icons.SharedIcon
import org.starfall.generative.shared.ui.speech.messageResource

internal class ChatVoiceControls(
    val coordinator: VoiceChatCoordinator,
    val enabled: Boolean,
    val enter: (canEnter: () -> Boolean) -> Unit,
    val registerSubmit: (String?, suspend (String) -> Boolean) -> Unit,
)

internal val LocalChatVoiceControls = staticCompositionLocalOf<ChatVoiceControls?> { null }

internal fun showVoiceAction(
    enabled: Boolean,
    sendSlotVisible: Boolean,
    editing: Boolean,
    usingMedia: Boolean,
    importing: Boolean,
    submitting: Boolean,
    generating: Boolean,
): Boolean = enabled && !sendSlotVisible && !editing && !usingMedia && !importing && !submitting && !generating

@Composable
internal fun VoiceInputArea(
    state: VoiceChatState,
    onExit: () -> Unit,
    onRetry: () -> Unit,
    onStopReply: () -> Unit,
    canStopReply: Boolean,
) {
    val status = when (state.phase) {
        VoiceChatPhase.LISTENING, VoiceChatPhase.SILENCE -> R.string.voice_listening
        VoiceChatPhase.TRANSCRIBING -> R.string.voice_transcribing
        VoiceChatPhase.SENDING -> R.string.voice_sending
        VoiceChatPhase.REPLY -> R.string.voice_waiting_reply
        VoiceChatPhase.PLAYING -> R.string.voice_playing_reply
        VoiceChatPhase.ERROR -> state.failure?.messageResource() ?: when (state.problem) {
            VoiceChatProblem.SEND -> R.string.voice_error_send
            VoiceChatProblem.PLAYBACK -> R.string.voice_error_playback
            VoiceChatProblem.REPLY, null -> R.string.voice_error_reply
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp).testTag("voice-input"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SharedIcon(FluentUi.Regular.PersonVoice, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(status),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (state.phase == VoiceChatPhase.ERROR) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface
            )
            if (state.transcript.isNotBlank()) Text(state.transcript, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (state.phase == VoiceChatPhase.ERROR) {
                TextButton(onClick = hapticClick(onRetry)) {
                    Text(stringResource(if (state.problem == VoiceChatProblem.SEND) R.string.voice_retry_send else R.string.voice_retry))
                }
            }
        }
        if (state.phase == VoiceChatPhase.REPLY && canStopReply) {
            IconButton(onClick = hapticClick(onStopReply)) {
                SharedIcon(Icons.Outlined.StopCircle, stringResource(R.string.voice_stop_reply))
            }
        }
        IconButton(onClick = hapticClick(onExit)) {
            SharedIcon(Icons.Default.Close, stringResource(R.string.voice_exit))
        }
    }
}
