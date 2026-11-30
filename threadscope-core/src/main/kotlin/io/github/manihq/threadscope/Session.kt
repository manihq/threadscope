package io.github.manihq.threadscope

/** A monitoring session. Events are only recorded while a session is active. */
public class Session(
    /** Process-unique session identifier (never 0). */
    public val id: Long,
    public val name: String?,
    public val startedAtMillis: Long,
    public val startedAtNanos: Long,
) {
    override fun toString(): String = "Session(id=$id, name=$name)"
}
