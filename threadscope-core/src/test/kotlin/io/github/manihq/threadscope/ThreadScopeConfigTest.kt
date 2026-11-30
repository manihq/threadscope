package io.github.manihq.threadscope

import io.github.manihq.threadscope.event.EventType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ThreadScopeConfigTest {

    @Test
    fun defaultsAreConservative() {
        val c = ThreadScopeConfig.DEFAULT
        assertTrue(c.enabled)
        assertFalse(c.captureStackTraces)
        assertFalse(c.samplingEnabled)
        assertEquals(5_000, c.eventBufferCapacity)
        assertEquals(OverflowPolicy.DROP_OLDEST, c.overflowPolicy)
    }

    @Test
    fun toBuilderRoundTrips() {
        val c = ThreadScopeConfig.build {
            enabled = false
            samplingEnabled = true
            samplingRate = 0.25
            eventBufferCapacity = 128
            retentionMillis = 10_000
            overflowPolicy = OverflowPolicy.DROP_NEWEST
        }
        val copy = c.toBuilder().build()
        assertEquals(c.toString(), copy.toString())
    }

    @Test
    fun invalidValuesAreRejected() {
        expectInvalid { samplingRate = 1.5 }
        expectInvalid { eventBufferCapacity = 1 }
        expectInvalid { threadSamplingIntervalMs = 1 }
        expectInvalid { retentionMillis = -1 }
        expectInvalid { maxStackTraceDepth = 0 }
    }

    @Test
    fun eventTypeCategories() {
        assertTrue(EventType.THREAD_TRANSITION.isThreadEvent)
        assertTrue(EventType.THREAD_FIRST_SEEN.isThreadEvent)
        assertFalse(EventType.TRACE_STARTED.isThreadEvent)
        assertTrue(EventType.TRACE_FAILED.isTraceEvent)
        assertFalse(EventType.SESSION_STARTED.isTraceEvent)
    }

    private fun expectInvalid(block: ThreadScopeConfig.Builder.() -> Unit) {
        try {
            ThreadScopeConfig.build(block)
            fail("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
    }
}
