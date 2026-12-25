package com.jarves.mh.v2arch.coordinator

import com.jarves.mh.runtime.AgyTextGuard

/**
 * Item 1: cleans streamed text so that nothing broken reaches a bubble. Stateful across deltas of one stream:
 * - a UTF-16 surrogate pair cut between two deltas is joined (the high half waits); a lone half is dropped;
 * - ANSI escape sequences (colours, cursor moves, OSC titles) are removed, even when cut between deltas;
 * - control characters, U+FFFD, BOM and zero-width characters go ([AgyTextGuard.sanitize]).
 * Byte-level UTF-8 cuts are joined earlier by the bridges' [com.jarves.mh.runtime.Utf8ChunkDecoder].
 */
class StreamSanitizer {
    private var carry = ""

    fun feed(delta: String): String {
        val s = carry + delta
        carry = ""
        if (s.isEmpty()) return s
        var end = s.length
        // A high surrogate at the very end waits for its low half.
        if (Character.isHighSurrogate(s[end - 1])) end--
        // An escape sequence still open at the end waits for its final byte (bounded).
        val esc = s.lastIndexOf('\u001B', end - 1)
        if (esc >= 0 && end - esc <= MAX_ESC && !escapeComplete(s, esc, end)) end = esc
        carry = s.substring(end)
        return clean(s.substring(0, end))
    }

    /** The end of the stream: whatever waits is dropped if it is an incomplete escape or a lone surrogate. */
    fun flush(): String {
        val c = carry
        carry = ""
        return if (c.isEmpty() || c[0] == '\u001B' || Character.isHighSurrogate(c[0])) "" else clean(c)
    }

    companion object {
        private const val MAX_ESC = 32
        private val CSI = Regex("""\u001B\[[0-9;?]*[ -/]*[@-~]""")
        private val OSC = Regex("""\u001B\][^\u0007\u001B]*(?:\u0007|\u001B\\)""")
        private val OTHER_ESC = Regex("""\u001B[@-Z\\-_]""")

        private fun escapeComplete(s: String, at: Int, end: Int): Boolean {
            val rest = s.substring(at, end)
            return CSI.find(rest)?.range?.first == 0 || OSC.find(rest)?.range?.first == 0 ||
                (rest.length >= 2 && rest[1] != '[' && rest[1] != ']')
        }

        /** Stateless clean of a complete piece of text. */
        fun clean(text: String): String {
            if (text.isEmpty()) return text
            var t = text
            if (t.indexOf('\u001B') >= 0) t = OTHER_ESC.replace(OSC.replace(CSI.replace(t, ""), ""), "")
            val b = StringBuilder(t.length)
            var i = 0
            while (i < t.length) {
                val c = t[i]
                when {
                    Character.isHighSurrogate(c) && i + 1 < t.length && Character.isLowSurrogate(t[i + 1]) -> {
                        b.append(c).append(t[i + 1]); i += 2; continue
                    }
                    Character.isSurrogate(c) -> Unit
                    else -> b.append(c)
                }
                i++
            }
            return AgyTextGuard.sanitize(b.toString())
        }
    }
}

/**
 * Item 1: keeps raw JSON payloads out of the answer text. A JSON object (or array of objects) that starts a line outside
 * a Markdown code fence is held until its brackets close, then:
 * - an engine payload (a tool call, a tool result, a stream frame: keys like type, tool, tool_use_id, arguments…) is
 *   dropped — it is plumbing, the tool card already shows the action;
 * - any other JSON is kept but wrapped in a json code fence, so it renders as code and nothing the agent wrote is lost.
 * Text that only looks like a bracket (« [lien](url) », « {voir plus bas} ») is released as soon as it cannot be JSON.
 */
class JsonBlockFilter {
    private var atLineStart = true
    private val linePrefix = StringBuilder()
    private var inFence = false
    private var holding = false
    private val buf = StringBuilder()
    private var depth = 0
    private var inStr = false
    private var esc = false
    private var sawFirst = false

    /** Payload blocks dropped so far (diagnostics only). */
    var droppedPayloads: Int = 0
        private set

    fun feed(text: String): String {
        val out = StringBuilder()
        for (c in text) {
            if (holding) hold(c, out) else plain(c, out)
        }
        return out.toString()
    }

