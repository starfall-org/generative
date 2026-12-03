package org.starfall.generative.integrations.speech

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.starfall.generative.shared.model.VoiceRecognitionFailure
import org.starfall.generative.shared.model.preferences.MAX_VOICE_AUTO_SEND_DELAY_SECONDS
import java.io.ByteArrayOutputStream

private const val SAMPLE_RATE = 16_000
private const val FRAME_SAMPLES = 320
private const val MAX_FRAMES = 50 * 45
private const val MAX_BYTES = MAX_FRAMES * FRAME_SAMPLES * 2
private val MAX_TRAILING_BYTES = ((MAX_VOICE_AUTO_SEND_DELAY_SECONDS * 50).toInt() + 10) * FRAME_SAMPLES * 2
private const val MIN_VOICE_LEVEL = 500L
private const val ATTACK_FRAMES = 2
private const val RELEASE_FRAMES = 7
private const val PRE_ROLL_FRAMES = 12

/** PCM speech with 240 ms of lead-in and a fixed maximum utterance size. Silence never uploads. */
internal class VoiceAudioBuffer {
    private val recent = ArrayDeque<ByteArray>()
    private val accepted = ByteArrayOutputStream()
    private var loudFrames = 0
    private var quietFrames = 0
    private var speaking = false
    var limitReached = false
        private set

    fun accept(samples: ShortArray, count: Int): VoiceRecognitionEvent? {
        if (limitReached) return null
        val frame = ByteArray(count * 2)
        var energy = 0L
        for (i in 0 until count) {
            val sample = samples[i].toInt()
            energy += sample.toLong() * sample
            frame[2 * i] = sample.toByte()
            frame[2 * i + 1] = (sample shr 8).toByte()
        }
        val loud = energy >= count * MIN_VOICE_LEVEL * MIN_VOICE_LEVEL
        loudFrames = if (loud) loudFrames + 1 else 0
        quietFrames = if (loud) 0 else quietFrames + 1
        if (accepted.size() == 0) {
            if (recent.size == PRE_ROLL_FRAMES) recent.removeFirst()
            recent.addLast(frame)
        } else {
            accepted.write(frame)
            // A long spoken turn ends normally at the bound. Allow trailing silence for the configured delay.
            limitReached = (accepted.size() >= MAX_BYTES && loud) ||
                accepted.size() >= MAX_BYTES + MAX_TRAILING_BYTES
        }
        return when {
            !speaking && loudFrames >= ATTACK_FRAMES -> {
                speaking = true
                recent.forEach { accepted.write(it) }
                recent.clear()
                VoiceRecognitionEvent.SpeechStarted
            }
            speaking && quietFrames >= RELEASE_FRAMES -> {
                speaking = false
                VoiceRecognitionEvent.SpeechEnded
            }
            else -> null
        }
    }

    fun wave(): ByteArray? = accepted.takeIf { it.size() > 0 }?.let {
        val pcm = it.toByteArray()
        // Retain 200 ms of trailing silence, not the whole auto-send delay.
        val trimBytes = (quietFrames - 10).coerceAtLeast(0).coerceAtMost(pcm.size / (FRAME_SAMPLES * 2)) * FRAME_SAMPLES * 2
        pcmWave(pcm.copyOf(pcm.size - trimBytes), SAMPLE_RATE)
    }
}

@SuppressLint("MissingPermission")
internal suspend fun captureVoiceWave(
    finish: Deferred<Unit>,
    hasPermission: () -> Boolean,
    emit: (VoiceRecognitionEvent) -> Unit,
): ByteArray? = withContext(Dispatchers.IO) {
    val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT)
    if (min <= 0) throw VoiceRecognitionException(VoiceRecognitionFailure.MICROPHONE)
    val recorder = try {
        AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FRAME_SAMPLES * 2 * 4))
    } catch (_: IllegalArgumentException) {
        throw VoiceRecognitionException(VoiceRecognitionFailure.MICROPHONE)
    }
    try {
        if (recorder.state != AudioRecord.STATE_INITIALIZED) throw VoiceRecognitionException(VoiceRecognitionFailure.MICROPHONE)
        try { recorder.startRecording() } catch (_: IllegalStateException) {
            throw VoiceRecognitionException(VoiceRecognitionFailure.MICROPHONE)
        }
        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            throw VoiceRecognitionException(VoiceRecognitionFailure.MICROPHONE)
        }
        val buffer = VoiceAudioBuffer()
        val samples = ShortArray(FRAME_SAMPLES)
        var filled = 0
        var frames = 0
        while (!finish.isCompleted && !buffer.limitReached) {
            ensureActive()
            if (frames % 10 == 0 && !hasPermission()) {
                throw VoiceRecognitionException(VoiceRecognitionFailure.PERMISSION)
            }
            val count = recorder.read(samples, filled, samples.size - filled, AudioRecord.READ_NON_BLOCKING)
            if (count == 0) {
                delay(10)
                continue
            }
            if (count < 0) throw VoiceRecognitionException(VoiceRecognitionFailure.MICROPHONE)
            filled += count
            if (filled < samples.size) continue
            frames++
            filled = 0
            buffer.accept(samples, samples.size)?.let { event ->
                withContext(Dispatchers.Main.immediate) { emit(event) }
            }
        }
        buffer.wave()
    } finally {
        try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        } finally { recorder.release() }
    }
}
