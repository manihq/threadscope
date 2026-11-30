package io.github.manihq.threadscope.collector

import io.github.manihq.threadscope.OverflowPolicy
import io.github.manihq.threadscope.ThreadScopeConfig
import io.github.manihq.threadscope.ThreadScopeInternalApi
import io.github.manihq.threadscope.event.ExecutionEvent
import io.github.manihq.threadscope.spi.CollectorStats
import io.github.manihq.threadscope.spi.EventCollector
import io.github.manihq.threadscope.spi.ThreadScopeClock
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Default [EventCollector]: filtering → sampling → bounded retention → live stream.
 *
 * - **Non-blocking:** [submit] performs a handful of atomic operations and a
 *   `MutableSharedFlow.tryEmit`; it never suspends, locks or waits.
 * - **Bounded:** retention is a fixed-size [EventRing]; the live stream gives each
 *   subscriber a fixed buffer that drops its oldest entries when the subscriber lags.
 * - **Observable:** every drop is counted in [stats].
 */
@ThreadScopeInternalApi
public class BoundedEventCollector(
    initialConfig: ThreadScopeConfig,
    private val clock: ThreadScopeClock,
) : EventCollector {

    @Volatile
    private var config: ThreadScopeConfig = initialConfig

    @Volatile
    private var ring: EventRing = EventRing(initialConfig.eventBufferCapacity)

    private val live = MutableSharedFlow<ExecutionEvent>(
        replay = 0,
        extraBufferCapacity = initialConfig.liveEventBufferCapacity,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private val submitted = AtomicLong()
    private val accepted = AtomicLong()
    private val filtered = AtomicLong()
    private val sampledOut = AtomicLong()
    private val overwritten = AtomicLong()
    private val rejected = AtomicLong()

    @Volatile
    private var closed = false

    override val events: Flow<ExecutionEvent> = live.asSharedFlow()

    override fun submit(event: ExecutionEvent): Boolean {
        if (closed) return false
        submitted.incrementAndGet()
        val cfg = config

        val filter = cfg.eventFilter
        if (filter != null && !safeAccept(filter, event)) {
            filtered.incrementAndGet()
            return false
        }
        if (cfg.samplingEnabled && !TraceSampler.keep(event, cfg.samplingRate)) {
            sampledOut.incrementAndGet()
            return false
        }

        val buffer = ring
        when (cfg.overflowPolicy) {
            OverflowPolicy.DROP_OLDEST -> if (buffer.addOverwriting(event)) overwritten.incrementAndGet()
            OverflowPolicy.DROP_NEWEST -> if (!buffer.addIfSpace(event)) {
                rejected.incrementAndGet()
                return false
            }
        }
        accepted.incrementAndGet()
        live.tryEmit(event) // never suspends: DROP_OLDEST buffer
        return true
    }

    override fun snapshot(): List<ExecutionEvent> {
        val events = ring.snapshot()
        val retention = config.retentionMillis
        if (retention <= 0 || events.isEmpty()) return events
        val cutoff = clock.nanoTime() - retention * 1_000_000
        val firstKept = events.indexOfFirst { it.monotonicNanos >= cutoff }
        return when (firstKept) {
            -1 -> emptyList()
            0 -> events
            else -> events.subList(firstKept, events.size).toList()
        }
    }

    override fun clear() {
        ring.clear()
    }

    override fun stats(): CollectorStats = CollectorStats(
        submitted = submitted.get(),
        accepted = accepted.get(),
        filtered = filtered.get(),
        sampledOut = sampledOut.get(),
        overwritten = overwritten.get(),
        rejected = rejected.get(),
        retained = ring.size,
        capacity = ring.capacity,
    )

    override fun reconfigure(config: ThreadScopeConfig) {
        val old = ring
        if (config.eventBufferCapacity != old.capacity) {
            val resized = EventRing(config.eventBufferCapacity)
            val retained = old.snapshot()
            val keepFrom = maxOf(0, retained.size - resized.capacity)
            for (i in keepFrom until retained.size) resized.addOverwriting(retained[i])
            ring = resized
        }
        this.config = config
    }

    override fun close() {
        closed = true
    }

    private fun safeAccept(filter: io.github.manihq.threadscope.EventFilter, event: ExecutionEvent): Boolean =
        try {
            filter.accept(event)
        } catch (_: Throwable) {
            false
        }
}
