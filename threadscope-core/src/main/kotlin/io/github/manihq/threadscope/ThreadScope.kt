package io.github.manihq.threadscope

import io.github.manihq.threadscope.event.ExecutionEvent
import io.github.manihq.threadscope.internal.Runtime
import io.github.manihq.threadscope.internal.TraceToken
import io.github.manihq.threadscope.internal.Tracer
import io.github.manihq.threadscope.spi.CollectorStats
import io.github.manihq.threadscope.spi.ThreadScopeInstallation
import io.github.manihq.threadscope.thread.ThreadMonitor
import io.github.manihq.threadscope.thread.ThreadSnapshot
import io.github.manihq.threadscope.trace.TraceContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import java.util.concurrent.Callable

/**
 * Entry point of the ThreadScope SDK.
 *
 * On Android, call `ThreadScope.initialize(context) { ... }` (from `threadscope-android`)
 * once, typically in `Application.onCreate`. Until then every API is a cheap no-op:
 * [trace] simply runs its block, flows stay silent and [snapshot] is empty.
 *
 * All members are thread-safe.
 */
public object ThreadScope {
    private val runtimeState = MutableStateFlow(Runtime.DISABLED)
    private val lifecycleLock = Any()

    private val runtime: Runtime get() = runtimeState.value

    /** `true` once a platform module has installed ThreadScope and until [shutdown]. */
    public val isInstalled: Boolean get() = runtime.isInstalled

    /** The active configuration. */
    public val config: ThreadScopeConfig get() = runtime.config

    /** The active session, or `null` when not recording. */
    public val currentSession: Session? get() = runtime.session

    /**
     * Installs ThreadScope with the given components, replacing any previous installation.
     * Platform modules call this; applications use `ThreadScope.initialize(context)`.
     */
    @ThreadScopeInternalApi
    public fun install(installation: ThreadScopeInstallation) {
        synchronized(lifecycleLock) {
            val previous = runtimeState.value
            val next = Runtime(installation)
            runtimeState.value = next
            previous.close()
            if (installation.config.enabled && installation.config.autoStartSession) next.startSession(null)
        }
    }

    /**
     * Updates the configuration of the installed SDK.
     *
     * ```
     * ThreadScope.configure {
     *     samplingEnabled = true
     *     samplingRate = 0.1
     * }
     * ```
     * Returns `false` (and changes nothing) if ThreadScope is not installed.
     * Changing `eventBufferCapacity` reallocates the retention buffer and keeps the most
     * recent events that fit. `liveEventBufferCapacity` only takes effect at installation.
     */
    public fun configure(block: ThreadScopeConfig.Builder.() -> Unit): Boolean = synchronized(lifecycleLock) {
        val rt = runtime
        if (!rt.isInstalled) return false
        rt.applyConfig(rt.config.toBuilder().apply(block).build())
        true
    }

    /**
     * Hot stream of every collected event. Collecting before installation is allowed:
     * the stream starts delivering once ThreadScope is installed. Slow collectors lose the
     * oldest buffered events; they never slow down the application.
     */
    public val events: Flow<ExecutionEvent> = channelFlow {
        runtimeState.collectLatest { rt -> rt.collector.events.collect { send(it) } }
    }.buffer(Channel.RENDEZVOUS)

    /** Thread explorer. See [ThreadMonitor] for the difference between snapshots and events. */
    public val threads: ThreadMonitor = object : ThreadMonitor {
        override fun snapshot(): ThreadSnapshot = runtime.threads.snapshot()

        override fun observe(intervalMillis: Long): Flow<ThreadSnapshot> = channelFlow {
            runtimeState.collectLatest { rt -> rt.threads.observe(intervalMillis).collect { send(it) } }
        }.buffer(Channel.RENDEZVOUS)

        override val samples: Flow<ThreadSnapshot> = channelFlow {
            runtimeState.collectLatest { rt -> rt.threads.samples.collect { send(it) } }
        }.buffer(Channel.RENDEZVOUS)

        override fun latestSample(): ThreadSnapshot? = runtime.threads.latestSample()

        override val events: Flow<ExecutionEvent> = this@ThreadScope.events.filter { it.type.isThreadEvent }
    }

