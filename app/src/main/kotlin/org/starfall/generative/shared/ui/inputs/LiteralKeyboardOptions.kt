package org.starfall.generative.shared.ui.inputs

import android.text.InputType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType

internal val LiteralKeyboardOptions = KeyboardOptions(
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Text
)

internal val UrlKeyboardOptions = LiteralKeyboardOptions.copy(keyboardType = KeyboardType.Uri)

@OptIn(ExperimentalComposeUiApi::class)
private val literalInput = PlatformTextInputInterceptor { request, next ->
    next.startInputMethod { editorInfo ->
        val connection = request.createInputConnection(editorInfo)
        if (editorInfo.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT) {
            editorInfo.inputType = editorInfo.inputType or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        connection
    }
}

/**
 * Ask the IME for literal input using Android flags while keeping the normal text or URI type.
 * Never set IME_FLAG_NO_PERSONALIZED_LEARNING here: Gboard treats it as Incognito mode and hides its clipboard.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun WithLiteralInputPolicy(
    keyboardOptions: KeyboardOptions,
    content: @Composable () -> Unit
) {
    when {
        keyboardOptions.capitalization == KeyboardCapitalization.None && keyboardOptions.autoCorrectEnabled == false ->
            InterceptPlatformTextInput(literalInput, content)
        else -> content()
    }
}
