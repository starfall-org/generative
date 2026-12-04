package org.starfall.generative

import android.Manifest
import android.app.Application
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.starfall.generative.shared.ui.speech.rememberVoiceCaptureAccess

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = LibraryTestApplication::class)
class VoiceCaptureAccessTest {
    @get:Rule val compose = createComposeRule()

    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }
    private val registry = PermissionRegistry()
    private val app get() = shadowOf(ApplicationProvider.getApplicationContext<Application>())
    private var active by mutableStateOf(true)
    private var granted = 0
    private var denied = 0
    private var stopped = 0
    private var prepared = 0

    @Test
    fun grantWhileActivityIsStoppedStartsCaptureOnceAfterResume() {
        requestMicrophone()
        compose.runOnIdle {
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            assertEquals(1, stopped)
            app.grantPermissions(Manifest.permission.RECORD_AUDIO)
            registry.respond(true)

            owner.lifecycle.currentState = Lifecycle.State.STARTED
            assertEquals(0, granted)
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            assertEquals(1, granted)
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            assertEquals(1, granted)
            assertEquals(0, denied)
        }
    }

    @Test
    fun temporaryGrantRevokedBeforeResumeDoesNotOpenMicrophone() {
        requestMicrophone()
        compose.runOnIdle {
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            app.grantPermissions(Manifest.permission.RECORD_AUDIO)
            registry.respond(true)
            app.denyPermissions(Manifest.permission.RECORD_AUDIO)
            assertEquals(0, denied)

            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            assertEquals(0, granted)
            assertEquals(1, denied)
        }
    }

    @Test
    fun resultIsDiscardedWhenLeavingTheVoiceScreenDuringThePrompt() {
        requestMicrophone()
        compose.runOnIdle { active = false }
        compose.waitForIdle()
        compose.runOnIdle { active = true }
        compose.onNodeWithText("Start capture").performClick()
        compose.runOnIdle {
            assertEquals(1, registry.launches)
            app.grantPermissions(Manifest.permission.RECORD_AUDIO)
            registry.respond(true)
            assertEquals(0, granted)
            assertEquals(0, denied)
        }
        compose.onNodeWithText("Start capture").performClick()
        compose.runOnIdle { assertEquals(1, granted) }
    }

    @Test
    fun repeatedTapCannotReplacePendingCaptureAndDenialAllowsRetry() {
        requestMicrophone()
        compose.onNodeWithText("Start capture").performClick()
        compose.runOnIdle {
            assertEquals(1, registry.launches)
            assertEquals(1, prepared)
            registry.respond(false)
            assertEquals(1, denied)
        }

        compose.onNodeWithText("Start capture").performClick()
        compose.runOnIdle {
            assertEquals(2, registry.launches)
            assertEquals(2, prepared)
            app.grantPermissions(Manifest.permission.RECORD_AUDIO)
            registry.respond(true)
            assertEquals(1, granted)
        }
    }

    private fun requestMicrophone() {
        compose.runOnUiThread {
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            app.denyPermissions(Manifest.permission.RECORD_AUDIO)
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides registry,
                LocalLifecycleOwner provides owner
            ) {
                val request = rememberVoiceCaptureAccess(
                    active = active,
                    onStop = { stopped++ },
                    onGranted = { granted++ },
                    onDenied = { denied++ }
                )
                Button(onClick = {
                    request {
                        prepared++
                        true
                    }
                }) { Text("Start capture") }
            }
        }
        compose.onNodeWithText("Start capture").performClick()
        compose.runOnIdle {
            assertEquals(1, registry.launches)
            assertEquals(0, granted)
        }
    }

    private class PermissionRegistry : ActivityResultRegistry(), ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry get() = this
        var launches = 0
            private set
        private var requestCode = 0

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?
        ) {
            assertEquals(Manifest.permission.RECORD_AUDIO, input)
            this.requestCode = requestCode
            launches++
        }

        fun respond(granted: Boolean) = dispatchResult(requestCode, granted)
    }
}
