package io.github.manihq.threadscope.internal

import io.github.manihq.threadscope.Session
import io.github.manihq.threadscope.ThreadScopeConfig
import io.github.manihq.threadscope.event.Confidence
import io.github.manihq.threadscope.event.ErrorInfo
import io.github.manihq.threadscope.event.EventSource
import io.github.manihq.threadscope.event.EventType
import io.github.manihq.threadscope.event.ExecutionEvent
import io.github.manihq.threadscope.spi.CollectorStats
import io.github.manihq.threadscope.spi.EventCollector
import io.github.manihq.threadscope.spi.EventRecorder
import io.github.manihq.threadscope.spi.MainThreadDetector
import io.github.manihq.threadscope.spi.ThreadMonitorComponent
import io.github.manihq.threadscope.spi.ThreadScopeClock
import io.github.manihq.threadscope.spi.ThreadScopeInstallation
import io.github.manihq.threadscope.thread.ThreadMonitor
import io.github.manihq.threadscope.thread.ThreadSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Process-wide id sources. Ids are never 0 and never reused, even across re-installation. */
internal object Ids {
    private val events = AtomicLong()
    private val traces = AtomicLong()
    private val sessions = AtomicLong()
    private val generations = AtomicInteger()

    fun nextEventId(): Long = events.incrementAndGet()
    fun nextTraceId(): Long = traces.incrementAndGet()
    fun nextSessionId(): Long = sessions.incrementAndGet()
    fun nextGeneration(): Int = generations.incrementAndGet()
}

