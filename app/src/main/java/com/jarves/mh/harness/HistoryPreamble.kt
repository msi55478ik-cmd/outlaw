package com.jarves.mh.harness

/**
 * Edit / Retry (0.3, critique B1): the replaced turn is cut from the chat, the project files go
 * back to that turn's checkpoint, and agy starts a NEW conversation so it never sees the deleted
 * turn. The turns the person kept travel as this compact preamble instead. Pure logic, no Android.
 */
object HistoryPreamble {
    const val MAX_TOTAL_CHARS = 6_000
    const val MAX_TURN_CHARS = 700

    data class Turn(val fromUser: Boolean, val text: String)

    /**
     * Builds the preamble from the kept turns (oldest first). Empty turns are skipped. When the
     * whole history does not fit in [maxTotal], the oldest turns are dropped first and a line says so.
     * Returns null when there is nothing worth carrying.
     */
    fun build(turns: List<Turn>, maxTotal: Int = MAX_TOTAL_CHARS, maxTurn: Int = MAX_TURN_CHARS): String? {
        val lines = turns.mapNotNull { turn ->
            val text = turn.text.trim().replace(Regex("\\s+"), " ")
            if (text.isEmpty()) return@mapNotNull null
            val clipped = if (text.length > maxTurn) text.take(maxTurn - 1).trimEnd() + "…" else text
            (if (turn.fromUser) "User: " else "Assistant: ") + clipped
        }
        if (lines.isEmpty()) return null
        val kept = ArrayDeque<String>()
        var used = 0
        for (line in lines.asReversed()) {
            if (used + line.length + 1 > maxTotal && kept.isNotEmpty()) break
            kept.addFirst(line)
            used += line.length + 1
        }
        val dropped = lines.size - kept.size
        return buildString {
            appendLine("<earlier_conversation>")
            appendLine("This is a fresh session. The user edited or retried their last message, so the earlier turns are summarised here instead of being in your context. Treat them as background; the project files are back to how they were before the replaced message.")
            if (dropped > 0) appendLine("($dropped older turns omitted.)")
            kept.forEach { appendLine(it) }
            append("</earlier_conversation>")
        }
    }
}
