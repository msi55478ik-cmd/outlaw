package com.jarves.mh.runtime

/**
 * AGYCUT2 (1.4.2, Guest spec v2 bug fix 4): clean agy's streamed reply text.
 *
 * Bytes are already decoded across chunk boundaries by [Utf8ChunkDecoder] (a multi-byte character split between two
 * reads is never turned into U+FFFD). This guard removes what still leaks into the visible text:
 * - control characters (except newline and tab), U+FFFD replacement characters, BOM and zero-width characters;
 * - a stray framing fragment emitted right before a tool call (seen: `]$!]ϵ`, `점`): the last text delta before a tool
 *   is held back one event and dropped only when [isStrayFragment] says it is a short, space-less run with framing
 *   symbols or with letters of a script the reply has not used so far. Everything else is emitted unchanged, in order.
 */
internal class AgyTextGuard {
    private var held: String? = null
    private val seen = StringBuilder()

    /** A new delta: returns the text to show now (the previously held delta), and holds this one. */
    fun onText(delta: String): String? {
        val clean = sanitize(delta)
        val out = release()
        if (clean.isNotEmpty()) held = clean
        return out
    }

    /** A tool call starts: the held delta, unless it is a stray fragment (then it is dropped and null returned). */
    fun beforeTool(): String? {
        val h = held ?: return null
        held = null
        return if (isStrayFragment(h, seen)) null else h.also { seen.append(it) }
    }

    /** Anything else (a tool result, thinking, the end): the held delta as it is. */
    fun release(): String? {
        val h = held ?: return null
        held = null
        seen.append(h)
        return h
    }

    companion object {
        private val FRAMING = setOf('[', ']', '$', '^', '~', '|', '{', '}', '\\', '`', '<', '>', '#', '@')

        fun sanitize(s: String): String {
            if (s.isEmpty()) return s
            val b = StringBuilder(s.length)
            for (c in s) {
                when {
                    c == '\n' || c == '\t' -> b.append(c)
                    c == '\r' -> Unit
                    c.code < 0x20 || c.code in 0x7F..0x9F -> Unit
                    c == '\uFFFD' || c == '\uFEFF' || c in '\u200B'..'\u200D' || c == '\u2060' -> Unit
                    else -> b.append(c)
                }
            }
            return b.toString()
        }

        /**
         * A short (≤ 8 code points) run with no whitespace that carries a framing symbol, or a letter of a script the
         * reply so far ([before]) has not used. « Ok. », « Je lance : », « 확인 » in a Korean reply are kept.
         */
        fun isStrayFragment(fragment: String, before: CharSequence): Boolean {
            val f = fragment.trim()
            if (f.isEmpty()) return false
            if (f.codePointCount(0, f.length) > 8 || f.any { it.isWhitespace() }) return false
            if (f.any { it in FRAMING }) return true
            val scripts = f.codePoints().toArray().filter { Character.isLetter(it) }.map { Character.UnicodeScript.of(it) }.toSet()
            if (scripts.isEmpty()) return false
            val known = before.codePoints().toArray().filter { Character.isLetter(it) }.map { Character.UnicodeScript.of(it) }.toSet()
            return scripts.any { it != Character.UnicodeScript.LATIN && it !in known }
        }
    }
}
