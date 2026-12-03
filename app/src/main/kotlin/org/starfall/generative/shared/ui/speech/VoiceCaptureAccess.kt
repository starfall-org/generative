package org.starfall.generative.shared.ui.speech

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.starfall.generative.R
import org.starfall.generative.shared.model.VoiceRecognitionFailure

@Composable
fun rememberVoiceCaptureAccess(
    active: Boolean,
    onStop: () -> Unit,
    onGranted: () -> Unit,
    onDenied: () -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latestActive by rememberUpdatedState(active)
    val latestStop by rememberUpdatedState(onStop)
    val latestGranted by rememberUpdatedState(onGranted)
    val latestDenied by rememberUpdatedState(onDenied)
    var pending by remember(lifecycle) { mutableStateOf(false) }
    var grantedOnResume by remember(lifecycle) { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (pending && latestActive && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            if (!granted) latestDenied()
            else if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) latestGranted()
            else grantedOnResume = true
        }
        pending = false
    }
    DisposableEffect(active, lifecycle) {
        if (!active) {
            pending = false
            grantedOnResume = false
            latestStop()
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> latestStop()
                Lifecycle.Event.ON_STOP -> {
                    pending = false
                    grantedOnResume = false
                }
                Lifecycle.Event.ON_RESUME -> if (grantedOnResume && latestActive) {
                    grantedOnResume = false
                    latestGranted()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            pending = false
            grantedOnResume = false
            lifecycle.removeObserver(observer)
            latestStop()
        }
    }
    return {
        if (!pending && latestActive && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                latestGranted()
            } else {
                pending = true
                request.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }
}

fun VoiceRecognitionFailure.messageResource(): Int = when (this) {
    VoiceRecognitionFailure.PERMISSION -> R.string.voice_error_permission
    VoiceRecognitionFailure.MICROPHONE -> R.string.voice_error_microphone
    VoiceRecognitionFailure.ENGINE_UNAVAILABLE -> R.string.voice_system_unavailable
    VoiceRecognitionFailure.CONNECTION -> R.string.voice_error_network
    VoiceRecognitionFailure.EMPTY -> R.string.voice_error_empty
    VoiceRecognitionFailure.TOO_LONG -> R.string.voice_error_too_long
    VoiceRecognitionFailure.LANGUAGE -> R.string.voice_error_language
}
