package io.github.manihq.threadscope.collector

import io.github.manihq.threadscope.event.ExecutionEvent

/**
 * Deterministic, stateless, trace-coherent sampler.
 *
 * The keep/drop decision is a pure function of the event's root trace id, so a trace tree
 * is either kept completely (start, children, transitions, end) or dropped completely —
 * never half. Events that do not belong to a trace (thread, session) are always kept.
 */
public object TraceSampler {
    /** Returns `true` if [event] should be kept at [rate] (`0.0..1.0`). */
    public fun keep(event: ExecutionEvent, rate: Double): Boolean {
        if (event.rootTraceId == ExecutionEvent.NO_ID) return true
        return keepTrace(event.rootTraceId, rate)
    }

    /** Returns `true` if the trace tree rooted at [rootTraceId] is kept at [rate]. */
    public fun keepTrace(rootTraceId: Long, rate: Double): Boolean {
        if (rate >= 1.0) return true
        if (rate <= 0.0) return false
        // splitmix64 finaliser: spreads sequential ids uniformly over 64 bits.
        var z = rootTraceId + -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        z = z xor (z ushr 31)
        val unit = (z ushr 11).toDouble() / (1L shl 53).toDouble() // uniform in [0, 1)
        return unit < rate
    }
}
