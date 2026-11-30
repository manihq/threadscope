package io.github.manihq.threadscope.integration

import io.github.manihq.threadscope.ThreadScope
import io.github.manihq.threadscope.event.Confidence
import io.github.manihq.threadscope.event.EventType
import io.github.manihq.threadscope.event.ExecutionEvent
import io.github.manihq.threadscope.testing.FakeThreadScopeClock
import io.github.manihq.threadscope.testing.ThreadScopeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class TracingTest {
    private val clock = FakeThreadScopeClock()

    @get:Rule
    val threadScope = ThreadScopeRule(clock)

    @Test
    fun traceRecordsStartAndCompletionWithMonotonicDuration() {
        val result = ThreadScope.trace("Fetch User") {
            clock.advanceMillis(25)
            "user"
        }
        assertEquals("user", result)
        val (start, end) = threadScope.events()
        assertEquals(EventType.TRACE_STARTED, start.type)
        assertEquals(EventType.TRACE_COMPLETED, end.type)
        assertEquals("Fetch User", end.operation)
        assertEquals(start.traceId, end.traceId)
        assertEquals(25_000_000L, end.durationNanos)
        assertEquals(Confidence.OBSERVED, end.confidence)
        assertTrue(end.isMainThread) // the rule treats the test thread as main
        assertEquals(Thread.currentThread().name, end.threadName)
    }

    @Test
    fun nestedTracesFormParentChildTree() {
        ThreadScope.trace("Load Dashboard") {
            ThreadScope.trace("Fetch Profile") { }
            ThreadScope.trace("Fetch Settings") {
                ThreadScope.trace("Read Cache") { }
            }
        }
        val starts = threadScope.events(EventType.TRACE_STARTED).associateBy { it.operation }
        val root = starts.getValue("Load Dashboard")
        assertEquals(ExecutionEvent.NO_ID, root.parentTraceId)
        assertEquals(root.traceId, starts.getValue("Fetch Profile").parentTraceId)
        assertEquals(root.traceId, starts.getValue("Fetch Settings").parentTraceId)
        assertEquals(starts.getValue("Fetch Settings").traceId, starts.getValue("Read Cache").parentTraceId)
        assertTrue(starts.values.all { it.rootTraceId == root.traceId })
        assertNull("stack must be empty after the outermost trace", ThreadScope.captureContext())
    }

    @Test
    fun failuresAreRecordedAndRethrownUnchanged() {
        val boom = IOException("disk on fire")
        try {
            ThreadScope.trace("Write File") {
                clock.advanceMillis(3)
                throw boom
            }
            fail("expected exception")
        } catch (e: IOException) {
            assertSame(boom, e)
        }
        val failed = threadScope.events(EventType.TRACE_FAILED).single()
        assertEquals("java.io.IOException", failed.error?.type)
        assertEquals("disk on fire", failed.error?.message)
        assertEquals(3_000_000L, failed.durationNanos)
        assertTrue(threadScope.events(EventType.TRACE_COMPLETED).isEmpty())
    }

    @Test
    fun metadataIsCopiedDefensively() {
        val meta = HashMap<String, String>().apply { put("userId", "7") }
        ThreadScope.trace("op", meta) { meta["userId"] = "mutated" }
        assertEquals("7", threadScope.events(EventType.TRACE_STARTED).single().metadata["userId"])
    }

    @Test
    fun wrapPropagatesContextAndRecordsObservedThreadTransition() {
        val executor = Executors.newSingleThreadExecutor { Thread(it, "io-worker") }
        try {
            ThreadScope.trace("Parent") {
                val task = ThreadScope.wrap(Runnable { ThreadScope.trace("Child") { } })
                executor.submit(task).get(5, TimeUnit.SECONDS)
            }
        } finally {
            executor.shutdown()
        }
        val parent = threadScope.events(EventType.TRACE_STARTED).single { it.operation == "Parent" }
        val child = threadScope.events(EventType.TRACE_STARTED).single { it.operation == "Child" }
        val transition = threadScope.events(EventType.THREAD_TRANSITION).single()

        assertEquals(parent.traceId, child.parentTraceId)
        assertEquals("io-worker", child.threadName)
        assertFalse(child.isMainThread)
        assertEquals(child.traceId, transition.traceId)
        assertEquals(Confidence.OBSERVED, transition.confidence)
        assertEquals(parent.threadName, transition.metadata["fromThreadName"])
        assertEquals("io-worker", transition.threadName)
    }

    @Test
    fun unwrappedWorkOnAnotherThreadIsNotLinked() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            ThreadScope.trace("Parent") {
                executor.submit { ThreadScope.trace("Orphan") { } }.get(5, TimeUnit.SECONDS)
            }
        } finally {
            executor.shutdown()
        }
        val orphan = threadScope.events(EventType.TRACE_STARTED).single { it.operation == "Orphan" }
        assertEquals("ThreadScope never guesses cross-thread parents", ExecutionEvent.NO_ID, orphan.parentTraceId)
        assertTrue(threadScope.events(EventType.THREAD_TRANSITION).isEmpty())
    }

    @Test
    fun continueTraceOnSameThreadDoesNotRecordTransition() {
        val ctx = ThreadScope.trace("Outer") { ThreadScope.captureContext() }
        assertNotNull(ctx)
        ThreadScope.continueTrace(ctx) { ThreadScope.trace("Later") { } }
        val later = threadScope.events(EventType.TRACE_STARTED).single { it.operation == "Later" }
        assertEquals(ctx!!.traceId, later.parentTraceId)
        assertTrue(threadScope.events(EventType.THREAD_TRANSITION).isEmpty())
    }

    @Test
    fun concurrentTracingKeepsPerThreadTreesIntact() {
        val threads = 8
        val iterations = 200
        ThreadScope.configure { eventBufferCapacity = 20_000 } // 6,400 events must all be retained
        val pool = Executors.newFixedThreadPool(threads)
        val done = CountDownLatch(threads)
        repeat(threads) { t ->
            pool.execute {
                repeat(iterations) { i ->
                    ThreadScope.trace("outer-$t-$i") { ThreadScope.trace("inner-$t-$i") { } }
                }
                done.countDown()
            }
        }
        assertTrue(done.await(30, TimeUnit.SECONDS))
        pool.shutdown()

        val starts = threadScope.events(EventType.TRACE_STARTED)
        assertEquals(threads * iterations * 2, starts.size)
        assertEquals(starts.size, threadScope.events(EventType.TRACE_COMPLETED).size)
        val byOp = starts.associateBy { it.operation }
        for (t in 0 until threads) for (i in 0 until iterations) {
            val outer = byOp.getValue("outer-$t-$i")
            val inner = byOp.getValue("inner-$t-$i")
            assertEquals(outer.traceId, inner.parentTraceId)
            assertEquals(outer.threadId, inner.threadId)
        }
        assertEquals(starts.size, starts.map { it.traceId }.toSet().size)
    }

    @Test
    fun stackTracesOnlyWhenEnabled() {
        ThreadScope.trace("no-stack") { }
        assertNull(threadScope.events(EventType.TRACE_STARTED).single().stackTrace)

        ThreadScope.configure { captureStackTraces = true; maxStackTraceDepth = 5 }
        ThreadScope.trace("with-stack") { }
        val frames = threadScope.events(EventType.TRACE_STARTED).single { it.operation == "with-stack" }.stackTrace
        assertNotNull(frames)
        assertTrue(frames!!.size in 1..5)
        assertTrue(frames.first(), frames.first().contains("TracingTest"))
    }

    @Test
    fun disabledConfigRecordsNothingButStillRunsBlocks() {
        ThreadScope.configure { enabled = false }
        assertEquals(7, ThreadScope.trace("ignored") { 7 })
        assertTrue(threadScope.events(EventType.TRACE_STARTED).isEmpty())
    }
}
