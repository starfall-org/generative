package org.starfall.generative.shared.ui.layout

import androidx.activity.ComponentActivity
import android.graphics.Color
import android.os.Build
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge

/** Applies Chat's edge-to-edge, genuinely transparent system bars to every visible Activity host. */
fun ComponentActivity.enableTransparentSystemBars() {
    // AndroidX owns platform-specific edge-to-edge and display-cutout compatibility.
    enableEdgeToEdge(
        statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        window.isNavigationBarContrastEnforced = false
    }
}

internal data class SystemBarVisibility(
    val hideStatusBar: Boolean,
    val hideNavigationBar: Boolean
)

private val LocalSystemBarVisibility = staticCompositionLocalOf<SystemBarVisibility?> { null }

@Composable
fun ProvideSystemBarVisibility(
    window: Window,
    hideStatusBar: Boolean,
    hideNavigationBar: Boolean,
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(
        LocalSystemBarVisibility provides SystemBarVisibility(hideStatusBar, hideNavigationBar)
    ) {
        ApplySystemBarVisibility(window)
        content()
    }
}

/** Apply once per preference/window change, not on every recompose or transient bar reveal. */
@Composable
internal fun ApplySystemBarVisibility(window: Window?) {
    val visibility = LocalSystemBarVisibility.current
    LaunchedEffect(window, visibility) {
        if (window != null && visibility != null) window.applySystemBarVisibility(visibility)
    }
}

internal fun Window.applySystemBarVisibility(visibility: SystemBarVisibility) {
    val controller = WindowCompat.getInsetsController(this, decorView)
    val status = WindowInsetsCompat.Type.statusBars()
    val navigation = WindowInsetsCompat.Type.navigationBars()
    val hidden = (if (visibility.hideStatusBar) status else 0) or
        (if (visibility.hideNavigationBar) navigation else 0)
    val shown = (status or navigation) and hidden.inv()
    controller.systemBarsBehavior = if (hidden != 0) {
        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    } else {
        WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
    }
    if (shown != 0) controller.show(shown)
    if (hidden != 0) controller.hide(hidden)
}
