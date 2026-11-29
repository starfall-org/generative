package org.starfall.generative

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.starfall.generative.features.machines.shared.logic.TerminalConnection
import org.starfall.generative.features.machines.shared.logic.TerminalSessionController
import org.starfall.generative.shared.model.remote.RemoteTerminalSession
import org.starfall.generative.shared.model.remote.RuntimeTerminalEntry
import org.starfall.generative.shared.model.remote.RuntimeTerminalOwner
import org.starfall.generative.shared.model.remote.RuntimeTerminals
import org.starfall.generative.shared.model.remote.TerminalInputMode
import org.starfall.generative.shared.subfeatures.terminal.RemoteTerminalBridge
import org.starfall.generative.shared.subfeatures.terminal.RemoteTerminalSessions

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = LibraryTestApplication::class)
class TerminalSessionControllerTest {
    private val registry = RemoteTerminalSessions

    @Test fun exitedSessionStaysStoppedWhenTheCatalogStillReportsItRunning() = runBlocking {
        val owner = RuntimeTerminalOwner("exit-test", 1)
        val terminal = TestTerminal("shell")
        val backend = object : RuntimeTerminals {
            override suspend fun list() = listOf(RuntimeTerminalEntry(terminal.id, running = true))
            override suspend fun open(id: String?): RemoteTerminalSession {
                assertEquals(terminal.id, id)
                return terminal
            }
            override suspend fun delete(id: String) = error("A shell exit does not delete the session")
        }
        val controller = TerminalSessionController(this, "exit-target", { TerminalConnection.Runtime(owner) { backend } }, ::bridge)
        try {
            registry.syncRuntimeOwners(setOf(owner))
            controller.start()
            withTimeout(5_000) { controller.state.first { !it.connecting && it.rows.singleOrNull()?.attached == true } }

            terminal.exitStatus = 0
            terminal.isOpen = false
            controller.resume()
            withTimeout(5_000) { controller.state.first { it.rows.singleOrNull()?.running == false } }

            controller.refresh()
            val refreshed = withTimeout(5_000) { controller.state.first { !it.connecting } }
            assertFalse(refreshed.rows.single().running)
            assertTrue(terminal.closed)
        } finally {
            controller.dispose()
            terminal.close()
            registry.syncRuntimeOwners(emptySet())
        }
    }

    @Test fun replacingCredentialsDetachesOldViewersAcrossLocations() {
        val original = RuntimeTerminalOwner("profile", 1)
        val replacement = RuntimeTerminalOwner("profile", 2)
        val other = RuntimeTerminalOwner("other", 1)
        val first = TestTerminal("one")
        val second = TestTerminal("two")
        val unaffected = TestTerminal("three")
        val late = TestTerminal("late")
        val lateBridge = bridge()
        try {
            registry.syncRuntimeOwners(setOf(original, other))
            assertTrue(registry.register("first-location", first, bridge(), original))
            assertTrue(registry.register("second-location", second, bridge(), original))
            assertTrue(registry.register("other-location", unaffected, bridge(), other))

            registry.syncRuntimeOwners(setOf(replacement, other))
            assertTrue(first.closed && second.closed)
            assertTrue(registry.slotsFor("first-location").isEmpty())
            assertTrue(registry.slotsFor("second-location").isEmpty())
            assertFalse(unaffected.closed)
            assertFalse(registry.register("first-location", late, lateBridge, original))

            registry.syncRuntimeOwners(setOf(replacement))
            assertTrue(unaffected.closed)
        } finally {
            registry.syncRuntimeOwners(emptySet())
            lateBridge.close()
            late.close()
        }
    }

    private fun bridge() = RemoteTerminalBridge(
        ApplicationProvider.getApplicationContext<Context>(), TerminalInputMode.REMOTE,
    )

    private class TestTerminal(override val id: String) : RemoteTerminalSession {
        override val input = PipedInputStream()
        private val producer = PipedOutputStream(input)
        override val output = ByteArrayOutputStream()
        @Volatile override var isOpen = true
        @Volatile override var exitStatus = -1
        var closed = false
            private set

        override fun resize(columns: Int, rows: Int) = Unit

        override fun close() {
            closed = true
            isOpen = false
            producer.close()
            input.close()
        }
    }
}
