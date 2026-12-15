package org.starfall.generative

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.starfall.generative.shared.ui.inputs.EditorTextField

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi", application = LibraryTestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorTextFieldScrollTest {
    @get:Rule val compose = createComposeRule()

    private fun scrollOffset(): Float {
        val node = compose.onNodeWithTag("editor").fetchSemanticsNode()
        return node.config[SemanticsProperties.VerticalScrollAxisRange].value()
    }

    @Test
    fun focusingALongDocumentKeepsItsScrollPosition() {
        var text by mutableStateOf((1..300).joinToString("\n") { "Line $it of the instruction" })
        compose.setContent {
            MaterialTheme {
                Box(Modifier.size(320.dp, 480.dp)) {
                    EditorTextField(
                        value = text,
                        onValueChange = { text = it },
                        textStyle = TextStyle(fontSize = 14.sp),
                        modifier = Modifier.fillMaxSize().testTag("editor")
                    )
                }
            }
        }
        repeat(3) { compose.onNodeWithTag("editor").performTouchInput { swipeUp() } }
        val before = scrollOffset()
        assertTrue("The document should be scrolled down before tapping", before > 0f)

        compose.onNodeWithTag("editor").performTouchInput { click(center) }
        compose.onNodeWithTag("editor").assertIsFocused()

        assertTrue("Tapping must not jump back to the top (was $before, now ${scrollOffset()})",
            scrollOffset() > 0f)
    }
}
