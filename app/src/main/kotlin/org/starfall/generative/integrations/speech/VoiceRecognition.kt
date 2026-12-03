package org.starfall.generative.integrations.speech

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import org.starfall.generative.shared.model.VoiceRecognitionFailure
import org.starfall.generative.shared.model.VoiceService
import org.starfall.generative.shared.model.VoiceSource
import org.starfall.generative.shared.model.provider.ModelProvider
import java.util.Locale

data class VoiceRecognitionTarget(val service: VoiceService, val provider: ModelProvider? = null) {
    val system: Boolean get() = service.source == VoiceSource.SYSTEM
}

sealed interface VoiceRecognitionEvent {
    data object SpeechStarted : VoiceRecognitionEvent
    data object SpeechEnded : VoiceRecognitionEvent
    data object Processing : VoiceRecognitionEvent
    data class Partial(val text: String) : VoiceRecognitionEvent
    /** Confirmed native segment, not repeated in the terminal return value. */
    data class FinalSegment(val text: String, val speechContinues: Boolean = false) : VoiceRecognitionEvent
}

class VoiceRecognitionException(
    val failure: VoiceRecognitionFailure,
    val transient: Boolean = false
) : Exception(failure.name)

class VoiceRecognition(
    context: Context,
    private val loadProvider: suspend (ModelProvider) -> ModelProvider,
) {
    private val app = context.applicationContext
    private val system = AndroidVoiceRecognizer(app)
    private val microphone = Mutex()
    private val transcription = ProviderTranscription()

    fun systemEngines(): Map<String, String> = system.engines()
    fun defaultEngineLabel(): String? = system.defaultLabel()
    fun isSystemAvailable(component: String?): Boolean = system.available(component)

    fun hasPermission(): Boolean = ContextCompat.checkSelfPermission(app,
        Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun target(service: VoiceService?, providers: List<ModelProvider>): VoiceRecognitionTarget? {
        service ?: return null
        if (!validVoiceLanguage(service.language)) return null
        return when (service.source) {
            VoiceSource.SYSTEM -> service.takeIf { system.available(it.systemComponent) }?.let { VoiceRecognitionTarget(it) }
            VoiceSource.PROVIDER -> providers.firstOrNull {
                it.id == service.providerId && supportsVoiceModel(it, service.modelId.orEmpty())
            }?.let { VoiceRecognitionTarget(service, it) }
        }
    }

    /** One device-wide capture/transcription segment at a time, shared by chat and the service test. */
    suspend fun recognize(
        target: VoiceRecognitionTarget,
        finish: Deferred<Unit>,
        silenceMillis: Long = 900L,
        onEvent: (VoiceRecognitionEvent) -> Unit,
    ): String {
        if (!hasPermission()) throw VoiceRecognitionException(VoiceRecognitionFailure.PERMISSION)
        if (!microphone.tryLock()) throw VoiceRecognitionException(VoiceRecognitionFailure.MICROPHONE, transient = true)
        try {
            return if (target.system) system.recognize(target.service, finish, silenceMillis, onEvent)
            else {
                val send = withContext(Dispatchers.IO) {
                    val provider = requireNotNull(target.provider)
                    val loaded = loadProvider(provider)
                    check(loaded.id == provider.id)
                    transcription.prepare(loaded, requireNotNull(target.service.modelId), target.service.language)
                }
                val wav = captureVoiceWave(finish, ::hasPermission, onEvent) ?: return ""
                onEvent(VoiceRecognitionEvent.Processing)
                send(wav)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: VoiceRecognitionException) {
            throw error
        } catch (_: SecurityException) {
            throw VoiceRecognitionException(VoiceRecognitionFailure.PERMISSION)
        } catch (_: Exception) {
            throw VoiceRecognitionException(VoiceRecognitionFailure.CONNECTION)
        } finally {
            microphone.unlock()
        }
    }
}

fun validVoiceLanguage(language: String): Boolean =
    language.isBlank() || Locale.forLanguageTag(language.trim()).language.length in 2..3
