package org.starfall.generative.shared.ui.inputs

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue

/**
 * A document-sized editing canvas, with no TextField decoration, border or internal card.
 * The entire available viewport is editable and long documents scroll with the caret. Focusing a long
 * document keeps its scroll position instead of jumping back to the top.
 */
@Composable
fun EditorTextField(
    value: String,
    onValueChange: (String) -> Unit,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default
) {
    var fieldValue by remember { mutableStateOf(TextFieldValue(value)) }
    // Keep the IME composition and selection intact while the parent echoes typing back.
    LaunchedEffect(value) {
        val synced = fieldValue.withExternalText(value)
        if (synced !== fieldValue) fieldValue = synced
    }

    val scrollState = rememberScrollState()
    var focused by remember { mutableStateOf(false) }
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var viewportHeight by remember { mutableIntStateOf(0) }

    // Gaining focus scrolls the caret into view before a tap can move it, which sent long documents
    // back to the top whenever the caret was still at offset 0. While the field is not focused, keep
    // the caret inside the visible part of the document so focusing it never scrolls.
    LaunchedEffect(focused) {
        if (focused) return@LaunchedEffect
        snapshotFlow { Triple(scrollState.value, viewportHeight, textLayout) }.collect { (scroll, height, layout) ->
            if (layout == null || layout.layoutInput.text.text != fieldValue.text) return@collect
            val offset = layout.getOffsetForPosition(Offset(0f, scroll + height / 4f))
            if (fieldValue.selection != TextRange(offset)) {
                fieldValue = fieldValue.copy(selection = TextRange(offset))
            }
        }
    }

    BasicTextField(
        value = fieldValue,
        onValueChange = { updated ->
            fieldValue = updated
            if (updated.text != value) onValueChange(updated.text)
        },
        modifier = modifier
            .onSizeChanged { viewportHeight = it.height }
            // The field owns no internal scroll, so the scrolled offset is known and can be tracked.
            .verticalScroll(scrollState)
            .onFocusChanged { focused = it.isFocused }
            .dismissInputFocusOnOutsidePress().selectAllOnTripleClick {
                fieldValue = fieldValue.copy(selection = TextRange(0, fieldValue.text.length))
            },
        onTextLayout = { textLayout = it },
        textStyle = textStyle,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = keyboardOptions,
        decorationBox = { innerTextField ->
            Box(Modifier.fillMaxSize()) {
                if (fieldValue.text.isEmpty() && placeholder != null) {
                    Text(
                        placeholder,
                        style = textStyle.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                    )
                }
                innerTextField()
            }
        }
    )
}
