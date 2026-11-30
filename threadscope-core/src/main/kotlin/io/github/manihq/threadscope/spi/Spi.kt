package io.github.manihq.threadscope.spi

import io.github.manihq.threadscope.Session
import io.github.manihq.threadscope.ThreadScopeConfig
import io.github.manihq.threadscope.ThreadScopeInternalApi
import io.github.manihq.threadscope.event.Confidence
import io.github.manihq.threadscope.event.EventSource
import io.github.manihq.threadscope.event.EventType
import io.github.manihq.threadscope.event.ExecutionEvent
import io.github.manihq.threadscope.thread.ThreadMonitor
import kotlinx.coroutines.flow.Flow

/*
 * Service-provider interfaces implemented by ThreadScope's own modules
 * (threadscope-collector, threadscope-android, threadscope-testing).
 * Application code normally never touches these types.
 */

/** Time source. Durations must only ever be computed from [nanoTime]. */
public interface ThreadScopeClock {
    /** Monotonic time in nanoseconds. Only differences are meaningful. */
    public fun nanoTime(): Long

    /** Wall-clock time in milliseconds since the epoch. Display and export only. */
    public fun currentTimeMillis(): Long

    /** [System.nanoTime] / [System.currentTimeMillis]. */
    public object System : ThreadScopeClock {
        override fun nanoTime(): Long = java.lang.System.nanoTime()
        override fun currentTimeMillis(): Long = java.lang.System.currentTimeMillis()
    }
}

/** Identifies the platform's main (UI) thread. */
public fun interface MainThreadDetector {
    /** The main thread, or `null` when the platform has none. Must be cheap; may be cached. */
    public fun mainThread(): Thread?

    public companion object {
        /** Plain JVM: the live thread named "main", if any. */
        public val JVM: MainThreadDetector = MainThreadDetector { JvmMain.thread }
    }
}

private object JvmMain {
    val thread: Thread? = run {
        var root: ThreadGroup = Thread.currentThread().threadGroup ?: return@run null
        while (true) root = root.parent ?: break
        val threads = arrayOfNulls<Thread>(root.activeCount() + 16)
        val count = root.enumerate(threads, true)
        (0 until count).asSequence().mapNotNull { threads[it] }.firstOrNull { it.name == "main" }
    }
}

/** Counters describing what the collector did with submitted events. */
public class CollectorStats(
    /** Events handed to the collector. */
    public val submitted: Long,
    /** Events accepted into the retention buffer and live stream. */
    public val accepted: Long,
    /** Events rejected by [ThreadScopeConfig.eventFilter]. */
    public val filtered: Long,
    /** Trace events dropped by sampling. */
    public val sampledOut: Long,
    /** Older events overwritten because the buffer was full ([io.github.manihq.threadscope.OverflowPolicy.DROP_OLDEST]). */
    public val overwritten: Long,
    /** New events rejected because the buffer was full ([io.github.manihq.threadscope.OverflowPolicy.DROP_NEWEST]). */
    public val rejected: Long,
    /** Events currently retained. */
    public val retained: Int,
    /** Retention buffer capacity. */
    public val capacity: Int,
) {
    override fun toString(): String =
        "CollectorStats(submitted=$submitted, accepted=$accepted, filtered=$filtered, sampledOut=$sampledOut, " +
            "overwritten=$overwritten, rejected=$rejected, retained=$retained, capacity=$capacity)"

    public companion object {
        public val EMPTY: CollectorStats = CollectorStats(0, 0, 0, 0, 0, 0, 0, 0)
    }
}

/**
 * Receives every event produced by ThreadScope.
 *
 * Implementations must be thread-safe, and [submit] must never block or throw:
 * it is called on application threads, including the main thread.
 */
@ThreadScopeInternalApi
public interface EventCollector {
    /** Offers an event. Returns `true` if it was accepted. Never blocks. */
    public fun submit(event: ExecutionEvent): Boolean

    /** Hot stream of accepted events. Slow subscribers lose events, producers never wait. */
    public val events: Flow<ExecutionEvent>

    /** Retained events in id order, honouring retention age. */
    public fun snapshot(): List<ExecutionEvent>

    public fun clear()

    public fun stats(): CollectorStats

    /** Applies a new configuration. Called from [io.github.manihq.threadscope.ThreadScope.configure]. */
    public fun reconfigure(config: ThreadScopeConfig)

    public fun close()
}

/**
 * Records events on behalf of ThreadScope components. Fills in identifiers, session and
 * timestamps, and drops the event cheaply when recording is off.
 */
@ThreadScopeInternalApi
public interface EventRecorder {
    /** `true` while ThreadScope is enabled and a session is active. Check before building metadata. */
    public val isRecording: Boolean

    public val clock: ThreadScopeClock

    /** `true` if [thread] is the platform main thread. */
    public fun isMainThread(thread: Thread): Boolean

    public fun record(
        type: EventType,
        source: EventSource,
        confidence: Confidence,
        threadId: Long,
        threadName: String,
        isMainThread: Boolean,
        operation: String? = null,
        traceId: Long = ExecutionEvent.NO_ID,
        parentTraceId: Long = ExecutionEvent.NO_ID,
        rootTraceId: Long = ExecutionEvent.NO_ID,
        durationNanos: Long = ExecutionEvent.NO_DURATION,
        metadata: Map<String, String> = emptyMap(),
        monotonicNanos: Long = clock.nanoTime(),
    ): Boolean
}

/** Lifecycle hooks for background components such as the thread sampler. */
@ThreadScopeInternalApi
public interface ThreadScopeComponent {
    public fun onSessionStarted(session: Session, config: ThreadScopeConfig)
    public fun onSessionStopped(session: Session)
    public fun onConfigChanged(config: ThreadScopeConfig)
    public fun close()
}

/** A [ThreadMonitor] that is also driven by ThreadScope's lifecycle. */
@ThreadScopeInternalApi
public interface ThreadMonitorComponent : ThreadMonitor, ThreadScopeComponent

/**
 * Everything needed to bring ThreadScope up. Platform modules build one and pass it to
 * [io.github.manihq.threadscope.ThreadScope.install].
 */
@ThreadScopeInternalApi
public class ThreadScopeInstallation(
    public val config: ThreadScopeConfig,
    public val clock: ThreadScopeClock,
    public val mainThreadDetector: MainThreadDetector,
    public val collectorFactory: (ThreadScopeConfig, ThreadScopeClock) -> EventCollector,
    public val threadMonitorFactory: ((EventRecorder, ThreadScopeConfig, EventCollector) -> ThreadMonitorComponent)?,
)
