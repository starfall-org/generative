package org.starfall.generative

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.starfall.generative.features.home.chat.logic.service.ConversationWriteBarrier

class ConversationWriteBarrierTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun cancelledWriteReleasesAdmissionEvenBeforeItsBodyStarts() = runTest {
        val writerScope = CoroutineScope(coroutineContext + Job())
        val barrier = ConversationWriteBarrier(writerScope) {}
        var started = false
        assertTrue(barrier.writeConversation { started = true })
        assertEquals(1, barrier.pendingConversationWrites)

        writerScope.cancel()
        runCurrent()

        assertFalse(started)
        assertEquals(0, barrier.pendingConversationWrites)
        assertFalse(barrier.writeConversation(beforeLaunch = { started = true }) { })
        assertFalse(started)
        var drained = false
        barrier.beginRestore { drained = true }
        assertTrue(drained)
        barrier.endRestore()
    }
}
