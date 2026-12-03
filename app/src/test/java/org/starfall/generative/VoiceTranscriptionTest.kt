package org.starfall.generative

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.starfall.generative.integrations.speech.ProviderTranscription
import org.starfall.generative.integrations.speech.TRANSCRIPTION_ENDPOINT
import org.starfall.generative.integrations.speech.VoiceAudioBuffer
import org.starfall.generative.integrations.speech.VoiceRecognitionEvent
import org.starfall.generative.integrations.speech.supportsVoiceModel
import org.starfall.generative.shared.model.api.ModelApiType
import org.starfall.generative.shared.model.auth.AuthMethod
import org.starfall.generative.shared.model.auth.Authorization
import org.starfall.generative.shared.model.language.ModelConfiguration
import org.starfall.generative.shared.model.language.ModelType
import org.starfall.generative.shared.model.provider.ModelProvider
import org.starfall.generative.shared.model.provider.ProviderConfiguration

class VoiceTranscriptionTest {
    @Test fun usesTranscriptionContractAndProviderSettings() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"text":" recognized "}"""))
            val provider = provider(server.url("/v1/chat/completions").toString())
            val override = provider.copy(config = provider.config.copy(
                customEndpoints = mapOf(TRANSCRIPTION_ENDPOINT to server.url("/custom").toString())
            ))
            assertEquals("recognized", ProviderTranscription().prepare(override, "stt", "vi-VN")("RIFF".toByteArray()))
            val first = server.takeRequest()
            assertEquals("/custom?key=fixture", first.path)
            assertEquals("test", first.getHeader("X-Fixture"))
            assertTrue(first.getHeader("Content-Type").orEmpty().startsWith("multipart/form-data"))
            val body = first.body.readUtf8()
            assertTrue(body.contains("name=\"model\"\r\nContent-Length: 3\r\n\r\nstt") ||
                body.contains("name=\"model\"\r\n\r\nstt"))
            assertTrue(body.contains("filename=\"speech.wav\""))
            assertTrue(body.contains("audio/wav") && body.contains("RIFF"))
            assertTrue(body.contains("name=\"language\"") && body.contains("\r\n\r\nvi\r\n"))
            server.enqueue(MockResponse().setBody("""{"text":"second"}"""))
            assertEquals("second", ProviderTranscription().prepare(provider, "stt", "")(byteArrayOf(1)))
            assertEquals("/v1/audio/transcriptions?key=fixture", server.takeRequest().path)
        }
    }

    @Test fun onlyEnabledTranscriptionModelsOnSupportedProtocolsPassTheFilter() {
        val provider = provider("https://example.com")
        assertTrue(supportsVoiceModel(provider, "stt"))
        assertFalse(supportsVoiceModel(provider, "chat"))
        assertFalse(supportsVoiceModel(provider.copy(type = ModelApiType.GOOGLE), "stt"))
        assertFalse(supportsVoiceModel(provider.copy(config = provider.config.copy(modelIds = emptyList())), "stt"))
    }

    @Test fun silentFramesAreDiscardedAndShortPausesDontEndSpeech() {
        val buffer = VoiceAudioBuffer()
        val silence = ShortArray(320)
        val speech = ShortArray(320) { 2_000 }
        repeat(100) { assertNull(buffer.accept(silence, silence.size)) }
        assertNull(buffer.wave())
        assertNull(buffer.accept(speech, speech.size))
        assertEquals(VoiceRecognitionEvent.SpeechStarted, buffer.accept(speech, speech.size))
        repeat(6) { assertNull(buffer.accept(silence, silence.size)) }
        assertEquals(VoiceRecognitionEvent.SpeechEnded, buffer.accept(silence, silence.size))
        assertEquals("RIFF", String(checkNotNull(buffer.wave()), 0, 4, Charsets.US_ASCII))
    }

    @Test fun continuousSpeechAtCaptureLimitProducesBoundedWaveInsteadOfDiscardingAudio() {
        val buffer = VoiceAudioBuffer()
        val speech = ShortArray(320) { 2_000 }
        repeat(50 * 45 - 1) { buffer.accept(speech, speech.size) }
        assertFalse(buffer.limitReached)
        buffer.accept(speech, speech.size)
        assertTrue(buffer.limitReached)
        val wave = checkNotNull(buffer.wave())
        assertEquals(44 + 16_000 * 2 * 45, wave.size)
        buffer.accept(speech, speech.size)
        assertArrayEquals(wave, buffer.wave())
    }

    @Test fun trailingSilenceAllowsConfiguredDelayAndIsNotUploadedInFull() {
        val buffer = VoiceAudioBuffer()
        val speech = ShortArray(320) { 2_000 }
        val silence = ShortArray(320)
        repeat(50 * 44) { buffer.accept(speech, speech.size) }
        repeat(50 * 10) { buffer.accept(silence, silence.size) }
        assertFalse(buffer.limitReached)
        assertEquals(44 + 16_000 * 2 * 44 + 320 * 2 * 10, checkNotNull(buffer.wave()).size)
    }

    private fun provider(url: String) = ModelProvider(
        "p", "P", ModelApiType.OPENAI,
        auth = Authorization(method = AuthMethod.QUERY_PARAM, key = "key", value = "fixture"),
        baseUrl = url,
        config = ProviderConfiguration(
            headers = mapOf("X-Fixture" to "test"),
            modelConfigs = mapOf("stt" to ModelConfiguration(modelType = ModelType.SPEECH_TO_TEXT))
        )
    )
}
