package io.github.manihq.threadscope.android.thread

import io.github.manihq.threadscope.Session
import io.github.manihq.threadscope.ThreadScopeConfig
import io.github.manihq.threadscope.ThreadScopeInternalApi
import io.github.manihq.threadscope.event.Confidence
import io.github.manihq.threadscope.event.EventSource
import io.github.manihq.threadscope.event.EventType
import io.github.manihq.threadscope.event.ExecutionEvent
import io.github.manihq.threadscope.spi.EventCollector
import io.github.manihq.threadscope.spi.EventRecorder
import io.github.manihq.threadscope.spi.ThreadMonitorComponent
import io.github.manihq.threadscope.thread.ThreadInfo
import io.github.manihq.threadscope.thread.ThreadMonitor
import io.github.manihq.threadscope.thread.ThreadSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Thread monitor built on `ThreadGroup.enumerate`, which works on Android and the JVM and,
 * unlike `Thread.getAllStackTraces()`, does not walk every stack unless asked to.
 *
 * What it can see:
 * - live threads, their id, name, priority, state, daemon flag and group, at sample time;
 * - threads that appeared or disappeared between two consecutive samples (INFERRED).
 *
 * What it cannot see (see LIMITATIONS.md):
 * - threads that start and finish between two samples;
 * - exact creation/termination times;
 * - what a thread executed between samples (use `ThreadScope.trace` for that);
 * - native threads not attached to the runtime.
 */
