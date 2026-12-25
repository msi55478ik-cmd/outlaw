package com.jarves.mh.harness

/**
 * A 3-5 word chat title like ChatGPT/Claude (minor 3), from one low-effort side call after the
 * first answer. Pure: the prompt and a tolerant cleaner. Any failure keeps the prompt-cut title.
 */
object ChatTitles {
    const val MAX_CHARS = 48
    const val MAX_WORDS = 7
    private const val QUOTE_CHARS = "\"'`«»“”‘’*#_"

    fun prompt(firstMessage: String, firstAnswer: String, french: Boolean): String = buildString {
        appendLine("Give this conversation a short title of 3 to 5 words, in ${if (french) "French" else "the language of the message"}.")
        appendLine("Reply with the title only: no quotes, no punctuation at the end, no explanation. Do not use any tool.")
        appendLine()
        appendLine("<message>")
        appendLine(firstMessage.take(1_500))
        appendLine("</message>")
        appendLine("<answer_start>")
        appendLine(firstAnswer.take(800))
        append("</answer_start>")
    }

    /** The title from agy's answer, or null when it gave nothing usable. */
    fun clean(answer: String): String? {
        val line = answer.lineSequence().map(String::trim).firstOrNull { it.isNotEmpty() } ?: return null
        var title = line.replace(Regex("^(titre|title)\\s*:\\s*", RegexOption.IGNORE_CASE), "")
            .trim { it.isWhitespace() || it in QUOTE_CHARS }
            .trimEnd('.', '!', '?', ':', ';', ',')
            .replace(Regex("\\s+"), " ")
            .trim()
        if (title.isEmpty()) return null
        val words = title.split(' ')
        if (words.size > MAX_WORDS) title = words.take(5).joinToString(" ")
        if (title.length > MAX_CHARS) title = title.take(MAX_CHARS - 1).trimEnd() + "…"
        return title.replaceFirstChar { it.uppercase() }
    }
}
