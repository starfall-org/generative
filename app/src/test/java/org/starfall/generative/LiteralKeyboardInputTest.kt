package org.starfall.generative

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.starfall.generative.shared.model.api.ModelApiType
import org.starfall.generative.shared.ui.inputs.ApiKeyField
import org.starfall.generative.shared.ui.inputs.OutlinedTextField
import org.starfall.generative.shared.ui.providers.ProviderBaseUrlField

@OptIn(ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = LibraryTestApplication::class)
class LiteralKeyboardInputTest {
    @get:Rule val compose = createComposeRule()

    @Test fun editorInfoUsesUriForProviderUrlAndTextForApiKey() {
        var currentEditorInfo: EditorInfo? = null
        compose.setContent {
            InterceptPlatformTextInput(interceptor = { request, _ ->
                currentEditorInfo = EditorInfo().also { request.createInputConnection(it) }
                awaitCancellation()
            }) {
                MaterialTheme {
                    Column {
                        ProviderBaseUrlField(ModelApiType.OPENAI, "", valid = true, onChange = {})
                        ApiKeyField("test-key", {}, Modifier.testTag("key"), singleLine = true)
                        OutlinedTextField("", {}, Modifier.testTag("prose"), singleLine = true)
                    }
                }
            }
        }

        fun editorInfo(): EditorInfo = compose.runOnIdle {
            checkNotNull(currentEditorInfo).also { currentEditorInfo = null }
        }

        compose.onNode(hasSetTextAction() and hasText("Base URL")).performClick()
        val url = editorInfo()
        assertEquals(InputType.TYPE_TEXT_VARIATION_URI, url.inputType and InputType.TYPE_MASK_VARIATION)
        assertTrue(url.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0)
        assertEquals(0, url.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)

        compose.onNodeWithTag("key").performClick()
        val key = editorInfo()
        assertEquals(InputType.TYPE_TEXT_VARIATION_NORMAL, key.inputType and InputType.TYPE_MASK_VARIATION)
        assertTrue(key.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0)
        // Gboard treats this flag as Incognito mode and disables its clipboard, so API keys must not set it.
        assertEquals(0, key.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)

        compose.onNodeWithTag("prose").performClick()
        val prose = editorInfo()
        assertEquals(0, prose.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        assertTrue(prose.inputType and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES != 0)
    }
}
