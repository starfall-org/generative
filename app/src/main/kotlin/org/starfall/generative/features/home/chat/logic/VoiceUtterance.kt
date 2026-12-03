package org.starfall.generative.features.home.chat.logic

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.starfall.generative.features.home.chat.model.VoiceChatPhase
import org.starfall.generative.features.home.chat.model.VoiceChatState
import org.starfall.generative.integrations.speech.VoiceRecognitionEvent
import org.starfall.generative.integrations.speech.VoiceRecognitionException
import org.starfall.generative.shared.model.VoiceRecognitionFailure

internal typealias RecognizeVoiceSegment = suspend (Deferred<Unit>, (VoiceRecognitionEvent) -> Unit) -> String

private sealed interface UtteranceEvent {
    data class Recognition(val segment: Int, val event: VoiceRecognitionEvent) : UtteranceEvent
    data class Result(val segment: Int, val text: String) : UtteranceEvent
    data class Failed(val segment: Int, val error: VoiceRecognitionException) : UtteranceEvent
    data class Silence(val revision: Int) : UtteranceEvent
}

/** A system segment can finish before the silence window. Keep its final text while listening for the next. */
internal suspend fun captureVoiceUtterance(
    system: Boolean,
    silenceMillis: Long,
    recognize: RecognizeVoiceSegment,
    publish: (VoiceChatState) -> Unit,
    recover: suspend (VoiceRecognitionFailure, String) -> Unit,
): String = coroutineScope {
    val events = Channel<UtteranceEvent>(Channel.UNLIMITED)
    val finals = mutableListOf<String>()
    var segment = 0
    var revision = 0
    var timer: Job? = null
    var capture: Job? = null
    var finish = CompletableDeferred<Unit>()
    var heardSpeech = false
    var confirmedInSession = false
    var silenceElapsed = false
    var partial = ""
    var transientFailures = 0

    fun display(phase: VoiceChatPhase) =
        publish(VoiceChatState(phase, (finals + partial).filter(String::isNotBlank).joinToString(" ")))

    fun startSegment(backoff: Long = 0) {
        val token = ++segment
        val signal = CompletableDeferred<Unit>()
        finish = signal
        heardSpeech = false
        confirmedInSession = false
        partial = ""
        capture = launch {
            if (backoff > 0) delay(backoff)
            try {
                val text = recognize(signal) { events.trySend(UtteranceEvent.Recognition(token, it)) }
                events.send(UtteranceEvent.Result(token, text.trim()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: VoiceRecognitionException) {
                events.send(UtteranceEvent.Failed(token, e))
            }
        }
    }

    fun scheduleSilence() {
        if (timer != null) return
        val token = ++revision
        timer = launch {
            delay(silenceMillis)
            events.send(UtteranceEvent.Silence(token))
        }
        display(VoiceChatPhase.SILENCE)
    }

    fun cancelSilence() {
        revision++
        timer?.cancel()
        timer = null
    }

    suspend fun recoverSegment(failure: VoiceRecognitionFailure) {
        cancelSilence()
        // Keep only confirmed results. Retry listens for the missing speech; it never sends a partial.
        partial = ""
        recover(failure, finals.joinToString(" "))
        silenceElapsed = false
        transientFailures = 0
        startSegment()
        display(VoiceChatPhase.LISTENING)
    }

    try {
        display(VoiceChatPhase.LISTENING)
        startSegment()
        while (true) {
            when (val event = events.receive()) {
                is UtteranceEvent.Recognition -> if (event.segment == segment) {
                    when (val signal = event.event) {
                        VoiceRecognitionEvent.SpeechStarted -> if (!silenceElapsed) {
                            heardSpeech = true
                            cancelSilence()
                            display(VoiceChatPhase.LISTENING)
                        }
                        VoiceRecognitionEvent.SpeechEnded -> if (!silenceElapsed && heardSpeech) scheduleSilence()
                        VoiceRecognitionEvent.Processing -> display(VoiceChatPhase.TRANSCRIBING)
                        is VoiceRecognitionEvent.FinalSegment -> {
                            val text = signal.text.trim()
                            if (text.isNotEmpty()) {
                                finals += text
                                confirmedInSession = true
                                // A later final is evidence of more speech even if the engine omitted activity callbacks.
                                val hadSpeech = heardSpeech
                                heardSpeech = signal.speechContinues
                                partial = ""
                                when {
                                    silenceElapsed -> display(VoiceChatPhase.TRANSCRIBING)
                                    signal.speechContinues -> {
                                        cancelSilence()
                                        display(VoiceChatPhase.LISTENING)
                                    }
                                    else -> {
                                        if (!hadSpeech) cancelSilence()
                                        scheduleSilence()
                                        display(VoiceChatPhase.SILENCE)
                                    }
                                }
                            }
                        }
                        is VoiceRecognitionEvent.Partial -> {
                            partial = signal.text
                            display(when {
                                silenceElapsed -> VoiceChatPhase.TRANSCRIBING
                                timer != null -> VoiceChatPhase.SILENCE
                                else -> VoiceChatPhase.LISTENING
                            })
                        }
                    }
                }
                is UtteranceEvent.Silence -> if (event.revision == revision) {
                    silenceElapsed = true
                    // A native segmented request may still have buffered results. Stop it and await its end.
                    if (system && !confirmedInSession && !heardSpeech && partial.isBlank() && finals.isNotEmpty()) break
                    display(VoiceChatPhase.TRANSCRIBING)
                    finish.complete(Unit)
                }
                is UtteranceEvent.Result -> if (event.segment == segment) {
                    transientFailures = 0
                    if (event.text.isNotBlank()) {
                        finals += event.text
                    } else if (heardSpeech || partial.isNotBlank() || !system) {
                        recoverSegment(VoiceRecognitionFailure.EMPTY)
                        continue
                    }
                    partial = ""
                    if (!system || silenceElapsed) {
                        if (finals.isNotEmpty()) break
                        recoverSegment(VoiceRecognitionFailure.EMPTY)
                        continue
                    }
                    // An idle segment must not start a countdown after a failed segment was retried.
                    if (event.text.isNotBlank() || confirmedInSession) scheduleSilence()
                    startSegment(if (event.text.isBlank() && !confirmedInSession) 250 else 0)
                    display(if (timer == null) VoiceChatPhase.LISTENING else VoiceChatPhase.SILENCE)
                }
                is UtteranceEvent.Failed -> if (event.segment == segment) {
                    if (!event.error.transient || !system || confirmedInSession || heardSpeech || partial.isNotBlank() ||
                        silenceElapsed || ++transientFailures > 2
                    ) {
                        recoverSegment(event.error.failure)
                    } else {
                        startSegment(250L * transientFailures)
                    }
                }
            }
        }
        finals.joinToString(" ").ifBlank { throw VoiceRecognitionException(VoiceRecognitionFailure.EMPTY) }
    } finally {
        timer?.cancel()
        capture?.cancel()
        events.cancel()
    }
}
