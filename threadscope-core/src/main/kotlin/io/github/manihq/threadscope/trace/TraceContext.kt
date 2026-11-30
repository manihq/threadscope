package io.github.manihq.threadscope.trace

/**
 * An immutable handle to a running trace, used to continue it on another thread.
 *
 * Obtain one with `ThreadScope.captureContext()` and resume it with
 * `ThreadScope.continueTrace(context) { ... }` or `ThreadScope.wrap(runnable)`.
 * Holding a context does not keep the trace open and does not retain application objects.
 */
public interface TraceContext {
    public val traceId: Long
    public val rootTraceId: Long
    public val operationName: String
    /** Thread on which the trace was started. */
    public val threadId: Long
    public val threadName: String
}
