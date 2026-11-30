package io.github.manihq.threadscope.collector

import io.github.manihq.threadscope.event.ExecutionEvent

/**
 * Dependency-free JSON Lines encoder: one JSON object per event, one event per line.
 *
 * ```
 * File(context.filesDir, "threadscope.jsonl").bufferedWriter().use { out ->
 *     JsonLinesExporter.write(ThreadScope.snapshot(), out)
 * }
 * ```
 * Absent identifiers and durations are omitted rather than written as sentinel values.
 */
public object JsonLinesExporter {

    /** Writes [events] to [out], one line each. Does not close [out]. */
    public fun write(events: Iterable<ExecutionEvent>, out: Appendable) {
        val sb = StringBuilder(256)
        for (event in events) {
            sb.setLength(0)
            encode(event, sb)
            out.append(sb).append('\n')
        }
    }

    /** Encodes a single event as one JSON object without a trailing newline. */
    public fun encode(event: ExecutionEvent): String = StringBuilder(256).also { encode(event, it) }.toString()

    private fun encode(e: ExecutionEvent, sb: StringBuilder) {
        sb.append('{')
        sb.num("id", e.id, first = true)
        sb.num("sessionId", e.sessionId)
        sb.str("type", e.type.name)
        sb.str("source", e.source.name)
        sb.str("confidence", e.confidence.name)
        sb.num("wallClockMillis", e.wallClockMillis)
        sb.num("monotonicNanos", e.monotonicNanos)
        sb.optId("traceId", e.traceId)
        sb.optId("parentTraceId", e.parentTraceId)
        sb.optId("rootTraceId", e.rootTraceId)
        sb.num("threadId", e.threadId)
        sb.str("threadName", e.threadName)
        sb.append(",\"isMainThread\":").append(e.isMainThread)
        sb.optId("coroutineId", e.coroutineId)
        sb.optId("parentCoroutineId", e.parentCoroutineId)
        e.dispatcher?.let { sb.str("dispatcher", it) }
        e.operation?.let { sb.str("operation", it) }
        if (e.durationNanos != ExecutionEvent.NO_DURATION) sb.num("durationNanos", e.durationNanos)
        if (e.metadata.isNotEmpty()) {
            sb.append(",\"metadata\":{")
            var first = true
            for ((k, v) in e.metadata) {
                if (!first) sb.append(',')
                first = false
                sb.quoted(k).append(':').quoted(v)
            }
            sb.append('}')
        }
        e.error?.let { err ->
            sb.append(",\"error\":{\"type\":").quoted(err.type)
            err.message?.let { sb.append(",\"message\":").quoted(it) }
            sb.append('}')
        }
        e.stackTrace?.let { frames ->
            sb.append(",\"stackTrace\":[")
            frames.forEachIndexed { i, f ->
                if (i > 0) sb.append(',')
                sb.quoted(f)
            }
            sb.append(']')
        }
        sb.append('}')
    }

    private fun StringBuilder.num(key: String, value: Long, first: Boolean = false) {
        if (!first) append(',')
        quoted(key).append(':').append(value)
    }

    private fun StringBuilder.optId(key: String, value: Long) {
        if (value != ExecutionEvent.NO_ID) num(key, value)
    }

    private fun StringBuilder.str(key: String, value: String) {
        append(',').quoted(key).append(':').quoted(value)
    }

    private fun StringBuilder.quoted(value: String): StringBuilder {
        append('"')
        for (c in value) {
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c < ' ' -> append("\\u").append(String.format("%04x", c.code))
                else -> append(c)
            }
        }
        return append('"')
    }
}
