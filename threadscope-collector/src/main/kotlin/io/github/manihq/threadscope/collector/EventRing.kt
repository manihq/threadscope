package io.github.manihq.threadscope.collector

import io.github.manihq.threadscope.event.ExecutionEvent
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReferenceArray

/**
 * Fixed-capacity, lock-free multi-producer ring buffer.
 *
 * Writers claim a sequence number with a single `getAndIncrement` and store the event in
 * slot `sequence % capacity` with a single atomic write — no locks, no CAS loops, no
 * allocation. Readers take a best-effort snapshot and sort it by event id.
 *
 * Trade-off (documented in PERFORMANCE.md): when the buffer wraps while two writers race
 * for the same slot, the slower writer may overwrite the newer event. That can only happen
 * when the buffer is already full and evicting, so some event must be lost anyway; the
 * buffer never exceeds [capacity] and never blocks a producer.
 */
internal class EventRing(val capacity: Int) {
    private val slots = AtomicReferenceArray<ExecutionEvent?>(capacity)
    private val head = AtomicLong(0)

    @Volatile
    private var base = 0L

    /** Number of sequence numbers claimed since the last [clear]. */
    val written: Long get() = head.get() - base

    /** Number of events currently retained. */
    val size: Int get() = minOf(written, capacity.toLong()).toInt()

    /** Stores [event], evicting the oldest one when full. Returns `true` if an event was evicted. */
    fun addOverwriting(event: ExecutionEvent): Boolean {
        val sequence = head.getAndIncrement()
        slots.set((sequence % capacity).toInt(), event)
        return sequence - base >= capacity
    }

    /**
     * Stores [event] only if there is room. Returns `false` when full. Under heavy contention
     * the capacity check is approximate by at most the number of concurrent writers; those
     * extra events evict the oldest slots instead of growing the buffer.
     */
    fun addIfSpace(event: ExecutionEvent): Boolean {
        if (head.get() - base >= capacity) return false
        addOverwriting(event)
        return true
    }

    /** Retained events in id order, oldest first. */
    fun snapshot(): List<ExecutionEvent> {
        val end = head.get()
        val start = maxOf(base, end - capacity)
        val count = (end - start).toInt()
        if (count <= 0) return emptyList()
        val out = ArrayList<ExecutionEvent>(count)
        var seq = start
        while (seq < end) {
            slots.get((seq % capacity).toInt())?.let(out::add)
            seq++
        }
        out.sortWith(ID_ORDER)
        return out
    }

    fun clear() {
        base = head.get()
        for (i in 0 until capacity) slots.set(i, null)
    }

    private companion object {
        val ID_ORDER = Comparator<ExecutionEvent> { a, b -> a.id.compareTo(b.id) }
    }
}
