package org.starfall.generative.navigation

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import org.starfall.generative.R
import org.starfall.generative.database.preferences.AppPreferencesRepository
import org.starfall.generative.database.repositories.VoiceRepository
import org.starfall.generative.features.home.chat.logic.ChatViewModel
import org.starfall.generative.features.home.chat.logic.VoiceChatCoordinator
import org.starfall.generative.features.home.chat.model.VoiceChatRuntime
import org.starfall.generative.features.home.chat.ui.input.ChatVoiceControls
import org.starfall.generative.integrations.speech.VoiceRecognition
import org.starfall.generative.integrations.speech.VoiceRecognitionTarget
import org.starfall.generative.shared.model.preferences.normalizeVoiceDelay
import org.starfall.generative.shared.ui.dialogs.Dialog
import org.starfall.generative.shared.ui.speech.rememberVoiceCaptureAccess

private data class VoiceEntry(
    val runtime: VoiceChatRuntime,
    val target: VoiceRecognitionTarget,
    val composerReady: () -> Boolean,
)

private class VoiceSubmitter {
    var conversationId: String? = null
    var submit: (suspend (String) -> Boolean)? = null
}

private fun VoiceChatRuntime?.startNotice(): Int? = when {
    this?.busy == true -> R.string.voice_chat_busy
    this?.ready != true -> R.string.voice_chat_unavailable
    else -> null
}

@Composable
internal fun rememberVoiceChatControls(
    coordinator: VoiceChatCoordinator,
    enabled: Boolean,
    foreground: Boolean,
    repository: VoiceRepository,
    preferences: AppPreferencesRepository,
    recognition: VoiceRecognition,
    viewModel: ChatViewModel,
    runtime: () -> VoiceChatRuntime?,
    openServices: () -> Unit,
): ChatVoiceControls {
    val currentRuntime by rememberUpdatedState(runtime)
    val currentActive by rememberUpdatedState(foreground && enabled)
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val submitter = remember { VoiceSubmitter() }
    var entry by remember { mutableStateOf<VoiceEntry?>(null) }
    var notice by remember { mutableStateOf<Int?>(null) }

    fun currentService() = preferences.currentPreferences?.selectedVoiceServiceId?.let { id ->
        repository.currentServices?.firstOrNull { it.id == id }
    }

    fun currentTarget() = recognition.target(currentService(), viewModel.providers.value)

    val request = rememberVoiceCaptureAccess(
        active = foreground && enabled,
        onStop = {
            coordinator.exit()
            if (!currentActive) {
                notice = null
                entry = null
            }
        },
        onGranted = onGranted@{
            val pending = entry
            entry = null
            val now = currentRuntime()
            val prefs = preferences.currentPreferences
            if (pending != null && now != null &&
                pending.runtime.identity == now.identity && pending.runtime.conversationId == now.conversationId &&
                pending.runtime.selectionRevision == now.selectionRevision &&
                prefs?.voiceModeEnabled == true
            ) {
                val target = currentTarget()
                val blocked = if (target == null) R.string.voice_choose_service else now.startNotice()
                if (blocked != null) {
                    notice = blocked
                    return@onGranted
                }
                if (target != pending.target || !pending.composerReady()) return@onGranted
                focus.clearFocus(force = true)
                keyboard?.hide()
                val silenceMillis = (normalizeVoiceDelay(prefs.voiceAutoSendDelaySeconds) * 1000).toLong()
                coordinator.start(
                    system = pending.target.system,
                    silenceMillis = silenceMillis,
                    recognize = { finish, emit -> recognition.recognize(pending.target, finish, silenceMillis, emit) },
                    runtime = {
                        val currentPrefs = preferences.currentPreferences
                        val unchangedProvider = pending.target.provider?.let { provider ->
                            viewModel.providers.value.any { it == provider }
                        } ?: true
                        if (currentPrefs?.voiceModeEnabled == true && recognition.hasPermission() &&
                            currentService() == pending.target.service && unchangedProvider && currentActive
                        ) currentRuntime() else null
                    },
                    submit = { text ->
                        val activeChat = currentRuntime()
                        if (activeChat == null || submitter.conversationId != activeChat.conversationId) false
                        else submitter.submit?.invoke(text) == true
                    },
                    playReply = viewModel::speakVoiceReply,
                )
            }
        },
        onDenied = {
            entry = null
            notice = R.string.voice_error_permission
        }
    )

    if (foreground) notice?.let { message ->
        Dialog(onDismissRequest = { notice = null },
            title = { Text(stringResource(R.string.voice_chat)) },
            content = { Text(stringResource(message)) },
            buttons = {
                TextButton(onClick = { notice = null }) { Text(stringResource(R.string.common_close)) }
                if (message == R.string.voice_choose_service) TextButton(onClick = {
                    notice = null
                    openServices()
                }) { Text(stringResource(R.string.voice_configure)) }
            })
    }

    return ChatVoiceControls(
        coordinator = coordinator,
        enabled = enabled,
        enter = { composerReady ->
            request {
                if (coordinator.state.value != null || !composerReady()) return@request false
                val now = currentRuntime()
                val target = currentTarget()
                val blocked = if (target == null) R.string.voice_choose_service else now.startNotice()
                if (blocked != null) {
                    notice = blocked
                    return@request false
                }
                if (now == null || target == null) return@request false
                entry = VoiceEntry(now, target, composerReady)
                true
            }
        },
        registerSubmit = { conversationId, submit ->
            submitter.conversationId = conversationId
            submitter.submit = submit
        }
    )
}
