package io.github.manihq.threadscope.thread

import io.github.manihq.threadscope.event.ExecutionEvent
import kotlinx.coroutines.flow.Flow

/**
 * Thread explorer API, available as `ThreadScope.threads`.
 *
 * Two different kinds of data are exposed and must not be confused:
 *
 * - **Snapshots** ([snapshot], [observe], [samples]) are point-in-time lists of live threads.
 *   They say nothing about what happened between two snapshots.
 * - **Events** ([events]) are thread-related [ExecutionEvent]s. Thread transitions are
 *   directly observed by instrumentation; first-seen / no-longer-seen events are inferred
 *   from consecutive samples and are labelled `Confidence.INFERRED`.
 *
 * Neither is a complete execution history of a thread.
 */
public interface ThreadMonitor {
    /** Captures a snapshot of all live threads now, on the calling thread. */
    public fun snapshot(): ThreadSnapshot

    /**
     * Cold flow that captures a snapshot immediately and then every [intervalMillis] on a
     * background dispatcher, for as long as it is collected. Independent of sessions.
     */
    public fun observe(intervalMillis: Long = DEFAULT_OBSERVE_INTERVAL_MS): Flow<ThreadSnapshot>

    /**
     * Hot stream of snapshots taken by the background sampler. The sampler only runs while
     * ThreadScope is enabled, `monitorThreads` is `true` and a session is active.
     */
    public val samples: Flow<ThreadSnapshot>

    /** Most recent background sample, or `null` if none was taken yet. */
    public fun latestSample(): ThreadSnapshot?

    /** Thread-related events (see [io.github.manihq.threadscope.event.EventType.isThreadEvent]). */
    public val events: Flow<ExecutionEvent>

    public companion object {
        public const val DEFAULT_OBSERVE_INTERVAL_MS: Long = 1_000
    }
}

/** Point-in-time list of live threads. */
public class ThreadSnapshot(
    /** Monotonic capture time. */
    public val capturedAtNanos: Long,
    /** Wall-clock capture time, for display. */
    public val capturedAtMillis: Long,
    public val threads: List<ThreadInfo>,
) {
    /** The main thread entry, if the platform has one and it was alive. */
    public val mainThread: ThreadInfo? get() = threads.firstOrNull { it.isMainThread }

    override fun toString(): String = "ThreadSnapshot(threads=${threads.size}, capturedAtNanos=$capturedAtNanos)"
}

/** State of one thread at the moment a [ThreadSnapshot] was taken. */
public class ThreadInfo(
    public val id: Long,
    public val name: String,
    public val priority: Int,
    public val state: Thread.State,
    public val isDaemon: Boolean,
    public val isMainThread: Boolean,
    public val groupName: String?,
    /** `true` for threads created by ThreadScope itself (e.g. the sampler). */
    public val isThreadScopeThread: Boolean,
    /** Frames at capture time when stack capture is enabled, otherwise `null`. */
    public val stackTrace: List<String>?,
) {
    override fun toString(): String = "ThreadInfo(id=$id, name=$name, state=$state, priority=$priority, main=$isMainThread)"
}
