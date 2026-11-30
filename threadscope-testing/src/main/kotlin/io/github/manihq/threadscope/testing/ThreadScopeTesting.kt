@file:OptIn(ThreadScopeInternalApi::class)

package io.github.manihq.threadscope.testing

import io.github.manihq.threadscope.ThreadScope
import io.github.manihq.threadscope.ThreadScopeConfig
import io.github.manihq.threadscope.ThreadScopeInternalApi
import io.github.manihq.threadscope.android.ThreadScopeInstallations
import io.github.manihq.threadscope.event.EventType
import io.github.manihq.threadscope.event.ExecutionEvent
import io.github.manihq.threadscope.spi.MainThreadDetector
import io.github.manihq.threadscope.spi.ThreadScopeClock
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.util.concurrent.atomic.AtomicLong

/** A manually advanced clock for deterministic duration assertions. Thread-safe. */
public class FakeThreadScopeClock(startNanos: Long = 1_000_000_000L, startMillis: Long = 1_700_000_000_000L) :
    ThreadScopeClock {
    private val nanos = AtomicLong(startNanos)
    private val millis = AtomicLong(startMillis)

    override fun nanoTime(): Long = nanos.get()
    override fun currentTimeMillis(): Long = millis.get()

    /** Advances both clocks. */
    public fun advanceMillis(ms: Long) {
        nanos.addAndGet(ms * 1_000_000)
        millis.addAndGet(ms)
    }

    public fun advanceNanos(ns: Long) {
        nanos.addAndGet(ns)
        millis.addAndGet(ns / 1_000_000)
    }
}

/** Installs ThreadScope for plain JVM unit tests (no Android framework needed). */
public object ThreadScopeTesting {
    /**
     * Installs ThreadScope with the standard components, a main-thread detector that treats
     * the calling thread as "main", and the given clock. Thread sampling is off by default
     * so tests stay deterministic; call `JvmThreadMonitor.pollNow()` when needed.
     */
    public fun install(
        clock: ThreadScopeClock = ThreadScopeClock.System,
        mainThread: Thread = Thread.currentThread(),
        configure: ThreadScopeConfig.Builder.() -> Unit = {},
    ) {
        val config = ThreadScopeConfig.build {
            monitorThreads = false
            configure()
        }
        ThreadScope.install(ThreadScopeInstallations.standard(config, MainThreadDetector { mainThread }, clock))
    }

    public fun uninstall() {
        ThreadScope.shutdown()
    }
}

/**
 * JUnit 4 rule: installs ThreadScope before each test and shuts it down afterwards.
 *
 * ```
 * @get:Rule val threadScope = ThreadScopeRule()
 *
 * @Test fun tracesFetch() {
 *     ThreadScope.trace("fetch") { repo.fetch() }
 *     assertEquals(1, threadScope.events(EventType.TRACE_COMPLETED).size)
 * }
 * ```
 */
public class ThreadScopeRule(
    public val clock: ThreadScopeClock = ThreadScopeClock.System,
    private val configure: ThreadScopeConfig.Builder.() -> Unit = {},
) : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            ThreadScopeTesting.install(clock = clock, configure = configure)
            try {
                base.evaluate()
            } finally {
                ThreadScopeTesting.uninstall()
            }
        }
    }

    /** Retained events, optionally restricted to [types]. Session events are excluded. */
    public fun events(vararg types: EventType): List<ExecutionEvent> = ThreadScope.snapshot().filter {
        it.type != EventType.SESSION_STARTED && it.type != EventType.SESSION_STOPPED &&
            (types.isEmpty() || it.type in types)
    }
}
