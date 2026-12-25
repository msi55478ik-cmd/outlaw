package com.jarves.mh.outlaw.tool

/**
 * Head + tail clipping for every tool output (MASTER_SPEC 7.10): a test run, a build log or a grep flood must never
 * enter the transcript (or the 4G request) whole. The head shows the command's start, the tail its verdict.
 */
object OutputClip {
    const val DEFAULT_MAX_CHARS = 12_000

    /** [text] unchanged when it fits, else its first part and its last part around one marker line. */
    fun clip(text: String, maxChars: Int = DEFAULT_MAX_CHARS, headShare: Double = 0.35): String {
        if (text.length <= maxChars) return text
        val budget = (maxChars - 80).coerceAtLeast(40)
        val headLen = snapBack(text, (budget * headShare).toInt())
        val tailStart = snapForward(text, text.length - (budget - headLen))
        val omitted = text.substring(headLen, tailStart)
        val lines = omitted.count { it == '\n' }
        return text.substring(0, headLen) +
            "\n… [${omitted.length} chars, $lines lines omitted] …\n" +
            text.substring(tailStart)
    }

    /** The last [maxLines] lines (a background process log, a long test tail). */
    fun tailLines(text: String, maxLines: Int): String {
        val lines = text.split('\n')
        if (lines.size <= maxLines) return text
        return "… [${lines.size - maxLines} lines omitted] …\n" + lines.takeLast(maxLines).joinToString("\n")
    }

    /** One line for the chat: the first non-blank line, cut to [max] chars. */
    fun oneLine(text: String, max: Int = 120): String {
        val line = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        return if (line.length <= max) line else line.take(max - 1) + "…"
    }

    private fun snapBack(text: String, at: Int): Int {
        val nl = text.lastIndexOf('\n', at.coerceIn(0, text.length - 1))
        return if (nl > at / 2) nl + 1 else at.coerceIn(0, text.length)
    }

    private fun snapForward(text: String, at: Int): Int {
        val from = at.coerceIn(0, text.length)
        val nl = text.indexOf('\n', from)
        return if (nl in from until (from + 200).coerceAtMost(text.length)) nl + 1 else from
    }

    // ---- beta3 (Guest 2026-10-24 15:54 PDT, chantier 3b): smart truncation by lines ----

    const val SMART_HEAD_LINES = 80
    const val SMART_ERROR_LINES = 30
    const val SMART_TAIL_LINES = 120
    /** One kept line longer than this is cut in its middle (a minified bundle line must not refill the budget). */
    const val SMART_LINE_CHARS = 400
    /** The lines a reader of a build or a test log needs, wherever they sit (Guest's regex). */
    val ERROR_LINE: Regex = Regex("""error:|FAILED|Exception|^e: """)

    /**
     * Instead of a hard cut at [maxChars]: the first [SMART_HEAD_LINES] lines, the first [SMART_ERROR_LINES] error lines
     * found in between ([ERROR_LINE]), and the last [SMART_TAIL_LINES] lines — kept once each, in their order, every gap
     * shown as « … N lignes omises … ». Text that fits is returned as is. A result still far over the budget (very long
     * lines) gets the char clip as a last guard.
     */
    fun smartClip(text: String, maxChars: Int): String {
        if (maxChars <= 0 || text.length <= maxChars) return text
        val lines = text.split('\n')
        val n = lines.size
        val keep = java.util.TreeSet<Int>()
        (0 until minOf(SMART_HEAD_LINES, n)).forEach { keep += it }
        (maxOf(0, n - SMART_TAIL_LINES) until n).forEach { keep += it }
        var errors = 0
        for (i in lines.indices) {
            if (errors >= SMART_ERROR_LINES) break
            if (i in keep) continue
            if (ERROR_LINE.containsMatchIn(lines[i])) { keep += i; errors++ }
        }
        val out = StringBuilder()
        var prev = -1
        for (i in keep) {
            if (i > prev + 1) out.append("… ").append(i - prev - 1).append(" lignes omises …\n")
            val line = lines[i]
            out.append(if (line.length <= SMART_LINE_CHARS) line else line.take(SMART_LINE_CHARS / 2) + " [… ${line.length - SMART_LINE_CHARS} chars cut] " + line.takeLast(SMART_LINE_CHARS / 2))
            if (i < n - 1) out.append('\n')
            prev = i
        }
        if (prev < n - 1) out.append("… ").append(n - 1 - prev).append(" lignes omises …\n")
        val smart = out.toString()
        return if (smart.length > maxChars * 2) clip(smart, maxChars * 2) else smart
    }
}
