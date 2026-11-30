package io.github.manihq.threadscope.internal

import io.github.manihq.threadscope.event.Confidence
import io.github.manihq.threadscope.event.ErrorInfo
import io.github.manihq.threadscope.event.EventSource
import io.github.manihq.threadscope.event.EventType
import io.github.manihq.threadscope.event.ExecutionEvent
import io.github.manihq.threadscope.trace.TraceContext

/** A trace that has begun and not yet ended. Lives on its thread's trace stack. */
internal class TraceToken(
    override val traceId: Long,
    val parentTraceId: Long,
    override val rootTraceId: Long,
    override val operationName: String,
    override val threadId: Long,
    override val threadName: String,
    val isMainThread: Boolean,
    val startNanos: Long,
    val generation: Int,
) : TraceContext {
    override fun toString(): String = "TraceContext(trace=$traceId, operation=$operationName, thread=$threadName)"

    companion object {
        /** Returned when recording is off. Ending it is free. */
        val NOOP = TraceToken(0, 0, 0, "", 0, "", false, 0, -1)
    }
}

/**
 * Synchronous tracing engine.
 *
 * Each thread keeps a small stack of [TraceContext]s: real traces started on that thread
 * plus contexts propagated from other threads by `continueTrace`. The top of the stack is
 * the parent of the next trace. Because the stack is thread-local, a trace's parent is
 * always either an enclosing trace on the same thread or an explicitly propagated context
 * — ThreadScope never guesses relationships across threads.
 */
internal object Tracer {
    private const val MAX_MESSAGE_LENGTH = 256
    private const val INTERNAL_PACKAGE = "io.github.manihq.threadscope.internal."
    private const val FACADE_CLASS = "io.github.manihq.threadscope.ThreadScope"
    private const val META_FROM_THREAD_ID = "fromThreadId"
    private const val META_FROM_THREAD_NAME = "fromThreadName"
    private const val META_PARENT_OPERATION = "parentOperation"

    private val stacks: ThreadLocal<ArrayList<TraceContext>> = ThreadLocal.withInitial { ArrayList(8) }

    @Suppress("DEPRECATION") // Thread.getId(): correct on all supported Android versions.
    fun begin(runtime: Runtime, name: String, metadata: Map<String, String>): TraceToken {
        val recorder = runtime.recorder
        if (!recorder.isRecording) return TraceToken.NOOP
        val thread = Thread.currentThread()
        val threadId = thread.id
        val threadName = thread.name
        val isMain = recorder.isMainThread(thread)
        val stack = stacks.get()
        val parent = stack.lastOrNull()
        val traceId = Ids.nextTraceId()
        val parentId = parent?.traceId ?: ExecutionEvent.NO_ID
        val rootId = parent?.rootTraceId ?: traceId
        val safeMetadata = if (metadata.isEmpty()) emptyMap() else metadata.toMap()

        if (parent != null && parent.threadId != threadId) {
            recorder.recordInternal(
                type = EventType.THREAD_TRANSITION,
                source = EventSource.MANUAL_TRACE,
                confidence = Confidence.OBSERVED,
                threadId = threadId,
                threadName = threadName,
                isMainThread = isMain,
                operation = name,
                traceId = traceId,
                parentTraceId = parentId,
                rootTraceId = rootId,
                metadata = mapOf(
                    META_FROM_THREAD_ID to parent.threadId.toString(),
                    META_FROM_THREAD_NAME to parent.threadName,
                    META_PARENT_OPERATION to parent.operationName,
                ),
            )
        }

        val stackTrace = if (runtime.config.captureStackTraces) captureStack(runtime.config.maxStackTraceDepth) else null
        val start = runtime.clock.nanoTime()
        recorder.recordInternal(
            type = EventType.TRACE_STARTED,
            source = EventSource.MANUAL_TRACE,
            confidence = Confidence.OBSERVED,
            threadId = threadId,
            threadName = threadName,
            isMainThread = isMain,
            operation = name,
            traceId = traceId,
            parentTraceId = parentId,
            rootTraceId = rootId,
            metadata = safeMetadata,
            monotonicNanos = start,
            stackTrace = stackTrace,
        )
        val token = TraceToken(traceId, parentId, rootId, name, threadId, threadName, isMain, start, runtime.generation)
        stack.add(token)
        return token
    }

    fun end(runtime: Runtime, token: TraceToken, failure: Throwable?) {
        if (token === TraceToken.NOOP) return
        val end = runtime.clock.nanoTime()
        removeFromStack(token)
        // The SDK was re-installed while this trace was running; its start belongs to another runtime.
        if (token.generation != runtime.generation) return
        runtime.recorder.recordInternal(
            type = if (failure == null) EventType.TRACE_COMPLETED else EventType.TRACE_FAILED,
            source = EventSource.MANUAL_TRACE,
            confidence = Confidence.OBSERVED,
            threadId = token.threadId,
            threadName = token.threadName,
            isMainThread = token.isMainThread,
            operation = token.operationName,
            traceId = token.traceId,
            parentTraceId = token.parentTraceId,
            rootTraceId = token.rootTraceId,
            durationNanos = end - token.startNanos,
            monotonicNanos = end,
            error = failure?.let { ErrorInfo(it.javaClass.name, it.message?.take(MAX_MESSAGE_LENGTH)) },
        )
    }

    /** Innermost context on the current thread, or `null`. */
    fun current(): TraceContext? = stacks.get().lastOrNull()

    /** Makes [context] the parent of traces started on this thread until [pop] is called. */
    fun push(context: TraceContext) {
        stacks.get().add(context)
    }

    fun pop(context: TraceContext) {
        removeFromStack(context)
    }

    private fun removeFromStack(context: TraceContext) {
        val stack = stacks.get()
        val last = stack.size - 1
        if (last >= 0 && stack[last] === context) {
            stack.removeAt(last)
            return
        }
        // Unbalanced usage (should not happen with the inline APIs). Remove by identity.
        for (i in last downTo 0) {
            if (stack[i] === context) {
                stack.removeAt(i)
                return
            }
        }
    }

    private fun captureStack(maxDepth: Int): List<String> {
        val frames = Throwable().stackTrace
        val out = ArrayList<String>(minOf(maxDepth, frames.size))
        for (frame in frames) {
            val cls = frame.className
            if (cls.startsWith(INTERNAL_PACKAGE) || cls == FACADE_CLASS || cls.startsWith("$FACADE_CLASS\$")) continue
            out.add(frame.toString())
            if (out.size == maxDepth) break
        }
        return out
    }
}
