package io.github.manihq.threadscope.collector

import io.github.manihq.threadscope.event.Confidence
import io.github.manihq.threadscope.event.ErrorInfo
import io.github.manihq.threadscope.event.EventSource
import io.github.manihq.threadscope.event.EventType
import io.github.manihq.threadscope.event.ExecutionEvent
import java.util.concurrent.atomic.AtomicLong

internal object TestEvents {
    private val ids = AtomicLong()

    fun event(
        id: Long = ids.incrementAndGet(),
        type: EventType = EventType.TRACE_STARTED,
        rootTraceId: Long = id,
        monotonicNanos: Long = 0,
        operation: String? = "op",
        metadata: Map<String, String> = emptyMap(),
        error: ErrorInfo? = null,
        durationNanos: Long = ExecutionEvent.NO_DURATION,
        stackTrace: List<String>? = null,
    ): ExecutionEvent = ExecutionEvent(
        id = id,
        sessionId = 1,
        type = type,
        source = EventSource.MANUAL_TRACE,
        confidence = Confidence.OBSERVED,
        wallClockMillis = 1_700_000_000_000,
        monotonicNanos = monotonicNanos,
        traceId = rootTraceId,
        parentTraceId = ExecutionEvent.NO_ID,
        rootTraceId = rootTraceId,
        threadId = 7,
        threadName = "worker",
        isMainThread = false,
        coroutineId = ExecutionEvent.NO_ID,
        parentCoroutineId = ExecutionEvent.NO_ID,
        dispatcher = null,
        operation = operation,
        durationNanos = durationNanos,
        metadata = metadata,
        error = error,
        stackTrace = stackTrace,
    )
}
