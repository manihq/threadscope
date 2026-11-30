package io.github.manihq.threadscope.event

/**
 * A single, immutable monitoring event.
 *
 * Every signal ThreadScope produces — a manual trace starting, a trace failing, a thread
 * transition, a thread that appeared between two samples — is represented by one
 * `ExecutionEvent`. The model is deliberately flat (no nested objects on the hot path)
 * so it is cheap to allocate, easy to filter and trivial to export.
 *
 * ### Identifiers
 * Numeric identifiers use [NO_ID] (`0`) when absent. ThreadScope never hands out `0` as a
 * real identifier.
 *
 * ### Time
 * - [monotonicNanos] comes from a monotonic clock and is the only value that may be used
 *   to compute durations or order events produced in the same process.
 * - [wallClockMillis] is for display and export only; it can jump.
 *
 * ### Observability confidence
 * [confidence] states how ThreadScope knows about the event. Consumers that need exact
 * answers should restrict themselves to [Confidence.OBSERVED] events. See [Confidence].
 */
public class ExecutionEvent(
    /** Process-unique, strictly increasing event identifier. */
    public val id: Long,
    /** Monitoring session that produced this event. */
    public val sessionId: Long,
    public val type: EventType,
    public val source: EventSource,
    public val confidence: Confidence,
    public val wallClockMillis: Long,
    public val monotonicNanos: Long,
    /** Trace this event belongs to, or [NO_ID]. */
    public val traceId: Long,
    /** Parent trace, or [NO_ID] for a root trace or a non-trace event. */
    public val parentTraceId: Long,
    /** Root of the trace tree, used for coherent sampling. [NO_ID] for non-trace events. */
    public val rootTraceId: Long,
    public val threadId: Long,
    public val threadName: String,
    public val isMainThread: Boolean,
    /**
     * Coroutine identifier assigned by ThreadScope's coroutine instrumentation, or [NO_ID].
     * Only populated when `threadscope-coroutines` is installed (Phase 3).
     */
    public val coroutineId: Long,
    /** Parent coroutine identifier, or [NO_ID]. Populated by `threadscope-coroutines`. */
    public val parentCoroutineId: Long,
    /** Dispatcher description when known, otherwise `null`. */
    public val dispatcher: String?,
    /** Human readable operation name, e.g. the name passed to `ThreadScope.trace`. */
    public val operation: String?,
    /** Duration measured on the monotonic clock, or [NO_DURATION]. */
    public val durationNanos: Long,
    /** Small, immutable key/value metadata. Never `null`; empty when unused. */
    public val metadata: Map<String, String>,
    /** Failure details for [EventType.TRACE_FAILED], otherwise `null`. */
    public val error: ErrorInfo?,
    /** Captured stack frames when `captureStackTraces` is enabled, otherwise `null`. */
    public val stackTrace: List<String>?,
) {
    /** Duration in milliseconds, or `null` when this event carries no duration. */
    public val durationMillis: Double?
        get() = if (durationNanos == NO_DURATION) null else durationNanos / 1_000_000.0

    override fun toString(): String = buildString {
        append("ExecutionEvent(id=").append(id)
        append(", type=").append(type)
        append(", confidence=").append(confidence)
        append(", thread=").append(threadName).append('#').append(threadId)
        if (operation != null) append(", operation=").append(operation)
        if (traceId != NO_ID) append(", trace=").append(traceId)
        if (parentTraceId != NO_ID) append(", parentTrace=").append(parentTraceId)
        if (durationNanos != NO_DURATION) append(", durationNs=").append(durationNanos)
        if (error != null) append(", error=").append(error.type)
        append(')')
    }

    public companion object {
        /** Marker for an absent identifier. */
        public const val NO_ID: Long = 0L

        /** Marker for an event without a duration. */
        public const val NO_DURATION: Long = -1L
    }
}

/** Failure information attached to [EventType.TRACE_FAILED] events. */
public class ErrorInfo(
    /** Fully qualified class name of the throwable. */
    public val type: String,
    /** Throwable message, truncated to a bounded length. */
    public val message: String?,
) {
    override fun toString(): String = "ErrorInfo(type=$type, message=$message)"

    override fun equals(other: Any?): Boolean =
        other is ErrorInfo && other.type == type && other.message == message

    override fun hashCode(): Int = type.hashCode() * 31 + (message?.hashCode() ?: 0)
}

/** What happened. */
public enum class EventType {
    /** An instrumented operation began (`ThreadScope.trace`). */
    TRACE_STARTED,

    /** An instrumented operation returned normally. Carries a duration. */
    TRACE_COMPLETED,

    /** An instrumented operation threw. Carries a duration and [ErrorInfo]. */
    TRACE_FAILED,

    /**
     * A trace started on a different thread than its parent trace context, because the
     * context was explicitly propagated (`ThreadScope.wrap`, `ThreadScope.continueTrace`).
     */
    THREAD_TRANSITION,

    /**
     * A thread was present in a periodic thread sample but absent from the previous one.
     * Always [Confidence.INFERRED]; threads that live shorter than the sampling interval
     * are never reported.
     */
    THREAD_FIRST_SEEN,

    /**
     * A thread was present in the previous periodic sample but absent from the current one.
     * Always [Confidence.INFERRED]. The exact termination time is unknown.
     */
    THREAD_NO_LONGER_SEEN,

    /** A monitoring session started. */
    SESSION_STARTED,

    /** A monitoring session stopped. */
    SESSION_STOPPED,
    ;

    /** `true` for event types that describe threads rather than operations. */
    public val isThreadEvent: Boolean
        get() = this == THREAD_TRANSITION || this == THREAD_FIRST_SEEN || this == THREAD_NO_LONGER_SEEN

    /** `true` for event types produced by manual tracing. */
    public val isTraceEvent: Boolean
        get() = this == TRACE_STARTED || this == TRACE_COMPLETED || this == TRACE_FAILED
}

/** Which ThreadScope component produced an event. */
public enum class EventSource {
    /** `ThreadScope.trace` and trace-context propagation. */
    MANUAL_TRACE,

    /** The periodic thread sampler. */
    THREAD_SAMPLER,

    /** ThreadScope itself (sessions, bookkeeping). */
    SDK,
}

/**
 * How ThreadScope knows that an event happened.
 *
 * ThreadScope never fabricates events. Each event is labelled with the strongest claim
 * that can honestly be made about it.
 */
public enum class Confidence {
    /**
     * Produced synchronously by instrumentation at the moment the transition happened,
     * on the thread where it happened. Timing and thread attribution are exact.
     */
    OBSERVED,

    /**
     * Derived from comparing point-in-time samples. The event is real but its timing is
     * only bounded by the sampling interval, and events between samples can be missed.
     */
    INFERRED,
}
