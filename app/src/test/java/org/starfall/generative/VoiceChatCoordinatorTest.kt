package org.starfall.generative

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.starfall.generative.features.home.chat.logic.VoiceChatCoordinator
import org.starfall.generative.features.home.chat.model.VoiceChatPhase
import org.starfall.generative.features.home.chat.model.VoiceChatProblem
import org.starfall.generative.features.home.chat.model.VoiceChatReply
import org.starfall.generative.features.home.chat.model.VoiceChatRuntime
import org.starfall.generative.features.home.chat.ui.input.showVoiceAction
import org.starfall.generative.integrations.speech.VoiceRecognitionEvent
import org.starfall.generative.integrations.speech.VoiceRecognitionException
import org.starfall.generative.integrations.speech.VoiceRecognitionEvent.FinalSegment
import org.starfall.generative.integrations.speech.VoiceRecognitionEvent.Partial
import org.starfall.generative.integrations.speech.VoiceRecognitionEvent.SpeechEnded
import org.starfall.generative.integrations.speech.VoiceRecognitionEvent.SpeechStarted
import org.starfall.generative.shared.model.VoiceRecognitionFailure

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceChatCoordinatorTest {
    private class Segment(
        val finish: Deferred<Unit>,
        val emit: (VoiceRecognitionEvent) -> Unit,
        val result: CompletableDeferred<String>,
    )

    private class Recognizer {
        val segments = mutableListOf<Segment>()
        suspend fun capture(finish: Deferred<Unit>, emit: (VoiceRecognitionEvent) -> Unit): String {
            val result = CompletableDeferred<String>()
            segments += Segment(finish, emit, result)
            return result.await()
        }
        val latest get() = segments.last()
    }

    @Test fun systemSegmentsMergeAndRestartTheSilenceWindowWithoutSendingPartials() = runTest {
        val coordinator = VoiceChatCoordinator(backgroundScope)
        val recognizer = Recognizer()
        val sent = mutableListOf<String>()
        var runtime = VoiceChatRuntime("local", "chat", ready = true, busy = false)
        coordinator.start(true, 1_500, recognizer::capture, { runtime }, {
            sent += it
            runtime = runtime.copy(busy = true)
            true
        }, {})
        runCurrent()
        val first = recognizer.latest
        first.emit(SpeechStarted)
        first.emit(Partial("fir"))
        first.emit(SpeechEnded)
        runCurrent()
        advanceTimeBy(200)
        first.result.complete("first")
        runCurrent()
        assertEquals(2, recognizer.segments.size)
        advanceTimeBy(900)
        val second = recognizer.latest
        second.emit(SpeechStarted)
        second.emit(Partial("sec"))
        runCurrent()
        advanceTimeBy(700)
        assertTrue(sent.isEmpty())
        assertFalse(second.finish.isCompleted)
        second.emit(SpeechEnded)
        runCurrent()
        advanceTimeBy(1_499)
        assertFalse(second.finish.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(second.finish.isCompleted)
        assertTrue(sent.isEmpty())
        second.result.complete("second")
        runCurrent()
        assertEquals(listOf("first second"), sent)
        coordinator.exit()
    }

    @Test fun segmentedSessionKeepsListeningAndWaitsForTerminalCallback() = runTest {
        val coordinator = VoiceChatCoordinator(backgroundScope)
        val recognizer = Recognizer()
        val sent = mutableListOf<String>()
        var runtime = VoiceChatRuntime("local", "chat", ready = true, busy = false)
        coordinator.start(true, 1_500, recognizer::capture, { runtime }, {
            sent += it
            runtime = runtime.copy(busy = true)
            true
        }, {})
        runCurrent()
        val session = recognizer.latest
        session.emit(SpeechStarted)
        session.emit(Partial("fir"))
        session.emit(SpeechEnded)
        session.emit(FinalSegment("first"))
        runCurrent()
        assertEquals("first", coordinator.state.value?.transcript)
        advanceTimeBy(1_000)
        session.emit(SpeechStarted)
        session.emit(Partial("sec"))
        runCurrent()
        advanceTimeBy(700)
        assertFalse(session.finish.isCompleted)
        session.emit(SpeechEnded)
        session.emit(FinalSegment("second"))
        runCurrent()
        advanceTimeBy(1_500)
        runCurrent()
        assertTrue(session.finish.isCompleted)
        assertTrue(sent.isEmpty())
        assertEquals(1, recognizer.segments.size)
        session.result.complete("")
        runCurrent()
        assertEquals(listOf("first second"), sent)
        coordinator.exit()
    }

    @Test fun segmentedFinalWithoutSpeechCallbacksRestartsSilence() = runTest {
        val coordinator = VoiceChatCoordinator(backgroundScope)
        val recognizer = Recognizer()
        var runtime = VoiceChatRuntime("local", "chat", ready = true, busy = false)
        val sent = mutableListOf<String>()
        coordinator.start(true, 500, recognizer::capture, { runtime }, {
            sent += it
            runtime = runtime.copy(busy = true)
            true
        }, {})
        runCurrent()
        val session = recognizer.latest
        session.emit(FinalSegment("first"))
        runCurrent()
        advanceTimeBy(400)
        session.emit(FinalSegment("second"))
        runCurrent()
        advanceTimeBy(499)
        runCurrent()
        assertFalse(session.finish.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(session.finish.isCompleted)
        assertTrue(sent.isEmpty())
        session.result.complete("")
        runCurrent()
        assertEquals(listOf("first second"), sent)
        coordinator.exit()
    }

    @Test fun lateSegmentFinalDoesNotStopOngoingSpeech() = runTest {
        val coordinator = VoiceChatCoordinator(backgroundScope)
        val recognizer = Recognizer()
        val runtime = VoiceChatRuntime("local", "chat", ready = true, busy = false)
        val sent = mutableListOf<String>()
        coordinator.start(true, 500, recognizer::capture, { runtime }, { sent += it; true }, {})
        runCurrent()
        val session = recognizer.latest
        session.emit(SpeechStarted)
        session.emit(SpeechEnded)
        session.emit(SpeechStarted)
        session.emit(FinalSegment("first", speechContinues = true))
        runCurrent()
        advanceTimeBy(2_000)
        assertFalse(session.finish.isCompleted)
        assertTrue(sent.isEmpty())
        assertEquals(VoiceChatPhase.LISTENING, coordinator.state.value?.phase)
        coordinator.exit()
    }

    @Test fun segmentedFailureRetainsFinalsAndDoesNotSendPartial() = runTest {
        val coordinator = VoiceChatCoordinator(backgroundScope)
        val recognizer = Recognizer()
        var runtime = VoiceChatRuntime("local", "chat", ready = true, busy = false)
        val sent = mutableListOf<String>()
        coordinator.start(true, 500, recognizer::capture, { runtime }, {
            sent += it
            runtime = runtime.copy(busy = true)
            true
        }, {})
        runCurrent()
        recognizer.latest.emit(FinalSegment("confirmed"))
        recognizer.latest.emit(SpeechStarted)
        recognizer.latest.emit(Partial("unfinished"))
        recognizer.latest.result.completeExceptionally(
            VoiceRecognitionException(VoiceRecognitionFailure.CONNECTION, transient = true))
        runCurrent()
        assertEquals(VoiceChatPhase.ERROR, coordinator.state.value?.phase)
        assertEquals("confirmed", coordinator.state.value?.transcript)
        assertTrue(sent.isEmpty())
        coordinator.retry()
        runCurrent()
        recognizer.latest.emit(FinalSegment("replacement"))
        runCurrent()
        advanceTimeBy(500)
        runCurrent()
        recognizer.latest.result.complete("")
        runCurrent()
        assertEquals(listOf("confirmed replacement"), sent)
        coordinator.exit()
    }

    @Test fun earlyNativeEndContinuesWithOrdinaryResultWithoutDuplicatingFinals() = runTest {
        val coordinator = VoiceChatCoordinator(backgroundScope)
        val recognizer = Recognizer()
        var runtime = VoiceChatRuntime("local", "chat", ready = true, busy = false)
        val sent = mutableListOf<String>()
        coordinator.start(true, 500, recognizer::capture, { runtime }, {
            sent += it
            runtime = runtime.copy(busy = true)
            true
        }, {})
        runCurrent()
        recognizer.latest.emit(FinalSegment("first"))
        recognizer.latest.result.complete("")
        runCurrent()
        assertEquals(2, recognizer.segments.size)
        recognizer.latest.emit(SpeechStarted)
        recognizer.latest.emit(SpeechEnded)
        runCurrent()
        advanceTimeBy(500)
        runCurrent()
        recognizer.latest.result.complete("second")
        runCurrent()
        assertEquals(listOf("first second"), sent)
        coordinator.exit()
    }

    @Test fun providerWaitsForFinalAndNextTurnWaitsForOwnedReplyAndPlayback() = runTest {
        val coordinator = VoiceChatCoordinator(backgroundScope)
        val recognizer = Recognizer()
        val played = CompletableDeferred<Unit>()
        val sent = mutableListOf<String>()
        var runtime = VoiceChatRuntime("remote", null, ready = true, busy = false)
        coordinator.start(false, 500, recognizer::capture, { runtime }, {
            sent += it
            runtime = runtime.copy(busy = true)
            true
        }, { played.await() })
        runCurrent()
        recognizer.latest.emit(SpeechStarted)
        recognizer.latest.emit(SpeechEnded)
        runCurrent()
        advanceTimeBy(500)
        runCurrent()
        assertTrue(recognizer.latest.finish.isCompleted)
        assertTrue(sent.isEmpty())
        recognizer.latest.result.complete("hello")
        runCurrent()
        assertEquals(listOf("hello"), sent)
        runtime = runtime.copy(conversationId = "new", busy = false, reply = VoiceChatReply("reply", "Hi"))
        advanceTimeBy(160)
        runCurrent()
        assertEquals(VoiceChatPhase.PLAYING, coordinator.state.value?.phase)
        assertEquals(1, recognizer.segments.size)
        played.complete(Unit)
        runCurrent()
        assertEquals(2, recognizer.segments.size)
        coordinator.exit()
    }

    @Test fun firstTurnCannotAdoptAnotherConversationAfterSelectionChanges() = runTest {
        val coordinator = VoiceChatCoordinator(backgroundScope)
        val recognizer = Recognizer()
        var runtime = VoiceChatRuntime("remote", null, ready = true, busy = false)
        var sent = 0
        var played = 0
        coordinator.start(false, 500, recognizer::capture, { runtime }, {
            sent++
            runtime = runtime.copy(busy = true)
            true
        }, { played++ })
        runCurrent()
        recognizer.latest.result.complete("first")
        runCurrent()
        assertEquals(1, sent)
        // A different selection can appear before the next polling interval.
        runtime = runtime.copy(conversationId = "other", selectionRevision = 1L,
            busy = false, reply = VoiceChatReply("unrelated", "Wrong conversation"))
        advanceTimeBy(160)
        runCurrent()
        assertNull(coordinator.state.value)
        assertEquals(0, played)
        assertEquals(1, recognizer.segments.size)
    }

    @Test fun selectingAwayAndBackBetweenPollsStillInvalidatesPendingVoice() = runTest {
        val coordinator = VoiceChatCoordinator(backgroundScope)
        val recognizer = Recognizer()
        var runtime = VoiceChatRuntime("local", "chat", ready = true, busy = false)
        var sent = 0
        coordinator.start(false, 500, recognizer::capture, { runtime }, { sent++; true }, {})
        runCurrent()
        runtime = runtime.copy(selectionRevision = 2L)
        recognizer.latest.result.complete("stale")
        runCurrent()
        assertEquals(0, sent)
        assertNull(coordinator.state.value)
    }

    @Test fun rejectedSubmissionRequiresExplicitRetryAndOldEventsCannotReachAnotherChat() = runTest {
        val coordinator = VoiceChatCoordinator(backgroundScope)
        val recognizer = Recognizer()
        val sent = mutableListOf<String>()
        var runtime = VoiceChatRuntime("local", "chat", ready = true, busy = false)
        coordinator.start(false, 500, recognizer::capture, { runtime }, { sent += it; false }, {})
        runCurrent()
        val first = recognizer.latest
        first.result.complete("keep this")
        runCurrent()
        assertEquals(listOf("keep this"), sent)
        assertEquals(VoiceChatProblem.SEND, coordinator.state.value?.problem)
        assertEquals("keep this", coordinator.state.value?.transcript)
        advanceTimeBy(5_000)
        assertEquals(1, sent.size)
        runtime = runtime.copy(conversationId = "other")
        coordinator.retry()
        runCurrent()
        first.emit(SpeechEnded)
        advanceTimeBy(1_000)
        assertEquals(1, sent.size)
        assertNull(coordinator.state.value)
    }

    @Test fun emptyResultAndExitNeverSubmit() = runTest {
        val coordinator = VoiceChatCoordinator(backgroundScope)
        val recognizer = Recognizer()
        val sent = mutableListOf<String>()
        val runtime = VoiceChatRuntime("local", "chat", ready = true, busy = false)
        coordinator.start(false, 500, recognizer::capture, { runtime }, { sent += it; true }, {})
        runCurrent()
        recognizer.latest.result.complete("")
        runCurrent()
        assertEquals(VoiceRecognitionFailure.EMPTY, coordinator.state.value?.failure)
        coordinator.retry()
        runCurrent()
        val pending = recognizer.latest
        pending.emit(SpeechStarted)
        pending.emit(SpeechEnded)
        coordinator.exit()
        pending.result.complete("stale")
        advanceTimeBy(1_000)
        assertTrue(sent.isEmpty())
        assertNull(coordinator.state.value)
    }

    @Test fun systemIdleSegmentsKeepListeningWithoutSendingOrRequiringRetry() = runTest {
        val coordinator = VoiceChatCoordinator(backgroundScope)
        val recognizer = Recognizer()
        val sent = mutableListOf<String>()
        val runtime = VoiceChatRuntime("local", "chat", ready = true, busy = false)
        coordinator.start(true, 500, recognizer::capture, { runtime }, { sent += it; true }, {})
        runCurrent()
        repeat(12) {
            recognizer.latest.result.complete("")
            runCurrent()
            advanceTimeBy(250)
            runCurrent()
            assertEquals(VoiceChatPhase.LISTENING, coordinator.state.value?.phase)
        }
        assertEquals(13, recognizer.segments.size)
        assertTrue(sent.isEmpty())
        coordinator.exit()
    }

    @Test fun retryPreservesConfirmedSegmentsWithoutSendingFailedPartials() = runTest {
        val coordinator = VoiceChatCoordinator(backgroundScope)
        val recognizer = Recognizer()
        val sent = mutableListOf<String>()
        var runtime = VoiceChatRuntime("local", "chat", ready = true, busy = false)
        coordinator.start(true, 500, recognizer::capture, { runtime }, {
            sent += it
            runtime = runtime.copy(busy = true)
            true
        }, {})
        runCurrent()
        recognizer.latest.result.complete("confirmed")
        runCurrent()
        recognizer.latest.emit(SpeechStarted)
        recognizer.latest.emit(Partial("unconfirmed"))
        recognizer.latest.result.completeExceptionally(VoiceRecognitionException(VoiceRecognitionFailure.CONNECTION))
        runCurrent()
        assertEquals(VoiceChatPhase.ERROR, coordinator.state.value?.phase)
        assertEquals("confirmed", coordinator.state.value?.transcript)
        advanceTimeBy(1_000)
        assertTrue(sent.isEmpty())
        coordinator.retry()
        runCurrent()
        assertEquals("confirmed", coordinator.state.value?.transcript)
        recognizer.latest.result.complete("")
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(sent.isEmpty())
        recognizer.latest.emit(SpeechStarted)
        recognizer.latest.emit(SpeechEnded)
        runCurrent()
        advanceTimeBy(500)
        runCurrent()
        recognizer.latest.result.complete("replacement")
        runCurrent()
        assertEquals(listOf("confirmed replacement"), sent)
        coordinator.exit()
    }

    @Test fun emptySpeechResultDoesNotDiscardPreviouslyConfirmedWords() = runTest {
        val coordinator = VoiceChatCoordinator(backgroundScope)
        val recognizer = Recognizer()
        val sent = mutableListOf<String>()
        val runtime = VoiceChatRuntime("local", "chat", ready = true, busy = false)
        coordinator.start(true, 500, recognizer::capture, { runtime }, { sent += it; true }, {})
        runCurrent()
        recognizer.latest.result.complete("confirmed")
        runCurrent()
        recognizer.latest.emit(SpeechStarted)
        recognizer.latest.emit(SpeechEnded)
        recognizer.latest.result.complete("")
        runCurrent()
        assertEquals(VoiceRecognitionFailure.EMPTY, coordinator.state.value?.failure)
        assertEquals("confirmed", coordinator.state.value?.transcript)
        assertTrue(sent.isEmpty())
        coordinator.exit()
    }

    @Test fun runtimeCanFinishAfterFiveMinutesAndPlaybackFailurePausesVoice() = runTest {
        val coordinator = VoiceChatCoordinator(backgroundScope)
        val recognizer = Recognizer()
        var runtime = VoiceChatRuntime("remote", "chat", ready = true, busy = false)
        var played = 0
        coordinator.start(false, 500, recognizer::capture, { runtime }, {
            runtime = runtime.copy(ready = false, busy = true)
            true
        }, {
            played++
            error("Playback failure")
        })
        runCurrent()
        recognizer.latest.result.complete("hello")
        runCurrent()
        advanceTimeBy(7 * 60_000L)
        runCurrent()
        assertEquals(VoiceChatPhase.REPLY, coordinator.state.value?.phase)
        assertEquals(1, recognizer.segments.size)
        runtime = runtime.copy(ready = true, busy = false, reply = VoiceChatReply("reply", "response"))
        advanceTimeBy(160)
        runCurrent()
        assertEquals(1, played)
        assertEquals(VoiceChatProblem.PLAYBACK, coordinator.state.value?.problem)
        coordinator.retry()
        runCurrent()
        assertEquals(2, recognizer.segments.size)
        coordinator.exit()
    }

    @Test fun composerActionIsOnlyAvailableInAnEmptyCompatibleChat() {
        fun visible(enabled: Boolean = true, send: Boolean = false, edit: Boolean = false,
                    media: Boolean = false, importing: Boolean = false, submitting: Boolean = false,
                    generating: Boolean = false) =
            showVoiceAction(enabled, send, edit, media, importing, submitting, generating)
        assertTrue(visible())
        assertFalse(visible(enabled = false))
        assertFalse(visible(send = true))
        assertFalse(visible(edit = true))
        assertFalse(visible(media = true))
        assertFalse(visible(importing = true))
        assertFalse(visible(submitting = true))
        assertFalse(visible(generating = true))
    }
}
