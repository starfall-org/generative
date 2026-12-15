package org.starfall.generative

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.starfall.generative.features.accessibility.ui.AccessibilityConfigurationScreen
import org.starfall.generative.shared.model.SpeechEngine
import org.starfall.generative.shared.model.SpeechService
import org.starfall.generative.shared.model.VoiceService
import org.starfall.generative.shared.model.VoiceSource
import org.starfall.generative.shared.model.api.ModelApiType
import org.starfall.generative.shared.model.provider.ModelProvider
import org.starfall.generative.shared.ui.theme.GenerativeTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi", application = LibraryTestApplication::class)
class AccessibilityConfigurationScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun sttBelowTtsSelectsTheVoiceChatService() {
        val provider = ModelProvider("cloud", "Cloud Provider", ModelApiType.OPENAI, baseUrl = "https://example.test")
        var selectedVoiceId by mutableStateOf<String?>(null)
        var savedTtsId: String? = null
        compose.setScreenContent {
            GenerativeTheme(darkTheme = false, amoledMode = false) {
                AccessibilityConfigurationScreen(
                    providers = listOf(provider),
                    speechServices = listOf(SpeechService("tts", "Reading Voice")),
                    selectedSpeechServiceId = "tts",
                    onSetTtsProvider = { savedTtsId = it },
                    availableVoiceServices = listOf(
                        VoiceService("system", "Device Recognition", systemComponent = "device-engine"),
                        VoiceService("provider", "Cloud Recognition", source = VoiceSource.PROVIDER,
                            providerId = provider.id, modelId = "whisper-1")
                    ),
                    systemVoiceEngines = mapOf("device-engine" to "Device Engine"),
                    selectedVoiceServiceId = selectedVoiceId,
                    onSetSttService = { selectedVoiceId = it },
                    onBack = {}
                )
            }
        }

        compose.onNodeWithText("Accessibility Configuration").assertIsDisplayed()
        val ttsTitle = compose.onNodeWithText("TTS Service").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val sttTitle = compose.onNodeWithText("STT Service").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(sttTitle.top > ttsTitle.bottom)
        compose.onNodeWithText("No STT service selected").performClick()
        compose.onNodeWithText("Device Engine").assertIsDisplayed()
        compose.onNodeWithText("Cloud Provider").assertIsDisplayed()
        compose.onNodeWithText("whisper-1").assertIsDisplayed()
        compose.onNodeWithTag("stt-service-option-provider").performClick().assertDoesNotExist()
        compose.onNodeWithText("Cloud Recognition").assertIsDisplayed()
        compose.onNodeWithText("Reading Voice").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("provider", selectedVoiceId)
            assertEquals(null, savedTtsId)
        }
    }

    @Test
    fun ttsSheetShowsFullCardsAndSelectsService() {
        var selectedId: String? = null
        compose.setScreenContent {
            GenerativeTheme(darkTheme = false, amoledMode = false) {
                AccessibilityConfigurationScreen(
                    providers = emptyList(),
                    speechServices = listOf(
                        SpeechService("system", "System Voice"),
                        SpeechService(
                            id = "cloud", name = "Studio Voice",
                            engine = SpeechEngine.ELEVENLABS,
                            modelId = "eleven-v3", voice = "Rachel"
                        )
                    ),
                    selectedSpeechServiceId = "system",
                    onSetTtsProvider = { selectedId = it },
                    availableVoiceServices = emptyList(),
                    systemVoiceEngines = emptyMap(),
                    selectedVoiceServiceId = null,
                    onSetSttService = {},
                    onBack = {}
                )
            }
        }

        compose.onNodeWithText("System Voice").performClick()
        compose.onNodeWithTag("tts-service-option-cloud").assertIsDisplayed()
        compose.onNodeWithText("ElevenLabs").assertIsDisplayed()
        compose.onNodeWithText("Model: eleven-v3 · Voice: Rachel").assertIsDisplayed()
        compose.onNodeWithTag("tts-service-option-cloud").performClick()
        compose.runOnIdle { assertEquals("cloud", selectedId) }
        compose.onNodeWithTag("tts-service-option-cloud").assertDoesNotExist()
    }
}
