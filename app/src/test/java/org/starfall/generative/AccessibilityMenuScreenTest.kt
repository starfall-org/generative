package org.starfall.generative

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.starfall.generative.features.menu.ui.AccessibilityMenuScreen
import org.starfall.generative.shared.ui.theme.GenerativeTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccessibilityMenuScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun listsSpeechRecognitionAndConfigurationInOrderAndRoutesEach() {
        val clicked = mutableListOf<String>()
        compose.setContent {
            GenerativeTheme(themeMode = "LIGHT", amoledMode = false, dynamicColor = false) {
                AccessibilityMenuScreen(
                    onBack = { clicked += "Back" },
                    onNavigateToSpeech = { clicked += "Speech" },
                    onNavigateToVoice = { clicked += "Voice" },
                    onNavigateToConfiguration = { clicked += "Configuration" }
                )
            }
        }
        compose.onNode(hasText("Accessibility")).assertExists()
        compose.onNodeWithTag("app-menu-speech").performClick()
        compose.onNodeWithTag("app-menu-voice").performClick()
        val voice = compose.onNodeWithTag("app-menu-voice").fetchSemanticsNode().boundsInRoot
        val configuration = compose.onNodeWithTag("app-menu-accessibility-configuration")
            .fetchSemanticsNode().boundsInRoot
        assertTrue(configuration.top > voice.top)
        compose.onNode(hasText("Accessibility Configuration")).assertExists()
        compose.onNodeWithTag("app-menu-accessibility-configuration").performClick()
        compose.runOnIdle { assertEquals(listOf("Speech", "Voice", "Configuration"), clicked) }
    }
}
