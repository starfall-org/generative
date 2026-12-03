package org.starfall.generative.shared.ui.inputs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

private val LocalAppHapticsEnabled = staticCompositionLocalOf<Boolean?> { null }

private object DisabledHaptics : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}

@Composable
fun ProvideAppHaptics(enabled: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAppHapticsEnabled provides enabled) {
        CompositionLocalProvider(LocalHapticFeedback provides appHapticFeedback(), content = content)
    }
}

/** A dialog or popup can have its own Compose owner and native haptic feedback. */
@Composable
internal fun appHapticFeedback(): HapticFeedback =
    if (LocalAppHapticsEnabled.current == false) DisabledHaptics else LocalHapticFeedback.current

/** Feedback follows an accepted action, not raw touches, scrolling or recomposition. */
@Composable
fun hapticClick(onClick: () -> Unit): () -> Unit {
    val feedback = if (LocalAppHapticsEnabled.current == true) LocalHapticFeedback.current else DisabledHaptics
    return remember(feedback, onClick) {
        {
            feedback.performHapticFeedback(HapticFeedbackType.VirtualKey)
            onClick()
        }
    }
}

@Composable
fun <T> hapticChange(onChange: (T) -> Unit): (T) -> Unit {
    val feedback = if (LocalAppHapticsEnabled.current == true) LocalHapticFeedback.current else DisabledHaptics
    return remember(feedback, onChange) {
        { value ->
            feedback.performHapticFeedback(HapticFeedbackType.VirtualKey)
            onChange(value)
        }
    }
}
