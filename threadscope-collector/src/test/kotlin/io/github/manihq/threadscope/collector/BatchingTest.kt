package io.github.manihq.threadscope.collector

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class BatchingTest {

    @Test
    fun splitsBySize() = runTest {
        val events = List(10) { TestEvents.event() }
        val batches = events.asFlow().batched(maxSize = 4, maxLatencyMillis = 60_000).toList()
        assertEquals(listOf(4, 4, 2), batches.map { it.size })
        assertEquals(events.map { it.id }, batches.flatten().map { it.id })
    }

    @Test
    fun flushesPartialBatchAfterLatency() = runTest {
        val upstream = flow {
            emit(TestEvents.event())
            emit(TestEvents.event())
            delay(300) // longer than maxLatency: the first two must be flushed on their own
            emit(TestEvents.event())
        }
        val batches = upstream.batched(maxSize = 100, maxLatencyMillis = 100).toList()
        assertEquals(listOf(2, 1), batches.map { it.size })
    }

    @Test
    fun emptyUpstreamProducesNoBatches() = runTest {
        val batches = emptyList<io.github.manihq.threadscope.event.ExecutionEvent>().asFlow()
            .batched(maxSize = 4, maxLatencyMillis = 100).toList()
        assertEquals(0, batches.size)
    }
}
