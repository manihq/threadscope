package io.github.manihq.threadscope.collector

import io.github.manihq.threadscope.event.ErrorInfo
import io.github.manihq.threadscope.event.EventType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonLinesExporterTest {

    @Test
    fun encodesOneObjectPerLine() {
        val out = StringBuilder()
        JsonLinesExporter.write(listOf(TestEvents.event(id = 1), TestEvents.event(id = 2)), out)
        val lines = out.lines().filter { it.isNotEmpty() }
        assertEquals(2, lines.size)
        assertTrue(lines.all { it.startsWith("{\"id\":") && it.endsWith("}") })
    }

    @Test
    fun escapesStringsAndOmitsAbsentValues() {
        val json = JsonLinesExporter.encode(
            TestEvents.event(
                id = 5,
                type = EventType.TRACE_FAILED,
                operation = "say \"hi\"\n",
                metadata = mapOf("k" to "a\\b"),
                error = ErrorInfo("java.io.IOException", "tab\there"),
                durationNanos = 1_500,
            ),
        )
        assertTrue(json, json.contains("\"operation\":\"say \\\"hi\\\"\\n\""))
        assertTrue(json, json.contains("\"metadata\":{\"k\":\"a\\\\b\"}"))
        assertTrue(json, json.contains("\"error\":{\"type\":\"java.io.IOException\",\"message\":\"tab\\there\"}"))
        assertTrue(json, json.contains("\"durationNanos\":1500"))
        assertFalse(json, json.contains("coroutineId"))
        assertFalse(json, json.contains("parentTraceId"))
        assertFalse(json, json.contains("stackTrace"))
    }
}
