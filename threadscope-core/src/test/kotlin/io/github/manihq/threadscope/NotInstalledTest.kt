package io.github.manihq.threadscope

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Before installation every API must be a safe, cheap no-op. */
class NotInstalledTest {

    @Test
    fun traceRunsBlockAndRecordsNothing() {
        ThreadScope.shutdown()
        assertFalse(ThreadScope.isInstalled)
        assertEquals(42, ThreadScope.trace("op") { 42 })
        assertTrue(ThreadScope.snapshot().isEmpty())
        assertEquals(0L, ThreadScope.stats().submitted)
    }

    @Test
    fun exceptionsPropagateUnchanged() {
        ThreadScope.shutdown()
        val boom = IllegalStateException("boom")
        try {
            ThreadScope.trace("op") { throw boom }
            fail("expected exception")
        } catch (e: IllegalStateException) {
            assertSame(boom, e)
        }
    }

    @Test
    fun lifecycleCallsAreHarmless() {
        ThreadScope.shutdown()
        assertNull(ThreadScope.startSession("s"))
        assertNull(ThreadScope.stopSession())
        assertFalse(ThreadScope.configure { samplingEnabled = true })
        ThreadScope.clearEvents()
        assertNull(ThreadScope.captureContext())
        assertTrue(ThreadScope.threads.snapshot().threads.isEmpty())
    }

    @Test
    fun wrapReturnsSameRunnableWithoutContext() {
        ThreadScope.shutdown()
        val r = Runnable { }
        assertSame(r, ThreadScope.wrap(r))
    }
}
