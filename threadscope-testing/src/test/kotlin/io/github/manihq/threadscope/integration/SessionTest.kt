package io.github.manihq.threadscope.integration

import io.github.manihq.threadscope.ThreadScope
import io.github.manihq.threadscope.event.EventType
import io.github.manihq.threadscope.event.ExecutionEvent
import io.github.manihq.threadscope.testing.ThreadScopeTesting
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTest {

    @After
    fun tearDown() = ThreadScopeTesting.uninstall()

    @Test
    fun installationAutoStartsSession() {
        ThreadScopeTesting.install()
        assertNotNull(ThreadScope.currentSession)
        assertEquals(EventType.SESSION_STARTED, ThreadScope.snapshot().single().type)
    }

    @Test
    fun noRecordingWithoutSession() {
        ThreadScopeTesting.install { autoStartSession = false }
        ThreadScope.trace("before") { }
        assertTrue(ThreadScope.snapshot().isEmpty())

        val session = ThreadScope.startSession("checkout")
        ThreadScope.trace("during") { }
        val stopped = ThreadScope.stopSession()
        ThreadScope.trace("after") { }

        assertEquals(session, stopped)
        val ops = ThreadScope.snapshot().map { it.type to it.operation }
        assertEquals(
            listOf(
                EventType.SESSION_STARTED to "checkout",
                EventType.TRACE_STARTED to "during",
                EventType.TRACE_COMPLETED to "during",
                EventType.SESSION_STOPPED to "checkout",
            ),
            ops,
        )
        assertTrue(ThreadScope.snapshot().all { it.sessionId == session!!.id })
    }

    @Test
    fun startingANewSessionStopsThePreviousOne() {
        ThreadScopeTesting.install()
        val first = ThreadScope.currentSession!!
        val second = ThreadScope.startSession("second")!!
        assertNotEquals(first.id, second.id)
        val types = ThreadScope.snapshot().map { it.type }
        assertEquals(listOf(EventType.SESSION_STARTED, EventType.SESSION_STOPPED, EventType.SESSION_STARTED), types)
    }

    @Test
    fun disabledInstallationNeverStartsSessions() {
        ThreadScopeTesting.install { enabled = false }
        assertNull(ThreadScope.currentSession)
        assertNull(ThreadScope.startSession())
    }

    @Test
    fun clearEventsKeepsSessionRunning() {
        ThreadScopeTesting.install()
        ThreadScope.trace("x") { }
        ThreadScope.clearEvents()
        assertTrue(ThreadScope.snapshot().isEmpty())
        ThreadScope.trace("y") { }
        assertEquals(2, ThreadScope.snapshot().size)
    }

    @Test
    fun reinstallationReplacesRuntimeAndShutdownStopsRecording() {
        ThreadScopeTesting.install()
        ThreadScope.trace("old") { }
        ThreadScopeTesting.install()
        assertTrue("new runtime starts empty", ThreadScope.snapshot().none { it.operation == "old" })
        ThreadScope.shutdown()
        ThreadScope.trace("ignored") { }
        assertTrue(ThreadScope.snapshot().isEmpty())
    }

    @Test
    fun eventsFlowCollectedBeforeInstallationReceivesLaterEvents() = runBlocking {
        ThreadScope.shutdown()
        val received = CompletableDeferred<ExecutionEvent>()
        val collector = launch(Dispatchers.Default) {
            ThreadScope.events.collect { if (it.operation == "probe") received.complete(it) }
        }
        ThreadScopeTesting.install()
        // The subscription switches to the new runtime asynchronously; probe until it does.
        val event = withTimeout(5_000) {
            while (!received.isCompleted) {
                ThreadScope.trace("probe") { }
                delay(10)
            }
            received.await()
        }
        collector.cancel()
        assertEquals("probe", event.operation)
    }
}