    /** End of stream (or a tool starts): an unfinished block is released, unless it is an obvious payload start. */
    fun flush(): String {
        if (!holding) return ""
        val b = buf.toString()
        reset()
        return if (PAYLOAD_START.containsMatchIn(b)) { droppedPayloads++; "" } else b
    }

    private fun plain(c: Char, out: StringBuilder) {
        if (atLineStart && !inFence && (c == '{' || c == '[')) {
            holding = true; buf.setLength(0); buf.append(c); depth = 1; inStr = false; esc = false; sawFirst = false
            return
        }
        out.append(c)
        if (c == '\n') {
            if (linePrefix.trim().startsWith("```")) inFence = !inFence
            atLineStart = true; linePrefix.setLength(0)
            return
        }
        if (linePrefix.length < 8) linePrefix.append(c)
        if (!(c == ' ' || c == '\t')) atLineStart = false
    }

    private fun hold(c: Char, out: StringBuilder) {
        buf.append(c)
        if (inStr) {
            when {
                esc -> esc = false
                c == '\\' -> esc = true
                c == '"' -> inStr = false
            }
        } else {
            if (!sawFirst && !c.isWhitespace()) {
                sawFirst = true
                val opener = buf[0]
                val ok = c == '"' || c == '{' || c == '[' || c == '}' || c == ']' ||
                    (opener == '[' && (c.isDigit() || c == '-'))
                if (!ok) { release(out); return }
            }
            when (c) {
                '"' -> inStr = true
                '{', '[' -> depth++
                '}', ']' -> depth--
            }
            if (depth == 0) { decide(out); return }
        }
        if (buf.length > MAX_HOLD) release(out)
    }

    private fun decide(out: StringBuilder) {
        val b = buf.toString()
        reset()
        atLineStart = false
        linePrefix.setLength(0)
        if (!KEY.containsMatchIn(b)) { out.append(b); return }
        if (isPayload(b)) { droppedPayloads++; return }
        if (out.isNotEmpty() && out[out.length - 1] != '\n') out.append('\n')
        out.append("```json\n").append(b).append("\n```")
    }

    private fun release(out: StringBuilder) {
        val b = buf.toString()
        reset()
        // The released text is plain again: re-run it so a newline inside it updates the line state.
        atLineStart = false
        for (ch in b) plain(ch, out)
    }

    private fun reset() { holding = false; buf.setLength(0); depth = 0; inStr = false; esc = false; sawFirst = false }

    companion object {
        private const val MAX_HOLD = 256 * 1024
        private val KEY = Regex(""""[^"\n]{1,64}"\s*:""")
        private val PAYLOAD_KEYS = setOf(
            "tool", "tool_name", "toolname", "tool_use_id", "tool_call_id", "toolcallid", "call_id", "arguments", "input",
            "parameters", "function", "function_call", "tool_calls", "toolinput", "commandline", "absolutepath", "targetfile",
            "content_block", "delta", "session_id", "sessionid", "subtype", "stop_reason", "jsonrpc", "method",
        )
        private val FRAME_TYPE = Regex(
            """"type"\s*:\s*"(assistant|user|result|system|text|tool_use|tool_result|thinking|message_start|message_delta|""" +
                """message_stop|content_block_start|content_block_delta|content_block_stop|stream_event|error|function_call|""" +
                """function_call_output|reasoning|thought|tool_call|tool_call_update|agent_message_chunk)"""",
        )
        private val PAYLOAD_START = Regex("""^\s*[\[{]\s*\{?\s*"(type|tool|name|id|jsonrpc|method|role|event|session_id)"\s*:""")

        /** True when the JSON text is an engine frame: it names a tool / call / stream frame among its keys. */
        fun isPayload(json: String): Boolean {
            val keys = Regex(""""([^"\n]{1,64})"\s*:""").findAll(json).map { it.groupValues[1].lowercase() }.toList()
            if (keys.any { it in PAYLOAD_KEYS }) return true
            // {"type":"...", ...} frames of stream-json (assistant/result/system) and {"name":..,"args":..} calls.
            return ("type" in keys && FRAME_TYPE.containsMatchIn(json)) ||
                ("name" in keys && ("args" in keys || "arguments" in keys))
        }
    }
}
