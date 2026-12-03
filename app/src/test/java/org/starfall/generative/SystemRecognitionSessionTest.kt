package org.starfall.generative

import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.starfall.generative.integrations.speech.SegmentedRecognitionRejected
import org.starfall.generative.integrations.speech.SystemRecognitionSession
import org.starfall.generative.integrations.speech.VoiceRecognitionEvent
import org.starfall.generative.integrations.speech.VoiceRecognitionException
import org.starfall.generative.integrations.speech.systemRecognitionIntent
import org.starfall.generative.shared.model.VoiceRecognitionFailure
import org.starfall.generative.shared.model.VoiceService

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = LibraryTestApplication::class)
class SystemRecognitionSessionTest {
    private fun words(text: String) = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text, "alternative"))
    }

    @Test fun android13RequestsSegmentedModeWithItsRequiredExtra() {
        val intent = systemRecognitionIntent(VoiceService("s", "System", language = "vi"), 1_500, true)
        assertEquals(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
            intent.getStringExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION))
        assertEquals(500L, intent.getLongExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, -1))
        assertEquals("vi", intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        val fallback = systemRecognitionIntent(VoiceService("s", "System"), 1_500, false)
        assertFalse(fallback.hasExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION))
    }

    @Test @Config(sdk = [28])
    fun olderAndroidUsesRegularRecognition() {
        val intent = systemRecognitionIntent(VoiceService("s", "System"), 1_500, true)
        assertFalse(intent.hasExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION))
    }

    @Test fun segmentedCallbacksPublishEachFinalOnceAndIgnoreLateTerminalResults() = runBlocking {
        val events = mutableListOf<VoiceRecognitionEvent>()
        val listener = SystemRecognitionSession(true) { events += it }
        listener.onBeginningOfSpeech()
        listener.onPartialResults(words("fir"))
        listener.onEndOfSpeech()
        listener.onSegmentResults(words("first"))
        listener.onPartialResults(words("sec"))
        listener.onSegmentResults(words("second"))
        assertFalse(listener.result.isCompleted)
        listener.onEndOfSegmentedSession()
        listener.onResults(words("first second"))
        listener.onSegmentResults(words("late"))
        assertEquals("", listener.result.await())
        assertEquals(listOf("first", "second"), events.filterIsInstance<VoiceRecognitionEvent.FinalSegment>().map { it.text })
        assertEquals(2, events.count { it == VoiceRecognitionEvent.SpeechStarted })
    }

    @Test fun ignoredSegmentedHintUsesOrdinaryTerminalResult() = runBlocking {
        val events = mutableListOf<VoiceRecognitionEvent>()
        val listener = SystemRecognitionSession(true) { events += it }
        listener.onBeginningOfSpeech()
        listener.onResults(words("ordinary"))
        assertEquals("ordinary", listener.result.await())
        assertTrue(events.none { it is VoiceRecognitionEvent.FinalSegment })
    }

    @Test fun onlyEarlyClientErrorAllowsFallback() = runBlocking {
        val rejected = SystemRecognitionSession(true) {}
        rejected.onError(SpeechRecognizer.ERROR_CLIENT)
        assertTrue(runCatching { rejected.result.await() }.exceptionOrNull() is SegmentedRecognitionRejected)
        val ready = SystemRecognitionSession(true) {}
        ready.onReadyForSpeech(Bundle())
        ready.onError(SpeechRecognizer.ERROR_CLIENT)
        assertTrue(runCatching { ready.result.await() }.exceptionOrNull() is VoiceRecognitionException)
        val permission = SystemRecognitionSession(true) {}
        permission.onError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
        assertEquals(VoiceRecognitionFailure.PERMISSION,
            (runCatching { permission.result.await() }.exceptionOrNull() as VoiceRecognitionException).failure)
    }

    @Test fun pendingPartialIsNeverPromotedAtSegmentedEnd() = runBlocking {
        val listener = SystemRecognitionSession(true) {}
        listener.onSegmentResults(words("confirmed"))
        listener.onPartialResults(words("unfinished"))
        listener.onEndOfSegmentedSession()
        assertEquals(VoiceRecognitionFailure.EMPTY,
            (runCatching { listener.result.await() }.exceptionOrNull() as VoiceRecognitionException).failure)
    }

    @Test fun segmentFinalAfterNextSpeechStartsDoesNotReportSilence() {
        val events = mutableListOf<VoiceRecognitionEvent>()
        val listener = SystemRecognitionSession(true) { events += it }
        listener.onBeginningOfSpeech()
        listener.onEndOfSpeech()
        listener.onBeginningOfSpeech()
        listener.onSegmentResults(words("previous"))
        assertEquals(VoiceRecognitionEvent.FinalSegment("previous", speechContinues = true), events.last())
        listener.onEndOfSpeech()
        assertEquals(VoiceRecognitionEvent.SpeechEnded, events.last())
    }

    @Test fun closedListenerIgnoresAllSubsequentCallbacks() {
        val events = mutableListOf<VoiceRecognitionEvent>()
        val listener = SystemRecognitionSession(true) { events += it }
        listener.close()
        listener.onBeginningOfSpeech()
        listener.onSegmentResults(words("stale"))
        listener.onEndOfSegmentedSession()
        assertTrue(events.isEmpty())
        assertFalse(listener.result.isCompleted)
    }
}
