package io.github.manihq.threadscope.collector

import io.github.manihq.threadscope.event.ExecutionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TraceSamplerTest {

    @Test
    fun extremesAreExact() {
        assertTrue((1L..1_000L).all { TraceSampler.keepTrace(it, 1.0) })
        assertTrue((1L..1_000L).none { TraceSampler.keepTrace(it, 0.0) })
    }

    @Test
    fun decisionIsDeterministic() {
        for (id in 1L..500L) assertEquals(TraceSampler.keepTrace(id, 0.3), TraceSampler.keepTrace(id, 0.3))
    }

    @Test
    fun rateIsApproximatelyHonouredForSequentialIds() {
        val kept = (1L..100_000L).count { TraceSampler.keepTrace(it, 0.1) }
        assertTrue("kept=$kept", kept in 9_000..11_000)
    }

    @Test
    fun nonTraceEventsAreAlwaysKept() {
        val event = TestEvents.event(rootTraceId = ExecutionEvent.NO_ID)
        assertTrue(TraceSampler.keep(event, 0.0))
        assertFalse(TraceSampler.keep(TestEvents.event(rootTraceId = 42), 0.0))
    }
}
