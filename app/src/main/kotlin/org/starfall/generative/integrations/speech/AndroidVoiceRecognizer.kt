package org.starfall.generative.integrations.speech

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.starfall.generative.shared.model.VoiceRecognitionFailure
import org.starfall.generative.shared.model.VoiceService

internal class AndroidVoiceRecognizer(private val context: Context) {
    fun engines(): Map<String, String> {
        val pm = context.packageManager
        return pm.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .filter { it.serviceInfo.enabled && it.serviceInfo.exported }
            .associate { info ->
                val service = info.serviceInfo
                ComponentName(service.packageName, service.name).flattenToString() to info.loadLabel(pm).toString()
            }
    }

    fun defaultLabel(): String? {
        val component = Settings.Secure.getString(context.contentResolver, "voice_recognition_service")
            ?.let(ComponentName::unflattenFromString) ?: return null
        return engines()[component.flattenToString()]
    }

    fun available(component: String?): Boolean =
        if (component == null) SpeechRecognizer.isRecognitionAvailable(context) else component in engines()

    suspend fun recognize(
        service: VoiceService,
        finish: Deferred<Unit>,
        silenceMillis: Long,
        emit: (VoiceRecognitionEvent) -> Unit,
    ): String = withContext(Dispatchers.Main.immediate) {
        if (!available(service.systemComponent)) throw VoiceRecognitionException(VoiceRecognitionFailure.ENGINE_UNAVAILABLE)
        try {
            recognizeAttempt(service, finish, silenceMillis, segmented = true, emit = emit)
        } catch (_: SegmentedRecognitionRejected) {
            // Only an early rejection before speech/ready is safe to retry with a regular request.
            if (finish.isCompleted) "" else
                recognizeAttempt(service, finish, silenceMillis, segmented = false, emit = emit)
        }
    }

    private suspend fun recognizeAttempt(
        service: VoiceService,
        finish: Deferred<Unit>,
        silenceMillis: Long,
        segmented: Boolean,
        emit: (VoiceRecognitionEvent) -> Unit,
    ): String = coroutineScope {
        val intent = systemRecognitionIntent(service, silenceMillis, segmented)
        val recognizer = service.systemComponent?.let(ComponentName::unflattenFromString)
            ?.let { SpeechRecognizer.createSpeechRecognizer(context, it) }
            ?: SpeechRecognizer.createSpeechRecognizer(context)
        val listener = SystemRecognitionSession(
            Build.VERSION.SDK_INT >= 33 && intent.hasExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION),
            emit
        )
        var stop: Job? = null
        try {
            recognizer.setRecognitionListener(listener)
            recognizer.startListening(intent)
            stop = launch {
                finish.await()
                if (!listener.result.isCompleted) {
                    listener.stopping = true
                    recognizer.stopListening()
                    emit(VoiceRecognitionEvent.Processing)
                    // Some engines never return a terminal callback after an explicit stop.
                    delay(5_000)
                    listener.result.completeExceptionally(VoiceRecognitionException(VoiceRecognitionFailure.CONNECTION))
                }
            }
            withTimeoutOrNull(60_000) { listener.result.await() }
                ?: throw VoiceRecognitionException(VoiceRecognitionFailure.CONNECTION, transient = true)
        } finally {
            listener.close()
            stop?.cancel()
            try { recognizer.cancel() } finally { recognizer.destroy() }
        }
    }
}

internal fun systemRecognitionIntent(service: VoiceService, silenceMillis: Long, segmented: Boolean): Intent {
    // Engine endpoint hints are best-effort; the chat coordinator owns the send delay.
    val endpointMillis = silenceMillis.coerceIn(100L, 500L)
    return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, endpointMillis)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, endpointMillis)
        .apply {
            if (segmented && Build.VERSION.SDK_INT >= 33) {
                putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION,
                    RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS)
            }
            service.language.trim().takeIf(String::isNotEmpty)?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
        }
}

internal class SegmentedRecognitionRejected : Exception()

