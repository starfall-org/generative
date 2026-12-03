package org.starfall.generative.features.voice.logic

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.starfall.generative.integrations.speech.VoiceRecognition
import org.starfall.generative.integrations.speech.VoiceRecognitionEvent
import org.starfall.generative.integrations.speech.VoiceRecognitionTarget

internal suspend fun testVoiceService(
    recognition: VoiceRecognition,
    target: VoiceRecognitionTarget,
    finish: CompletableDeferred<Unit>,
    onEvent: (VoiceRecognitionEvent) -> Unit,
): String = coroutineScope {
    val captureLimit = launch { delay(15_000); finish.complete(Unit) }
    var silence: Job? = null
    val confirmed = mutableListOf<String>()
    var heardSpeech = false
    try {
        val final = recognition.recognize(target, finish) { event ->
            when (event) {
                VoiceRecognitionEvent.SpeechStarted -> {
                    heardSpeech = true
                    silence?.cancel()
                }
                VoiceRecognitionEvent.SpeechEnded -> {
                    silence?.cancel()
                    silence = launch { delay(900); finish.complete(Unit) }
                }
                is VoiceRecognitionEvent.FinalSegment -> {
                    confirmed += event.text
                    if (event.speechContinues || !heardSpeech) silence?.cancel()
                    heardSpeech = event.speechContinues
                    if (!heardSpeech && silence?.isActive != true) silence = launch { delay(900); finish.complete(Unit) }
                }
                else -> Unit
            }
            when (event) {
                is VoiceRecognitionEvent.FinalSegment ->
                    onEvent(VoiceRecognitionEvent.Partial(confirmed.joinToString(" ")))
                is VoiceRecognitionEvent.Partial ->
                    onEvent(VoiceRecognitionEvent.Partial((confirmed + event.text).joinToString(" ")))
                else -> onEvent(event)
            }
        }
        (confirmed + final).filter(String::isNotBlank).joinToString(" ")
    } finally {
        captureLimit.cancel()
        silence?.cancel()
    }
}
