package com.jarves.mh.ui

import com.jarves.mh.runtime.Utf8ChunkDecoder

/**
 * C2 (whole-app audit, MUST): a terminal command's live output, bounded. The terminal used to keep ALL output in a
 * StringBuilder and re-sanitise all of it on every 16 KB chunk (unbounded memory + quadratic CPU, an OOM on a long
 * build), and decoded each chunk alone, so an accent split across two reads became garbage.
 *
 * Now: bytes go through [Utf8ChunkDecoder]; only the NEW text is sanitised (an escape sequence or a [marker] cut by the
 * chunk boundary is held back until the next chunk); the visible text keeps only the last [max] characters.
 * With a [marker] (the project terminal's « cwd » line), the text before it is the visible output and the text after
 * it is kept apart (small) in [afterMarker].
 */
internal class TerminalOutputBuffer(
    private val max: Int,
    private val marker: String? = null,
    private val holdBackMax: Int = 512,
) {
    private val decoder = Utf8ChunkDecoder()
    private val visible = StringBuilder()
    private var pending = ""
    private val after = StringBuilder()

    /** True once [marker] was seen: what follows it is in [afterMarker], not in [text]. */
    var markerSeen: Boolean = false
        private set

    fun append(bytes: ByteArray, count: Int) = appendText(decoder.decode(bytes, count))

    fun appendText(decoded: String) {
        if (decoded.isEmpty()) return
        if (markerSeen) {
            if (after.length < AFTER_MARKER_MAX) after.append(decoded.take(AFTER_MARKER_MAX - after.length))
            return
        }
        var text = pending + decoded
        pending = ""
        val m = marker
        if (m != null) {
            val at = text.indexOf(m)
            if (at >= 0) {
                markerSeen = true
                after.append(text.substring(at + m.length).take(AFTER_MARKER_MAX))
                text = text.substring(0, at)
                // The text before the marker is complete: no escape can continue past it.
                push(text)
                return
            }
            val keep = markerPrefixAtEnd(text, m)
            if (keep > 0) {
                pending = text.takeLast(keep)
                text = text.dropLast(keep)
            }
        }
        val esc = incompleteEscapeStart(text)
        if (esc >= 0) {
            pending = text.substring(esc) + pending
            text = text.substring(0, esc)
        }
        push(text)
    }

    /** Ends the stream: whatever was held back is shown (sanitised) too. */
    fun finish() {
        if (pending.isNotEmpty() && !markerSeen) push(pending)
        pending = ""
    }

    /** The visible output (sanitised), at most [max] characters: the end of it. */
    fun text(): String = if (visible.length <= max) visible.toString() else visible.substring(visible.length - max)

    /** The last [n] visible characters (prompt detection, preview URL), without copying the whole output. */
    fun recent(n: Int): String = visible.substring((visible.length - n).coerceAtLeast(0))

    /** What came after [marker] (at most a few KB). */
    fun afterMarker(): String = after.toString()

    private fun push(raw: String) {
        if (raw.isEmpty()) return
        visible.append(sanitizeTerminalOutput(raw))
        // Amortised: trim only once the buffer is a quarter over the cap.
        if (visible.length > max + max / 4) visible.delete(0, visible.length - max)
    }

    /** Length of the longest suffix of [text] that is a (proper) prefix of [m]. */
    private fun markerPrefixAtEnd(text: String, m: String): Int {
        var k = minOf(m.length - 1, text.length)
        while (k > 0) {
            if (text.regionMatches(text.length - k, m, 0, k)) return k
            k--
        }
        return 0
    }

    /** Index of an escape sequence the chunk boundary cut (to hold back), or -1. */
    private fun incompleteEscapeStart(text: String): Int {
        val e = text.lastIndexOf('\u001B')
        if (e < 0 || text.length - e > holdBackMax) return -1
        val rest = text.substring(e)
        // Code critic r1 N6: a two-character escape (ESC =, ESC 7, ESC M…) is already complete; only CSI/OSC/charset/DCS
        // and the three-character ESC # / % / * / + introducers can still be waiting for their end.
        if (rest.length >= 2 && rest[1] !in "[]()P#%*+") return -1
        // Code critic r3 S2: an ESC ( ) * + # % sequence is over once a byte past its intermediates has come, known to
        // ANSI_TERMINAL_SEQUENCE (then removed) or not (then shown): it never holds back the output after it.
        if (rest.length >= 2 && rest[1] in "()*+#%") return if (rest.substring(2).all { it in ' '..'/' }) e else -1
        val complete = ANSI_TERMINAL_SEQUENCE.find(rest)?.range?.first == 0
        return if (complete) -1 else e
    }

    companion object {
        const val AFTER_MARKER_MAX = 4_096
    }
}
