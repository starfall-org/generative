package org.starfall.generative.features.voice.ui

import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.starfall.generative.R
import org.starfall.generative.features.voice.logic.testVoiceService
import org.starfall.generative.integrations.speech.VoiceRecognition
import org.starfall.generative.integrations.speech.VoiceRecognitionEvent
import org.starfall.generative.integrations.speech.VoiceRecognitionException
import org.starfall.generative.integrations.speech.VoiceRecognitionTarget
import org.starfall.generative.shared.model.VoiceRecognitionFailure
import org.starfall.generative.shared.ui.screens.LocalScreenTransitionActive
import org.starfall.generative.shared.ui.speech.messageResource
import org.starfall.generative.shared.ui.speech.rememberVoiceCaptureAccess

@Composable
internal fun VoiceServiceTest(target: VoiceRecognitionTarget?, recognition: VoiceRecognition) = key(target) {
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var finish by remember { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    var transcript by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf<VoiceRecognitionFailure?>(null) }
    var processing by remember { mutableStateOf(false) }
    val request = rememberVoiceCaptureAccess(
        active = target != null && LocalScreenTransitionActive.current,
        onStop = { job?.cancel(); job = null; finish = null; processing = false },
        onGranted = {
            if (target != null && job == null) {
                val signal = CompletableDeferred<Unit>()
                finish = signal
                transcript = ""
                failure = null
                job = scope.launch {
                    try {
                        transcript = testVoiceService(recognition, target, signal) {
                            when (it) {
                                is VoiceRecognitionEvent.Partial -> transcript = it.text
                                VoiceRecognitionEvent.Processing -> processing = true
                                else -> Unit
                            }
                        }
                        if (transcript.isBlank()) failure = VoiceRecognitionFailure.EMPTY
                    } catch (error: VoiceRecognitionException) {
                        transcript = ""
                        failure = error.failure
                    } finally {
                        if (finish === signal) {
                            job = null
                            finish = null
                            processing = false
                        }
                    }
                }
            }
        },
        onDenied = { failure = VoiceRecognitionFailure.PERMISSION }
    )
    OutlinedButton(
        enabled = target != null && !processing && finish?.isCompleted != true,
        onClick = { finish?.complete(Unit) ?: request { job == null } }
    ) { Text(stringResource(if (job == null) R.string.voice_test else R.string.voice_finish_test)) }
    if (job != null) Text(stringResource(if (processing) R.string.voice_transcribing else R.string.voice_listening))
    failure?.let { Text(stringResource(it.messageResource()), color = MaterialTheme.colorScheme.error) }
    if (transcript.isNotBlank()) Text(transcript)
}