/** One native request. Final segments are published once, separately from its terminal result. */
internal class SystemRecognitionSession(
    private val requestedSegmented: Boolean,
    private val emit: (VoiceRecognitionEvent) -> Unit,
) : RecognitionListener {
    val result = CompletableDeferred<String>()
    private var active = true
    private var ready = false
    private var speaking = false
    private var reportedSpeech = false
    private var endedAwaitingFinal = false
    private var receivedSegments = false
    var stopping = false
    private val accepting get() = active && !result.isCompleted

    private fun speechStarted() {
        if (!speaking) {
            speaking = true
            reportedSpeech = true
            emit(VoiceRecognitionEvent.SpeechStarted)
        }
    }

    private fun speechEnded() {
        if (speaking) {
            speaking = false
            endedAwaitingFinal = true
            emit(VoiceRecognitionEvent.SpeechEnded)
        }
    }

    override fun onReadyForSpeech(params: Bundle?) { if (accepting) ready = true }
    override fun onBeginningOfSpeech() { if (accepting) speechStarted() }
    override fun onEndOfSpeech() { if (accepting) speechEnded() }
    override fun onRmsChanged(rmsdB: Float) = Unit
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEvent(eventType: Int, params: Bundle?) = Unit

    override fun onPartialResults(partialResults: Bundle?) {
        if (!accepting) return
        transcript(partialResults).takeIf(String::isNotBlank)?.let {
            if (!reportedSpeech) speechStarted()
            emit(VoiceRecognitionEvent.Partial(it))
        }
    }

    override fun onSegmentResults(segmentResults: Bundle) {
        if (!accepting) return
        val text = transcript(segmentResults)
        if (text.isBlank()) return
        receivedSegments = true
        // A previous segment can be finalized after the next explicit speech-start callback.
        val continues = speaking && endedAwaitingFinal
        if (!continues) {
            speechEnded()
            reportedSpeech = false
        }
        endedAwaitingFinal = false
        emit(VoiceRecognitionEvent.FinalSegment(text, continues))
    }

    override fun onEndOfSegmentedSession() {
        if (!accepting) return
        speechEnded()
        // The end marker contains no transcript. Never promote unfinished partials.
        if (reportedSpeech) fail(VoiceRecognitionFailure.EMPTY) else result.complete("")
    }

    override fun onResults(results: Bundle?) {
        if (!accepting) return
        speechEnded()
        if (receivedSegments) {
            // A nonstandard engine may send both terminal callbacks. Segment results are authoritative.
            // If speech is still unconfirmed, its relation to a full result is ambiguous.
            if (reportedSpeech) fail(VoiceRecognitionFailure.EMPTY) else result.complete("")
        } else {
            // Engines that ignore EXTRA_SEGMENTED_SESSION follow the ordinary path.
            result.complete(transcript(results))
        }
    }

    override fun onError(error: Int) {
        if (!accepting) return
        if (requestedSegmented && error == SpeechRecognizer.ERROR_CLIENT && !ready &&
            !reportedSpeech && !receivedSegments && !stopping
        ) {
            result.completeExceptionally(SegmentedRecognitionRejected())
            return
        }
        speechEnded()
        when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                if (receivedSegments && reportedSpeech) fail(VoiceRecognitionFailure.EMPTY) else result.complete("")
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> fail(VoiceRecognitionFailure.PERMISSION)
            SpeechRecognizer.ERROR_AUDIO, SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                fail(VoiceRecognitionFailure.MICROPHONE, transient = true)
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                fail(VoiceRecognitionFailure.LANGUAGE)
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_SERVER_DISCONNECTED ->
                fail(VoiceRecognitionFailure.CONNECTION, transient = true)
            else -> fail(VoiceRecognitionFailure.CONNECTION)
        }
    }

    fun close() { active = false }

    private fun fail(failure: VoiceRecognitionFailure, transient: Boolean = false) {
        result.completeExceptionally(VoiceRecognitionException(failure, transient))
    }

    private fun transcript(bundle: Bundle?): String =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
}
