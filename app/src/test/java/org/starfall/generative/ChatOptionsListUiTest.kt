package org.starfall.generative

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.starfall.generative.features.chatoptions.ui.ChatOptionsScreen
import org.starfall.generative.shared.model.InstructionLibrary
import org.starfall.generative.shared.model.SavedInstruction
import org.starfall.generative.shared.model.SpeechService
import org.starfall.generative.shared.model.ToolSettings
import org.starfall.generative.shared.model.VoiceService
import org.starfall.generative.shared.model.VoiceSource
import org.starfall.generative.shared.model.api.ModelApiType
import org.starfall.generative.shared.model.preferences.AppPreferences
import org.starfall.generative.shared.model.provider.ModelProvider
import org.starfall.generative.shared.ui.theme.GenerativeTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi", application = LibraryTestApplication::class)
class ChatOptionsListUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun sttBelowTtsSelectsTheVoiceChatService() {
        val provider = ModelProvider("cloud", "Cloud Provider", ModelApiType.OPENAI, baseUrl = "https://example.test")
        var selectedVoiceId by mutableStateOf<String?>(null)
        var savedTtsId: String? = null
        compose.setScreenContent {
            GenerativeTheme(darkTheme = false, amoledMode = false) {
                ChatOptionsScreen(
                    providers = listOf(provider),
                    settings = ToolSettings(),
                    speechServices = listOf(SpeechService("tts", "Reading Voice")),
                    selectedSpeechServiceId = "tts",
                    onSetTtsProvider = { savedTtsId = it },
                    availableVoiceServices = listOf(
                        VoiceService("system", "Device Recognition", systemComponent = "device-engine"),
                        VoiceService("provider", "Cloud Recognition", source = VoiceSource.PROVIDER,
                            providerId = provider.id, modelId = "whisper-1")
                    ),
                    systemVoiceEngines = mapOf("device-engine" to "Device Engine"),
                    onSetSttService = { selectedVoiceId = it },
                    appPreferences = AppPreferences(selectedVoiceServiceId = selectedVoiceId),
                    onSave = { _, _ -> },
                    onBack = {}
                )
            }
        }

        compose.onNodeWithTag("chat-options-list").performScrollToIndex(5)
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
    fun gridLayoutKeepsInstructionDeleteAndSelectionInSync() {
        val instructions = listOf(
            SavedInstruction("first", "First instruction", "Be concise."),
            SavedInstruction("second", "Second instruction", "Show examples.")
        )
        var updated: InstructionLibrary? = null
        compose.setScreenContent {
            GenerativeTheme(darkTheme = false, amoledMode = false) {
                ChatOptionsScreen(
                    providers = emptyList(),
                    settings = ToolSettings(),
                    initialTab = "instructions",
                    instructionLibrary = InstructionLibrary(instructions, setOf("first")),
                    onInstructionLibraryChange = { updated = it },
                    onSave = { _, _ -> },
                    onBack = {}
                )
            }
        }

        compose.onNodeWithContentDescription("Switch to Grid View").performClick()
        compose.onNodeWithContentDescription("Switch to List View").assertIsDisplayed()
        val first = compose.onNodeWithText("First instruction").fetchSemanticsNode().boundsInRoot
        val second = compose.onNodeWithText("Second instruction").fetchSemanticsNode().boundsInRoot
        assertTrue("Grid cards should appear side by side", second.left > first.left)
        assertEquals(first.top, second.top, 1f)

        compose.onAllNodesWithContentDescription("More options")[0].performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.runOnIdle {
            assertEquals(listOf("second"), updated?.instructions?.map { it.id })
            assertEquals(emptySet<String>(), updated?.selectedIds)
        }
    }
}