@ThreadScopeInternalApi
public class JvmThreadMonitor(
    private val recorder: EventRecorder,
    initialConfig: ThreadScopeConfig,
    private val collector: EventCollector,
) : ThreadMonitorComponent {

    @Volatile
    private var config: ThreadScopeConfig = initialConfig

    @Volatile
    private var session: Session? = null

    private val lock = Any()
    private var sampler: ScheduledExecutorService? = null
    private var samplerIntervalMs = 0L

    // Guarded by pollLock. Thread id -> name from the previous sample.
    private val pollLock = Any()
    private var previous: HashMap<Long, String>? = null

    private val sampleFlow = MutableSharedFlow<ThreadSnapshot>(
        replay = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    @Volatile
    private var latest: ThreadSnapshot? = null

    override val samples: Flow<ThreadSnapshot> = sampleFlow.asSharedFlow()

    override fun latestSample(): ThreadSnapshot? = latest

    override val events: Flow<ExecutionEvent> = collector.events.filter { it.type.isThreadEvent }

    override fun snapshot(): ThreadSnapshot {
        val cfg = config
        val now = recorder.clock.nanoTime()
        val wall = recorder.clock.currentTimeMillis()
        val threads = enumerateThreads()
        val infos = ArrayList<ThreadInfo>(threads.size)
        for (t in threads) {
            infos.add(
                ThreadInfo(
                    id = t.idCompat(),
                    name = t.name,
                    priority = t.priority,
                    state = t.state,
                    isDaemon = t.isDaemon,
                    isMainThread = recorder.isMainThread(t),
                    groupName = t.threadGroup?.name,
                    isThreadScopeThread = t.name.startsWith(THREAD_NAME_PREFIX),
                    stackTrace = if (cfg.captureStackTraces) t.stackTrace.take(cfg.maxStackTraceDepth).map { it.toString() } else null,
                ),
            )
        }
        return ThreadSnapshot(now, wall, infos)
    }

    override fun observe(intervalMillis: Long): Flow<ThreadSnapshot> {
        require(intervalMillis >= ThreadScopeConfig.MIN_SAMPLING_INTERVAL_MS) {
            "intervalMillis must be >= ${ThreadScopeConfig.MIN_SAMPLING_INTERVAL_MS}"
        }
        return flow {
            while (currentCoroutineContext().isActive) {
                emit(snapshot())
                delay(intervalMillis)
            }
        }.flowOn(Dispatchers.Default)
    }

    /**
     * Takes one background sample: publishes it to [samples] and records inferred
     * first-seen / no-longer-seen events relative to the previous sample of the session.
     * Called by the sampler thread; exposed for deterministic tests.
     */
    public fun pollNow() {
        synchronized(pollLock) {
            if (session == null) return
            val snap = snapshot()
            latest = snap
            sampleFlow.tryEmit(snap)

            val current = HashMap<Long, String>(snap.threads.size * 2)
            for (t in snap.threads) current[t.id] = t.name
            val before = previous
            previous = current
            if (before == null || !recorder.isRecording) return // first sample is the baseline

            for (t in snap.threads) {
                if (t.id in before) continue
                recorder.record(
                    type = EventType.THREAD_FIRST_SEEN,
                    source = EventSource.THREAD_SAMPLER,
                    confidence = Confidence.INFERRED,
                    threadId = t.id,
                    threadName = t.name,
                    isMainThread = t.isMainThread,
                    metadata = mapOf(
                        "priority" to t.priority.toString(),
                        "state" to t.state.name,
                        "daemon" to t.isDaemon.toString(),
                    ),
                    monotonicNanos = snap.capturedAtNanos,
                )
            }
            for ((id, name) in before) {
                if (id in current) continue
                recorder.record(
                    type = EventType.THREAD_NO_LONGER_SEEN,
                    source = EventSource.THREAD_SAMPLER,
                    confidence = Confidence.INFERRED,
                    threadId = id,
                    threadName = name,
                    isMainThread = false,
                    monotonicNanos = snap.capturedAtNanos,
                )
            }
        }
    }

    override fun onSessionStarted(session: Session, config: ThreadScopeConfig) {
        synchronized(lock) {
            this.session = session
            this.config = config
            synchronized(pollLock) { previous = null }
            updateSampler()
        }
    }

    override fun onSessionStopped(session: Session) {
        synchronized(lock) {
            this.session = null
            updateSampler()
        }
    }

    override fun onConfigChanged(config: ThreadScopeConfig) {
        synchronized(lock) {
            this.config = config
            updateSampler()
        }
    }

    override fun close() {
        synchronized(lock) {
            session = null
            stopSampler()
        }
    }

    /** `true` while the background sampler thread is scheduled. Visible for tests. */
    public val isSampling: Boolean get() = synchronized(lock) { sampler != null }

    private fun updateSampler() {
        val cfg = config
        val shouldRun = session != null && cfg.enabled && cfg.monitorThreads
        if (!shouldRun) {
            stopSampler()
            return
        }
        if (sampler != null && samplerIntervalMs == cfg.threadSamplingIntervalMs) return
        stopSampler()
        val executor = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, SAMPLER_THREAD_NAME).apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }
        samplerIntervalMs = cfg.threadSamplingIntervalMs
        executor.scheduleWithFixedDelay(
            { runCatching { pollNow() } },
            0,
            cfg.threadSamplingIntervalMs,
            TimeUnit.MILLISECONDS,
        )
        sampler = executor
    }

    private fun stopSampler() {
        sampler?.shutdownNow()
        sampler = null
    }

    public companion object {
        public const val THREAD_NAME_PREFIX: String = "ThreadScope-"
        public const val SAMPLER_THREAD_NAME: String = "ThreadScope-Sampler"

        /** All live threads attached to the runtime, via the root thread group. */
        internal fun enumerateThreads(): List<Thread> {
            var root: ThreadGroup = Thread.currentThread().threadGroup ?: return emptyList()
            while (true) root = root.parent ?: break
            var buffer = arrayOfNulls<Thread>(root.activeCount() + 16)
            var count = root.enumerate(buffer, true)
            while (count == buffer.size) { // may have been truncated; grow and retry
                buffer = arrayOfNulls(buffer.size * 2)
                count = root.enumerate(buffer, true)
            }
            val out = ArrayList<Thread>(count)
            for (i in 0 until count) buffer[i]?.let(out::add)
            return out
        }
    }
}

@Suppress("DEPRECATION") // Thread.threadId() is API 36+/JDK 19+; getId() is correct on all supported Android versions.
internal fun Thread.idCompat(): Long = id
