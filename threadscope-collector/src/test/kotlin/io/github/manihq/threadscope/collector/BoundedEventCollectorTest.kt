@file:OptIn(ThreadScopeInternalApi::class)

package io.github.manihq.threadscope.collector

import app.cash.turbine.test
import io.github.manihq.threadscope.EventFilter
import io.github.manihq.threadscope.OverflowPolicy
import io.github.manihq.threadscope.ThreadScopeConfig
import io.github.manihq.threadscope.ThreadScopeInternalApi
import io.github.manihq.threadscope.event.EventType
import io.github.manihq.threadscope.spi.ThreadScopeClock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class BoundedEventCollectorTest {

    private class ManualClock(var nanos: Long = 0) : ThreadScopeClock {
        override fun nanoTime(): Long = nanos
        override fun currentTimeMillis(): Long = nanos / 1_000_000
    }

    private fun collector(clock: ThreadScopeClock = ManualClock(), block: ThreadScopeConfig.Builder.() -> Unit = {}) =
        BoundedEventCollector(ThreadScopeConfig.build(block), clock)

    @Test
    fun acceptsAndRetainsEvents() {
        val c = collector()
        repeat(5) { assertTrue(c.submit(TestEvents.event())) }
        assertEquals(5, c.snapshot().size)
        val stats = c.stats()
        assertEquals(5, stats.submitted)
        assertEquals(5, stats.accepted)
        assertEquals(5, stats.retained)
    }

    @Test
    fun filterRejectsEventsAndCountsThem() {
        val c = collector { eventFilter = EventFilter { it.operation != "noise" } }
        c.submit(TestEvents.event(operation = "noise"))
        c.submit(TestEvents.event(operation = "signal"))
        assertEquals(listOf("signal"), c.snapshot().map { it.operation })
        assertEquals(1, c.stats().filtered)
    }

    @Test
    fun throwingFilterDropsEventInsteadOfCrashing() {
        val c = collector { eventFilter = EventFilter { error("boom") } }
        assertFalse(c.submit(TestEvents.event()))
        assertEquals(1, c.stats().filtered)
    }

    @Test
    fun dropOldestOverwritesAndCounts() {
        val c = collector { eventBufferCapacity = 16 }
        repeat(20) { c.submit(TestEvents.event()) }
        assertEquals(16, c.snapshot().size)
        assertEquals(4, c.stats().overwritten)
        assertEquals(20, c.stats().accepted)
    }

    @Test
    fun dropNewestKeepsEarliestAndRejects() {
        val c = collector {
            eventBufferCapacity = 16
            overflowPolicy = OverflowPolicy.DROP_NEWEST
        }
        val events = List(20) { TestEvents.event() }
        events.forEach { c.submit(it) }
        assertEquals(events.take(16).map { it.id }, c.snapshot().map { it.id })
        assertEquals(4, c.stats().rejected)
    }

    @Test
    fun samplingKeepsOrDropsWholeTraces() {
        val c = collector {
            samplingEnabled = true
            samplingRate = 0.5
        }
        for (root in 1L..400L) {
            c.submit(TestEvents.event(rootTraceId = root, type = EventType.TRACE_STARTED))
            c.submit(TestEvents.event(rootTraceId = root, type = EventType.TRACE_COMPLETED))
        }
        val kept = c.snapshot().groupBy { it.rootTraceId }
        assertTrue("every kept trace is complete", kept.values.all { it.size == 2 })
        assertTrue("roughly half kept: ${kept.size}", kept.size in 140..260)
        assertEquals(800 - kept.size * 2L, c.stats().sampledOut)
    }

    @Test
    fun retentionAgeHidesOldEvents() {
        val clock = ManualClock()
        val c = collector(clock) { retentionMillis = 1_000 }
        c.submit(TestEvents.event(monotonicNanos = 0))
        c.submit(TestEvents.event(monotonicNanos = 900_000_000))
        clock.nanos = 1_500_000_000
        assertEquals(listOf(900_000_000L), c.snapshot().map { it.monotonicNanos })
        clock.nanos = 5_000_000_000
        assertTrue(c.snapshot().isEmpty())
    }

    @Test
    fun reconfigureResizesKeepingNewest() {
        val c = collector { eventBufferCapacity = 64 }
        val events = List(50) { TestEvents.event() }
        events.forEach { c.submit(it) }
        c.reconfigure(ThreadScopeConfig.build { eventBufferCapacity = 16 })
        assertEquals(events.takeLast(16).map { it.id }, c.snapshot().map { it.id })
        assertEquals(16, c.stats().capacity)
    }

    @Test
    fun closedCollectorRejectsEverything() {
        val c = collector()
        c.close()
        assertFalse(c.submit(TestEvents.event()))
        assertTrue(c.snapshot().isEmpty())
    }

    @Test
    fun liveStreamDeliversAcceptedEventsOnly() = runTest {
        val c = collector { eventFilter = EventFilter { it.operation == "keep" } }
        c.events.test {
            c.submit(TestEvents.event(operation = "drop"))
            c.submit(TestEvents.event(operation = "keep"))
            assertEquals("keep", awaitItem().operation)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun concurrentSubmissionIsAccountedExactly() {
        val c = collector { eventBufferCapacity = 1_000 }
        val threads = 8
        val perThread = 5_000
        val pool = Executors.newFixedThreadPool(threads)
        val done = CountDownLatch(threads)
        repeat(threads) {
            pool.execute {
                repeat(perThread) { c.submit(TestEvents.event()) }
                done.countDown()
            }
        }
        assertTrue(done.await(30, TimeUnit.SECONDS))
        pool.shutdown()
        val stats = c.stats()
        assertEquals((threads * perThread).toLong(), stats.submitted)
        assertEquals(stats.submitted, stats.accepted)
        assertEquals(stats.accepted - 1_000, stats.overwritten)
        assertTrue(c.snapshot().size <= 1_000)
    }
}
