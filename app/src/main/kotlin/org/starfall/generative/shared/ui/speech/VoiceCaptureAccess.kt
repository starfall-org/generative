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

private enum class MicrophoneRequest { IN_FLIGHT, DISCARDED, GRANTED, DENIED }

@Composable
fun rememberVoiceCaptureAccess(
    active: Boolean,
    onStop: () -> Unit,
    onGranted: () -> Unit,
    onDenied: () -> Unit,
): (prepare: () -> Boolean) -> Unit {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latestActive by rememberUpdatedState(active)
    val latestStop by rememberUpdatedState(onStop)
    val latestGranted by rememberUpdatedState(onGranted)
    val latestDenied by rememberUpdatedState(onDenied)
    var pending by remember(lifecycle) { mutableStateOf<MicrophoneRequest?>(null) }

    fun hasMicrophonePermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun deliverResult() {
        if (!latestActive || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val granted = when (pending) {
            MicrophoneRequest.GRANTED -> hasMicrophonePermission()
            MicrophoneRequest.DENIED -> false
            else -> return
        }
        pending = null
        if (granted) latestGranted() else latestDenied()
    }

    fun discardResult() {
        pending = when (pending) {
            MicrophoneRequest.IN_FLIGHT, MicrophoneRequest.DISCARDED -> MicrophoneRequest.DISCARDED
            else -> null
        }
    }

    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pending = when {
            pending != MicrophoneRequest.IN_FLIGHT || !latestActive -> null
            granted -> MicrophoneRequest.GRANTED
            else -> MicrophoneRequest.DENIED
        }
        deliverResult()
    }
    DisposableEffect(active, lifecycle) {
        if (!active) {
            discardResult()
            latestStop()
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> latestStop()
                // Android's permission UI can stop the activity while a request is in flight.
                Lifecycle.Event.ON_RESUME -> deliverResult()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            discardResult()
            lifecycle.removeObserver(observer)
            latestStop()
        }
    }
    return { prepare ->
        if (pending == null && latestActive && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && prepare()) {
            if (hasMicrophonePermission()) {
                latestGranted()
            } else {
                pending = MicrophoneRequest.IN_FLIGHT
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
