package io.github.manihq.threadscope.collector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class EventRingTest {

    @Test
    fun retainsEventsInIdOrderBelowCapacity() {
        val ring = EventRing(16)
        repeat(10) { ring.addOverwriting(TestEvents.event(id = it + 1L)) }
        assertEquals((1L..10L).toList(), ring.snapshot().map { it.id })
        assertEquals(10, ring.size)
    }

    @Test
    fun overwritesOldestWhenFull() {
        val ring = EventRing(16)
        var evictions = 0
        repeat(40) { if (ring.addOverwriting(TestEvents.event(id = it + 1L))) evictions++ }
        assertEquals((25L..40L).toList(), ring.snapshot().map { it.id })
        assertEquals(24, evictions)
        assertEquals(16, ring.size)
    }

    @Test
    fun addIfSpaceRejectsOnceFull() {
        val ring = EventRing(16)
        repeat(16) { assertTrue(ring.addIfSpace(TestEvents.event(id = it + 1L))) }
        assertFalse(ring.addIfSpace(TestEvents.event(id = 99)))
        assertEquals((1L..16L).toList(), ring.snapshot().map { it.id })
    }

    @Test
    fun clearEmptiesAndAllowsReuse() {
        val ring = EventRing(16)
        repeat(20) { ring.addOverwriting(TestEvents.event(id = it + 1L)) }
        ring.clear()
        assertEquals(0, ring.size)
        assertTrue(ring.snapshot().isEmpty())
        ring.addOverwriting(TestEvents.event(id = 100))
        assertEquals(listOf(100L), ring.snapshot().map { it.id })
    }

    @Test
    fun concurrentProducersNeverExceedCapacityOrLoseEventsBelowCapacity() {
        val producers = 8
        val perProducer = 2_000
        val ring = EventRing(producers * perProducer) // large enough: nothing may be lost
        val pool = Executors.newFixedThreadPool(producers)
        val start = CountDownLatch(1)
        val done = CountDownLatch(producers)
        repeat(producers) { p ->
            pool.execute {
                start.await()
                repeat(perProducer) { i -> ring.addOverwriting(TestEvents.event(id = p * 1_000_000L + i + 1)) }
                done.countDown()
            }
        }
        start.countDown()
        assertTrue(done.await(30, TimeUnit.SECONDS))
        pool.shutdown()
        val snapshot = ring.snapshot()
        assertEquals(producers * perProducer, snapshot.size)
        assertEquals(snapshot.size, snapshot.map { it.id }.toSet().size)
    }

    @Test
    fun concurrentProducersWithOverflowStayBounded() {
        val ring = EventRing(64)
        val pool = Executors.newFixedThreadPool(8)
        val done = CountDownLatch(8)
        repeat(8) { p ->
            pool.execute {
                repeat(10_000) { i -> ring.addOverwriting(TestEvents.event(id = p * 1_000_000L + i + 1)) }
                done.countDown()
            }
        }
        assertTrue(done.await(30, TimeUnit.SECONDS))
        pool.shutdown()
        val snapshot = ring.snapshot()
        assertTrue(snapshot.size <= 64)
        assertEquals(snapshot.map { it.id }.sorted(), snapshot.map { it.id })
    }
}
