package org.starfall.generative.features.home.chat.logic

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import androidx.annotation.StringRes
import org.starfall.generative.R
import org.starfall.generative.integrations.speech.SpeechAudioPlayer
import org.starfall.generative.integrations.speech.SpeechPlaybackNotification
import org.starfall.generative.integrations.speech.SpeechSynthesisService
import org.starfall.generative.integrations.speech.TtsHelper
import org.starfall.generative.integrations.speech.SpeechPlaybackResult
import org.starfall.generative.shared.helpers.speech.speechText
import org.starfall.generative.shared.helpers.speech.speechChunks
import org.starfall.generative.integrations.speech.SpeechPlaybackException
import org.starfall.generative.shared.model.SpeechService
import org.starfall.generative.shared.model.SpeechEngine
import org.starfall.generative.integrations.speech.StandaloneSpeechClient
import org.starfall.generative.shared.model.effectiveTtsProviderId
import org.starfall.generative.shared.model.language.ModelType
import org.starfall.generative.shared.model.provider.ModelProvider
import org.starfall.generative.shared.model.preferences.AppPreferences

internal class ChatSpeechCoordinator(
    private val scope: CoroutineScope,
    private val preferences: StateFlow<AppPreferences>,
    private val providers: StateFlow<List<ModelProvider>>,
    private val services: StateFlow<List<SpeechService>>,
    private val tts: TtsHelper,
    private val synthesis: SpeechSynthesisService,
    private val player: SpeechAudioPlayer,
    private val notification: SpeechPlaybackNotification? = null
) {
    private var job: Job? = null
    private var requestNumber = 0L
    private val activeMessage = MutableStateFlow<String?>(null)
    val speakingMessageId = activeMessage.asStateFlow()
    private val activeTestService = MutableStateFlow<String?>(null)
    val activeTestServiceId = activeTestService.asStateFlow()

    fun speakWithService(
        service: SpeechService, text: String, messageId: String? = null, isTest: Boolean = false,
        onComplete: (SpeechPlaybackResult) -> Unit = {},
    ) {
        val plainText = speechText(text, includeCodeBlocks = preferences.value.ttsReadCodeBlocks)
        if (plainText.isBlank()) { onComplete(SpeechPlaybackResult.COMPLETED); return }
        stop()
        notification?.clearFailure()
        val request = requestNumber
        activeMessage.value = messageId
        if (isTest) activeTestService.value = service.id
        val onFinished = { result: SpeechPlaybackResult ->
            if (request == requestNumber) {
                activeMessage.value = null
                activeTestService.value = null
                notification?.hide()
            }
            onComplete(result)
        }
        val onStarted = {
            if (request == requestNumber) notification?.show(service.name) { stop() }
            Unit
        }
        fun reportFailure(@StringRes reasonRes: Int, detail: String? = null) {
            if (request != requestNumber) return
            notification?.showFailure(reasonRes)
            tts.reportError(detail, reasonRes)
        }
        if (service.engine == SpeechEngine.SYSTEM) {
            tts.speakWithResult(plainText, service.speed, service.pitch, service.voice, onStarted = onStarted, onFinished = onFinished)
            return
        }
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var result = SpeechPlaybackResult.FAILED
            try {
                val provider = if (service.engine.standalone) null else providers.value.find { it.id == service.provider }
                if (!service.engine.standalone) {
                    if (provider == null) {
                        reportFailure(R.string.speech_provider_missing)
                        return@launch
                    }
                    val modelId = service.modelId
                    if (modelId == null) {
                        reportFailure(R.string.speech_model_missing)
                        return@launch
                    }
                    if (provider.config.modelConfigs[modelId]?.modelType != ModelType.TEXT_TO_SPEECH ||
                        provider.config.modelIds?.contains(modelId) == false) {
                        reportFailure(R.string.speech_model_unavailable)
                        return@launch
                    }
                }
                val standalone = if (service.engine.standalone) StandaloneSpeechClient() else null
                val chunks = speechChunks(plainText, maxWordsPerChunk = service.maxWordsPerChunk.coerceAtLeast(1),
                    maxCharacters = if (service.engine == SpeechEngine.SPEECHIFY) 1_900 else 4_000)
                player.playSession(onStarted = onStarted, speed = if (standalone != null) service.speed else 1f) { playChunk ->
                    synthesizeAndPlaySpeechChunks(
                        chunks = chunks,
                        parallelRequests = service.parallelRequests,
                        requestSpacingMillis = (service.requestSpacingSeconds.coerceAtLeast(0f) * 1_000).toLong(),
                        maxConcurrentRequests = service.maxConcurrentRequests.coerceAtLeast(1),
                        synthesize = { chunk ->
                            if (standalone != null) standalone.synthesize(service, chunk)
                            else synthesis.synthesize(requireNotNull(provider), service, chunk)
                        },
                        play = { audio ->
                            ensureActive()
                            if (request != requestNumber) throw CancellationException("Speech request was replaced")
                            playChunk(audio)
                        }
                    )
                }
                result = SpeechPlaybackResult.COMPLETED
            } catch (e: CancellationException) {
                result = SpeechPlaybackResult.STOPPED
                throw e
            } catch (e: SpeechPlaybackException) {
                reportFailure(R.string.speech_playback_failed)
            } catch (e: Exception) {
                reportFailure(R.string.speech_synthesis_failed, e.localizedMessage)
            } finally { onFinished(result) }
        }
    }

    fun speak(text: String, messageId: String? = null) {
        if (messageId != null && activeMessage.value == messageId) { stop(); return }
        val available = services.value
        val selectedId = available.effectiveTtsProviderId(preferences.value.selectedSpeechServiceId)
        val service = selectedId?.let { id -> available.find { it.id == id } }
            ?: return
        speakWithService(service, text, messageId)
    }

    suspend fun speakVoiceReply(text: String, messageId: String) {
        val available = services.value
        val selectedId = available.effectiveTtsProviderId(preferences.value.selectedSpeechServiceId)
        val service = available.firstOrNull { it.id == selectedId } ?: return
        val completed = CompletableDeferred<SpeechPlaybackResult>()
        speakWithService(service, text, messageId, onComplete = { completed.complete(it) })
        val request = requestNumber
        try {
            // A broken system engine can fail to invoke its completion callback.
            when (withTimeoutOrNull(5 * 60_000L) { completed.await() }) {
                SpeechPlaybackResult.FAILED -> error("Voice reply playback failed")
                null -> error("Voice reply playback timed out")
                else -> Unit
            }
        } finally {
            if (!completed.isCompleted && request == requestNumber) stop()
        }
    }

    fun stop() {
        requestNumber++
        notification?.hide()
        activeMessage.value = null
        activeTestService.value = null
        job?.cancel()
        job = null
        tts.stop()
        player.stop()
    }

    fun shutdown() {
        stop()
        tts.shutdown()
        player.shutdown()
    }
}
