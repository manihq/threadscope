package io.github.manihq.threadscope

import io.github.manihq.threadscope.event.ExecutionEvent

/**
 * Immutable ThreadScope configuration.
 *
 * Create one with [ThreadScopeConfig.build] or through the `initialize` / `configure`
 * DSLs. Every instance is validated on construction.
 */
public class ThreadScopeConfig private constructor(builder: Builder) {
    /** Master switch. When `false`, no events are recorded and no background work runs. */
    public val enabled: Boolean = builder.enabled

    /** Enables the periodic thread sampler (thread snapshots and inferred lifecycle events). */
    public val monitorThreads: Boolean = builder.monitorThreads

    /** Interval between background thread samples while a session is active. */
    public val threadSamplingIntervalMs: Long = builder.threadSamplingIntervalMs

    /** Capture stack traces for trace starts and thread snapshots. Expensive; off by default. */
    public val captureStackTraces: Boolean = builder.captureStackTraces

    /** Maximum number of frames kept when [captureStackTraces] is enabled. */
    public val maxStackTraceDepth: Int = builder.maxStackTraceDepth

    /** Number of events retained in memory. The buffer never grows beyond this. */
    public val eventBufferCapacity: Int = builder.eventBufferCapacity

    /**
     * Per-subscriber buffer of the live event stream. Slow subscribers lose the oldest
     * buffered events instead of slowing down producers. Applied at installation only.
     */
    public val liveEventBufferCapacity: Int = builder.liveEventBufferCapacity

    /** What happens when the retention buffer is full. */
    public val overflowPolicy: OverflowPolicy = builder.overflowPolicy

    /** Enables trace sampling. Thread and session events are never sampled. */
    public val samplingEnabled: Boolean = builder.samplingEnabled

    /** Fraction of root traces kept when [samplingEnabled] is `true`, in `0.0..1.0`. */
    public val samplingRate: Double = builder.samplingRate

    /** Maximum age of retained events in milliseconds; `0` keeps events until evicted by capacity. */
    public val retentionMillis: Long = builder.retentionMillis

    /** Optional predicate; events it rejects are neither retained nor streamed. */
    public val eventFilter: EventFilter? = builder.eventFilter

    /** Start a session automatically on installation. */
    public val autoStartSession: Boolean = builder.autoStartSession

    init {
        require(threadSamplingIntervalMs >= MIN_SAMPLING_INTERVAL_MS) {
            "threadSamplingIntervalMs must be >= $MIN_SAMPLING_INTERVAL_MS, was $threadSamplingIntervalMs"
        }
        require(maxStackTraceDepth in 1..MAX_STACK_DEPTH) {
            "maxStackTraceDepth must be in 1..$MAX_STACK_DEPTH, was $maxStackTraceDepth"
        }
        require(eventBufferCapacity in MIN_CAPACITY..MAX_CAPACITY) {
            "eventBufferCapacity must be in $MIN_CAPACITY..$MAX_CAPACITY, was $eventBufferCapacity"
        }
        require(liveEventBufferCapacity in MIN_CAPACITY..MAX_CAPACITY) {
            "liveEventBufferCapacity must be in $MIN_CAPACITY..$MAX_CAPACITY, was $liveEventBufferCapacity"
        }
        require(samplingRate in 0.0..1.0) { "samplingRate must be in 0.0..1.0, was $samplingRate" }
        require(retentionMillis >= 0) { "retentionMillis must be >= 0, was $retentionMillis" }
    }

    /** Returns a builder pre-populated with this configuration. */
    public fun toBuilder(): Builder = Builder().also {
        it.enabled = enabled
        it.monitorThreads = monitorThreads
        it.threadSamplingIntervalMs = threadSamplingIntervalMs
        it.captureStackTraces = captureStackTraces
        it.maxStackTraceDepth = maxStackTraceDepth
        it.eventBufferCapacity = eventBufferCapacity
        it.liveEventBufferCapacity = liveEventBufferCapacity
        it.overflowPolicy = overflowPolicy
        it.samplingEnabled = samplingEnabled
        it.samplingRate = samplingRate
        it.retentionMillis = retentionMillis
        it.eventFilter = eventFilter
        it.autoStartSession = autoStartSession
    }

    override fun toString(): String =
        "ThreadScopeConfig(enabled=$enabled, monitorThreads=$monitorThreads, " +
            "threadSamplingIntervalMs=$threadSamplingIntervalMs, captureStackTraces=$captureStackTraces, " +
            "eventBufferCapacity=$eventBufferCapacity, overflowPolicy=$overflowPolicy, " +
            "samplingEnabled=$samplingEnabled, samplingRate=$samplingRate, retentionMillis=$retentionMillis)"

    /** Mutable DSL used to create a [ThreadScopeConfig]. */
    public class Builder {
        public var enabled: Boolean = true
        public var monitorThreads: Boolean = true
        public var threadSamplingIntervalMs: Long = 1_000
        public var captureStackTraces: Boolean = false
        public var maxStackTraceDepth: Int = 32
        public var eventBufferCapacity: Int = 5_000
        public var liveEventBufferCapacity: Int = 1_024
        public var overflowPolicy: OverflowPolicy = OverflowPolicy.DROP_OLDEST
        public var samplingEnabled: Boolean = false
        public var samplingRate: Double = 1.0
        public var retentionMillis: Long = 0
        public var eventFilter: EventFilter? = null
        public var autoStartSession: Boolean = true

        public fun build(): ThreadScopeConfig = ThreadScopeConfig(this)
    }

    public companion object {
        public const val MIN_SAMPLING_INTERVAL_MS: Long = 50
        public const val MIN_CAPACITY: Int = 16
        public const val MAX_CAPACITY: Int = 1_000_000
        public const val MAX_STACK_DEPTH: Int = 256

        /** The default configuration. */
        public val DEFAULT: ThreadScopeConfig = Builder().build()

        /** Builds a configuration with the given DSL block applied to the defaults. */
        public inline fun build(block: Builder.() -> Unit): ThreadScopeConfig =
            Builder().apply(block).build()
    }
}

/** Behaviour of the retention buffer when it is full. */
public enum class OverflowPolicy {
    /** Overwrite the oldest retained events (keep the most recent history). */
    DROP_OLDEST,

    /** Reject new events until the buffer is cleared (keep the earliest history, e.g. app start). */
    DROP_NEWEST,
}

/** Predicate deciding whether an event is collected. Must be fast and must not throw. */
public fun interface EventFilter {
    public fun accept(event: ExecutionEvent): Boolean
}