    /** Retained events in order, oldest first. Bounded by `eventBufferCapacity`. */
    public fun snapshot(): List<ExecutionEvent> = runtime.collector.snapshot()

    /** Collector counters: accepted, filtered, sampled out, overwritten, rejected. */
    public fun stats(): CollectorStats = runtime.stats()

    /** Starts a new session (stopping the current one). Returns `null` if not installed or disabled. */
    public fun startSession(name: String? = null): Session? = synchronized(lifecycleLock) { runtime.startSession(name) }

    /** Stops the current session. Recording and background sampling stop; retained events are kept. */
    public fun stopSession(): Session? = synchronized(lifecycleLock) { runtime.stopSession() }

    /** Discards all retained events. Does not affect the current session. */
    public fun clearEvents() {
        runtime.collector.clear()
    }

    /** Stops all monitoring, releases background threads and returns to the no-op state. */
    public fun shutdown() {
        synchronized(lifecycleLock) {
            val previous = runtimeState.value
            runtimeState.value = Runtime.DISABLED
            previous.close()
        }
    }

    /**
     * Traces a synchronous operation and returns its result.
     *
     * ```
     * val user = ThreadScope.trace("Fetch User") { repository.fetchUser() }
     * ```
     * Emits `TRACE_STARTED` and then `TRACE_COMPLETED` or `TRACE_FAILED` (with the
     * duration on the monotonic clock). Traces nest: a trace started inside [block] on the
     * same thread becomes a child. Exceptions are recorded and rethrown unchanged.
     *
     * Not suitable for `suspend` code: a suspending block can resume on another thread,
     * which breaks thread-local nesting. Use `traceSuspend` from `threadscope-coroutines`.
     */
    public inline fun <T> trace(
        name: String,
        metadata: Map<String, String> = emptyMap(),
        block: () -> T,
    ): T {
        val token = beginTrace(name, metadata)
        var failure: Throwable? = null
        try {
            return block()
        } catch (t: Throwable) {
            failure = t
            throw t
        } finally {
            endTrace(token, failure)
        }
    }

    /** The innermost trace context on the current thread, for propagation to another thread. */
    public fun captureContext(): TraceContext? = Tracer.current()

    /**
     * Runs [block] with [context] as the parent of traces it starts. When the context was
     * captured on another thread, the first such trace records an observed `THREAD_TRANSITION`.
     */
    public inline fun <T> continueTrace(context: TraceContext?, block: () -> T): T {
        if (context == null) return block()
        pushContext(context)
        try {
            return block()
        } finally {
            popContext(context)
        }
    }

    /** Wraps [runnable] so that traces it starts are children of the trace active now. */
    public fun wrap(runnable: Runnable): Runnable {
        val context = captureContext() ?: return runnable
        return Runnable { continueTrace(context) { runnable.run() } }
    }

    /** Wraps [callable] so that traces it starts are children of the trace active now. */
    public fun <T> wrap(callable: Callable<T>): Callable<T> {
        val context = captureContext() ?: return callable
        return Callable { continueTrace(context) { callable.call() } }
    }

    @PublishedApi
    internal fun beginTrace(name: String, metadata: Map<String, String>): Any =
        try {
            Tracer.begin(runtime, name, metadata)
        } catch (_: Throwable) {
            TraceToken.NOOP
        }

    @PublishedApi
    internal fun endTrace(token: Any, failure: Throwable?) {
        try {
            Tracer.end(runtime, token as TraceToken, failure)
        } catch (_: Throwable) {
            // Monitoring must never change application behaviour.
        }
    }

    @PublishedApi
    internal fun pushContext(context: TraceContext) {
        Tracer.push(context)
    }

    @PublishedApi
    internal fun popContext(context: TraceContext) {
        Tracer.pop(context)
    }
}
