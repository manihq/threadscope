@file:OptIn(ThreadScopeInternalApi::class)

package io.github.manihq.threadscope.integration

import app.cash.turbine.test
import io.github.manihq.threadscope.ThreadScope
import io.github.manihq.threadscope.ThreadScopeInternalApi
import io.github.manihq.threadscope.android.thread.JvmThreadMonitor
import io.github.manihq.threadscope.collector.BoundedEventCollector
import io.github.manihq.threadscope.event.Confidence
import io.github.manihq.threadscope.event.EventSource
import io.github.manihq.threadscope.event.EventType
import io.github.manihq.threadscope.spi.ThreadScopeInstallation
import io.github.manihq.threadscope.spi.MainThreadDetector
import io.github.manihq.threadscope.spi.ThreadScopeClock
import io.github.manihq.threadscope.ThreadScopeConfig
import io.github.manihq.threadscope.testing.ThreadScopeTesting
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ThreadMonitorTest {
    private var monitor: JvmThreadMonitor? = null

    /** Installs ThreadScope with thread monitoring and captures the monitor instance. */
    private fun install(configure: ThreadScopeConfig.Builder.() -> Unit = {}): JvmThreadMonitor {
        val main = Thread.currentThread()
        val config = ThreadScopeConfig.build {
            monitorThreads = true
            threadSamplingIntervalMs = 60_000 // effectively manual: tests call pollNow()
            configure()
        }
        ThreadScope.install(
            ThreadScopeInstallation(
                config = config,
                clock = ThreadScopeClock.System,
                mainThreadDetector = MainThreadDetector { main },
                collectorFactory = { cfg, clock -> BoundedEventCollector(cfg, clock) },
                threadMonitorFactory = { recorder, cfg, collector ->
                    JvmThreadMonitor(recorder, cfg, collector).also { monitor = it }
                },
            ),
        )
        return monitor!!
    }

    @After
    fun tearDown() = ThreadScopeTesting.uninstall()

    @Test
    fun snapshotContainsCurrentThreadAndIdentifiesMain() {
        install()
        val snapshot = ThreadScope.threads.snapshot()
        val me = snapshot.threads.single { it.id == currentThreadId() }
        assertTrue(me.isMainThread)
        assertEquals(Thread.currentThread().name, me.name)
        assertEquals(Thread.State.RUNNABLE, me.state)
        assertEquals(me, snapshot.mainThread)
        assertTrue(snapshot.threads.all { it.stackTrace == null })
    }

    @Test
    fun samplerRunsOnlyWhileSessionActiveAndEnabled() {
        val m = install()
        assertTrue(m.isSampling)
        assertTrue(ThreadScope.threads.snapshot().threads.any { it.name == JvmThreadMonitor.SAMPLER_THREAD_NAME && it.isThreadScopeThread })
        ThreadScope.stopSession()
        assertFalse(m.isSampling)
        ThreadScope.startSession()
        assertTrue(m.isSampling)
        ThreadScope.configure { monitorThreads = false }
        assertFalse(m.isSampling)
    }

    @Test
    fun firstPollIsABaselineWithoutLifecycleEvents() {
        val m = install()
        val existing = ThreadScope.threads.snapshot().threads.map { it.id }.toSet()
        m.pollNow()
        m.pollNow()
        assertTrue(threadEvents().none { it.type == EventType.THREAD_FIRST_SEEN && it.threadId in existing })
    }

    @Test
    fun threadAppearingAndDisappearingBetweenSamplesIsInferred() {
        val m = install()
        m.pollNow() // baseline (may already have run on the sampler thread)
        m.pollNow()

        val release = CountDownLatch(1)
        val worker = Thread({ release.await(10, TimeUnit.SECONDS) }, "short-lived-worker")
        worker.start()
        m.pollNow()

        val seen = threadEvents().single { it.type == EventType.THREAD_FIRST_SEEN && it.threadName == "short-lived-worker" }
        assertEquals(Confidence.INFERRED, seen.confidence)
        assertEquals(EventSource.THREAD_SAMPLER, seen.source)
        assertEquals(workerId(worker), seen.threadId)

        release.countDown()
        worker.join(5_000)
        m.pollNow()
        val gone = threadEvents().single { it.type == EventType.THREAD_NO_LONGER_SEEN && it.threadName == "short-lived-worker" }
        assertEquals(Confidence.INFERRED, gone.confidence)
        assertTrue(gone.monotonicNanos > seen.monotonicNanos)
    }

    @Test
    fun threadThatLivesBetweenSamplesIsNeverReported() {
        val m = install()
        m.pollNow()
        m.pollNow()
        val t = Thread({ }, "blink")
        t.start()
        t.join(5_000)
        m.pollNow()
        assertTrue("no fabricated events", threadEvents().none { it.threadName == "blink" })
    }

    @Test
    fun samplesArePublished() {
        val m = install()
        m.pollNow()
        assertNotNull(ThreadScope.threads.latestSample())
        val sample = runBlocking { withTimeout(5_000) { ThreadScope.threads.samples.first() } }
        assertTrue(sample.threads.isNotEmpty())
    }

    @Test
    fun observeEmitsFreshSnapshots() = runBlocking {
        install()
        val snapshots = withTimeout(5_000) { ThreadScope.threads.observe(intervalMillis = 50).take(2).toList() }
        assertEquals(2, snapshots.size)
        assertTrue(snapshots[1].capturedAtNanos > snapshots[0].capturedAtNanos)
    }

    @Test
    fun threadEventsFlowOnlyEmitsThreadEvents() = runTest {
        val m = install()
        m.pollNow()
        m.pollNow()
        m.events.test {
            ThreadScope.trace("not a thread event") { }
            val t = Thread({ Thread.sleep(200) }, "flow-worker")
            t.start()
            m.pollNow()
            var event = awaitItem()
            while (event.threadName != "flow-worker") {
                assertTrue(event.type.isThreadEvent) // unrelated JVM threads may also appear
                event = awaitItem()
            }
            assertEquals(EventType.THREAD_FIRST_SEEN, event.type)
            t.join()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun stackTracesCapturedOnlyWhenEnabled() {
        install { captureStackTraces = true; maxStackTraceDepth = 4 }
        val me = ThreadScope.threads.snapshot().threads.single { it.id == currentThreadId() }
        assertNotNull(me.stackTrace)
        assertTrue(me.stackTrace!!.size in 1..4)
    }

    private fun threadEvents() = ThreadScope.snapshot().filter { it.type.isThreadEvent }

    @Suppress("DEPRECATION")
    private fun currentThreadId(): Long = Thread.currentThread().id

    @Suppress("DEPRECATION")
    private fun workerId(t: Thread): Long = t.id
}
