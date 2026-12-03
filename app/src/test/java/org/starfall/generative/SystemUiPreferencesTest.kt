package org.starfall.generative

import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.starfall.generative.features.settings.ui.AppearanceSettingsView
import org.starfall.generative.shared.model.preferences.AppPreferences
import org.starfall.generative.shared.ui.inputs.ProvideAppHaptics
import org.starfall.generative.shared.ui.inputs.hapticClick
import org.starfall.generative.shared.ui.inputs.hapticChange
import org.starfall.generative.shared.ui.layout.SystemBarVisibility
import org.starfall.generative.shared.ui.layout.applySystemBarVisibility
import org.starfall.generative.shared.ui.theme.GenerativeTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi", application = LibraryTestApplication::class)
class SystemUiPreferencesTest {
    @get:Rule val compose = createComposeRule()

    @Suppress("DEPRECATION")
    @Test fun systemBarsCanBeHiddenAndRestoredIndependently() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val window = activity.get().window
            val status = View.SYSTEM_UI_FLAG_FULLSCREEN
            val navigation = View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            for ((hideStatus, hideNavigation) in listOf(
                false to false, true to false, true to true, false to true, false to false
            )) {
                window.applySystemBarVisibility(SystemBarVisibility(hideStatus, hideNavigation))
                val flags = window.decorView.systemUiVisibility
                assertEquals(hideStatus, flags and status != 0)
                assertEquals(hideNavigation, flags and navigation != 0)
            }
        } finally {
            activity.pause().stop().destroy()
        }
    }

    @Test fun appHapticsFollowPreferenceWithoutBlockingActions() {
        var enabled by mutableStateOf(false)
        var clicks = 0
        var toggles = 0
        val feedback = mutableListOf<HapticFeedbackType>()
        val nativeHaptics = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                feedback.add(hapticFeedbackType)
            }
        }
        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides nativeHaptics) {
                ProvideAppHaptics(enabled) {
                    androidx.compose.foundation.layout.Column {
                        Button(onClick = hapticClick { clicks++ }) { Text("Click") }
                        val change = hapticChange<Boolean> { toggles++ }
                        val localFeedback = LocalHapticFeedback.current
                        Button(onClick = { change(true) }) { Text("Toggle") }
                        Button(onClick = {
                            localFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        }) { Text("Long press") }
                    }
                }
            }
        }
        fun interact() {
            compose.onNodeWithText("Click").performClick()
            compose.onNodeWithText("Toggle").performClick()
            compose.onNodeWithText("Long press").performClick()
        }
        interact()
        compose.runOnIdle {
            assertEquals(emptyList<HapticFeedbackType>(), feedback)
            assertEquals(1, clicks)
            assertEquals(1, toggles)
            enabled = true
        }
        interact()
        compose.runOnIdle {
            assertEquals(listOf(HapticFeedbackType.VirtualKey, HapticFeedbackType.VirtualKey,
                HapticFeedbackType.LongPress), feedback)
            assertEquals(2, clicks)
            assertEquals(2, toggles)
            enabled = false
        }
        interact()
        compose.runOnIdle {
            assertEquals(3, feedback.size)
            assertEquals(3, clicks)
            assertEquals(3, toggles)
        }
    }

    @Test fun appearanceSettingsExposeIndependentSystemBarToggles() {
        var preferences by mutableStateOf(AppPreferences())
        compose.setContent {
            GenerativeTheme(themeMode = "LIGHT", amoledMode = false, dynamicColor = false) {
                AppearanceSettingsView(
                    appPreferences = preferences,
                    onThemeChange = {},
                    onAmoledChange = {},
                    onHideStatusBarChange = { preferences = preferences.copy(hideStatusBar = it) },
                    onHideNavigationBarChange = { preferences = preferences.copy(hideNavigationBar = it) }
                )
            }
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Hide status bar"))
        compose.onNode(hasText("Hide status bar") and hasClickAction()).assertIsOff().performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Hide navigation bar"))
        compose.onNode(hasText("Hide navigation bar") and hasClickAction()).assertIsOff().performClick()
        compose.runOnIdle {
            assertEquals(true, preferences.hideStatusBar)
            assertEquals(true, preferences.hideNavigationBar)
        }
        compose.onNode(hasText("Hide navigation bar") and hasClickAction()).assertIsOn().performClick()
        compose.runOnIdle {
            assertEquals(true, preferences.hideStatusBar)
            assertEquals(false, preferences.hideNavigationBar)
        }
    }
}
