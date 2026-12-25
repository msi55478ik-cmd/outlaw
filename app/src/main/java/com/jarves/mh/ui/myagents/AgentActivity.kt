package com.jarves.mh.ui.myagents

/**
 * OUTLAW 0.2.0 D3 (Muse « Activité », Dot's log): the agent page's activity — one line per task, newest first, the running
 * one on top. The line is the person's own words for the task, cleaned of plumbing: never a tool id (`mcp__x__y`), a
 * stack trace or an exception, never a full path (its file name only). The sentence's verb comes from the strings
 * (« A travaillé sur… », « En cours : … »), so it is always a person's past tense, never the engine's words.
 */
object AgentActivity {
    data class Line(val title: String, val running: Boolean, val whenLabel: String, val projectId: String, val chatId: String, val startedAt: Long = 0L)

    /**
     * 0.2.0 (carried) « depuis 2 min »: whole minutes since [startedAt] at [now] (both epoch ms); 0 means « à l’instant »
     * (under a minute), null when the start is unknown. Minutes only, so the card changes at most once a minute.
     */
    fun sinceMinutes(startedAt: Long, now: Long): Int? = if (startedAt <= 0L) null else ((now - startedAt).coerceAtLeast(0L) / 60_000L).toInt()

    /** Milliseconds until the « depuis » label next changes (the next whole minute since [startedAt]). */
    fun msToNextMinute(startedAt: Long, now: Long): Long = 60_000L - ((now - startedAt).coerceAtLeast(0L) % 60_000L)

    private val TOOL_ID = Regex("""\bmcp__[A-Za-z0-9_\-]+""")
    private val TRACE_LINE = Regex("""^\s*(at\s+[\w$.<>]+\(.*\)|Caused by:.*|\.\.\.\s*\d+\s+more)\s*$""")
    private val EXCEPTION = Regex("""\b[\w.]*(Exception|Error|Throwable)\b(:.*)?""")
    private val PATH = Regex("""(?<![\w.])(/[\w.\-]+){2,}/?""")
    private val RAW_TOOLS = setOf("bash", "read", "write", "edit", "multiedit", "glob", "grep", "webfetch", "websearch", "notebookedit", "task")

    /** The person's task words, plumbing removed; blank when nothing human is left. */
    fun clean(raw: String): String {
        val lines = raw.replace("\r", "").lines().filterNot { TRACE_LINE.matches(it) }
        var t = lines.firstOrNull { it.isNotBlank() }.orEmpty().trim()
        t = TOOL_ID.replace(t, "")
        t = EXCEPTION.replace(t, "")
        t = PATH.replace(t) { m -> m.value.trimEnd('/').substringAfterLast('/') }
        t = t.replace(Regex("""\s{2,}"""), " ").trim().trim(':', '-', '·').trim()
        if (t.lowercase() in RAW_TOOLS) return ""
        return if (t.length > 80) t.take(79).trimEnd() + "…" else t
    }

    /** The page's lines: the running task first, then the rest as they came (newest first); unreadable ones are dropped. */
    fun lines(tasks: List<AgentTaskRowUi>): List<Line> = tasks
        .map { Line(clean(it.title), it.running, it.whenLabel, it.projectId, it.chatId, it.startedAt) }
        .filter { it.title.isNotBlank() }
        .sortedByDescending { it.running }
}