/** One installed instance of ThreadScope. Replaced wholesale on re-installation. */
internal class Runtime private constructor(
    initialConfig: ThreadScopeConfig,
    val clock: ThreadScopeClock,
    private val mainThreadDetector: MainThreadDetector,
    val collector: EventCollector,
    monitorFactory: ((EventRecorder, ThreadScopeConfig, EventCollector) -> ThreadMonitorComponent)?,
    val isInstalled: Boolean,
) {
    val generation: Int = Ids.nextGeneration()

    @Volatile
    var config: ThreadScopeConfig = initialConfig
        private set

    @Volatile
    var session: Session? = null
        private set

    @Volatile
    private var closed = false

    private val lock = Any()
    private val mainThread: Thread? = runCatching { mainThreadDetector.mainThread() }.getOrNull()

    val recorder: Recorder = Recorder()
    val threadMonitor: ThreadMonitorComponent? = monitorFactory?.invoke(recorder, initialConfig, collector)
    val threads: ThreadMonitor get() = threadMonitor ?: NoOpThreadMonitor

    constructor(installation: ThreadScopeInstallation) : this(
        initialConfig = installation.config,
        clock = installation.clock,
        mainThreadDetector = installation.mainThreadDetector,
        collector = installation.collectorFactory(installation.config, installation.clock),
        monitorFactory = installation.threadMonitorFactory,
        isInstalled = true,
    )

    fun startSession(name: String?): Session? = synchronized(lock) {
        if (closed || !config.enabled) return null
        session?.let { stopSessionLocked(it) }
        val started = Session(Ids.nextSessionId(), name, clock.currentTimeMillis(), clock.nanoTime())
        session = started
        recordSdkEvent(EventType.SESSION_STARTED, name)
        threadMonitor?.onSessionStarted(started, config)
        started
    }

    fun stopSession(): Session? = synchronized(lock) {
        val current = session ?: return null
        stopSessionLocked(current)
        current
    }

    private fun stopSessionLocked(current: Session) {
        threadMonitor?.onSessionStopped(current)
        recordSdkEvent(EventType.SESSION_STOPPED, current.name)
        session = null
    }

    fun applyConfig(newConfig: ThreadScopeConfig) {
        synchronized(lock) {
            if (closed) return
            config = newConfig
            collector.reconfigure(newConfig)
            threadMonitor?.onConfigChanged(newConfig)
        }
    }

    fun stats(): CollectorStats = collector.stats()

    fun close() {
        synchronized(lock) {
            if (closed) return
            session?.let { stopSessionLocked(it) }
            closed = true
            threadMonitor?.close()
            collector.close()
        }
    }

    @Suppress("DEPRECATION") // Thread.getId(): correct on all supported Android versions.
    private fun recordSdkEvent(type: EventType, name: String?) {
        val thread = Thread.currentThread()
        recorder.recordInternal(
            type = type, source = EventSource.SDK, confidence = Confidence.OBSERVED,
            threadId = thread.id, threadName = thread.name, isMainThread = thread === mainThread,
            operation = name, force = true,
        )
    }

    inner class Recorder : EventRecorder {
        override val isRecording: Boolean
            get() = session != null && config.enabled && !closed

        override val clock: ThreadScopeClock get() = this@Runtime.clock

        override fun isMainThread(thread: Thread): Boolean = thread === mainThread

        override fun record(
            type: EventType,
            source: EventSource,
            confidence: Confidence,
            threadId: Long,
            threadName: String,
            isMainThread: Boolean,
            operation: String?,
            traceId: Long,
            parentTraceId: Long,
            rootTraceId: Long,
            durationNanos: Long,
            metadata: Map<String, String>,
            monotonicNanos: Long,
        ): Boolean = recordInternal(
            type, source, confidence, threadId, threadName, isMainThread, operation,
            traceId, parentTraceId, rootTraceId, durationNanos, metadata, monotonicNanos,
        )

        fun recordInternal(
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
            error: ErrorInfo? = null,
            stackTrace: List<String>? = null,
            force: Boolean = false,
        ): Boolean {
            val currentSession = session
            if (currentSession == null || closed || !config.enabled) return false
            if (!force && !isRecording) return false
            val event = ExecutionEvent(
                id = Ids.nextEventId(),
                sessionId = currentSession.id,
                type = type,
                source = source,
                confidence = confidence,
                wallClockMillis = clock.currentTimeMillis(),
                monotonicNanos = monotonicNanos,
                traceId = traceId,
                parentTraceId = parentTraceId,
                rootTraceId = rootTraceId,
                threadId = threadId,
                threadName = threadName,
                isMainThread = isMainThread,
                coroutineId = ExecutionEvent.NO_ID,
                parentCoroutineId = ExecutionEvent.NO_ID,
                dispatcher = null,
                operation = operation,
                durationNanos = durationNanos,
                metadata = metadata,
                error = error,
                stackTrace = stackTrace,
            )
            return try {
                collector.submit(event)
            } catch (_: Throwable) {
                false // A monitoring failure must never surface in application code.
            }
        }
    }

    companion object {
        /** The runtime used before installation and after shutdown: records nothing, runs nothing. */
        val DISABLED: Runtime = Runtime(
            initialConfig = ThreadScopeConfig.build { enabled = false; autoStartSession = false },
            clock = ThreadScopeClock.System,
            mainThreadDetector = { null },
            collector = NoOpCollector,
            monitorFactory = null,
            isInstalled = false,
        )
    }
}

internal object NoOpCollector : EventCollector {
    override fun submit(event: ExecutionEvent): Boolean = false
    override val events: Flow<ExecutionEvent> = emptyFlow()
    override fun snapshot(): List<ExecutionEvent> = emptyList()
    override fun clear() = Unit
    override fun stats(): CollectorStats = CollectorStats.EMPTY
    override fun reconfigure(config: ThreadScopeConfig) = Unit
    override fun close() = Unit
}

internal object NoOpThreadMonitor : ThreadMonitor {
    private val empty = ThreadSnapshot(0, 0, emptyList())
    override fun snapshot(): ThreadSnapshot = empty
    override fun observe(intervalMillis: Long): Flow<ThreadSnapshot> = emptyFlow()
    override val samples: Flow<ThreadSnapshot> = emptyFlow()
    override fun latestSample(): ThreadSnapshot? = null
    override val events: Flow<ExecutionEvent> = emptyFlow()
}
