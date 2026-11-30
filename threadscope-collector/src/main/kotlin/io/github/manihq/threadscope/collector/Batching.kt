package io.github.manihq.threadscope.collector

import io.github.manihq.threadscope.event.ExecutionEvent
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch

/**
 * Groups events into batches of at most [maxSize], emitting a partial batch every
 * [maxLatencyMillis] so that slow periods still flush. Remaining events are flushed when
 * the upstream completes.
 *
 * Intended for exporters (files, network) that prefer fewer, larger writes:
 * ```
 * ThreadScope.events.batched(maxSize = 200, maxLatencyMillis = 1_000).collect { batch -> upload(batch) }
 * ```
 * Uses only stable kotlinx.coroutines APIs and honours virtual time in tests.
 */
public fun Flow<ExecutionEvent>.batched(maxSize: Int, maxLatencyMillis: Long): Flow<List<ExecutionEvent>> {
    require(maxSize > 0) { "maxSize must be > 0, was $maxSize" }
    require(maxLatencyMillis > 0) { "maxLatencyMillis must be > 0, was $maxLatencyMillis" }
    val upstream = this
    return channelFlow {
        // Events and timer ticks share one channel, so ordering is preserved and no
        // element can be lost to a timeout cancellation.
        val inbox = Channel<Any>(capacity = maxSize)
        val producer = launch {
            try {
                upstream.collect { inbox.send(it) }
            } finally {
                inbox.close()
            }
        }
        val ticker = launch {
            while (true) {
                delay(maxLatencyMillis)
                // Non-suspending: if the inbox is full a size-based flush is already due,
                // and once the inbox is closed the tick is simply discarded.
                inbox.trySend(Tick)
            }
        }
        var batch = ArrayList<ExecutionEvent>(maxSize)
        for (item in inbox) {
            if (item === Tick) {
                if (batch.isNotEmpty()) {
                    send(batch)
                    batch = ArrayList(maxSize)
                }
            } else {
                batch.add(item as ExecutionEvent)
                if (batch.size >= maxSize) {
                    send(batch)
                    batch = ArrayList(maxSize)
                }
            }
        }
        ticker.cancel()
        producer.join()
        if (batch.isNotEmpty()) send(batch)
    }
}

private object Tick
