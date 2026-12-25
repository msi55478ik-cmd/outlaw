package com.jarves.mh.outlaw.provider.sse

import java.io.InputStream
import java.io.Reader
import java.io.InputStreamReader

/** One dispatched server-sent event (WHATWG HTML §9.2). [data] is the joined `data:` lines. */
data class SseEvent(val event: String?, val data: String, val id: String?) {
    /** OpenAI-style end marker (`data: [DONE]`). */
    val isDone: Boolean get() = data == "[DONE]"
}

/**
 * Incremental SSE parser (H2, NATIVE_HARNESS §7.1). Written for flaky 4G:
 * - lines end in LF, CRLF or a lone CR, and a CRLF split across two reads is still one line end;
 * - `:` comment lines (keep-alives) are skipped; `event:`, `data:`, `id:` and `retry:` fields are honoured;
 * - an event is dispatched only on its blank line, so an event cut by a dropped connection is never half-delivered
 *   ([pendingPartial] tells the caller something was cut);
 * - [lastEventId] survives for a resume (`Last-Event-ID`), and [retryMs] keeps the server's reconnect hint.
 * Pure Kotlin, no Android: the provider feeds it chars from the HTTP body.
 */
class SseParser {
    private val line = StringBuilder()
    private val data = StringBuilder()
    private var hasData = false
    private var eventName: String? = null
    private var sawCr = false
    private var fieldsInEvent = false

    var lastEventId: String? = null
        private set
    var retryMs: Long? = null
        private set

    /** True when the stream stopped in the middle of an event (fields read, no blank line yet). */
    val pendingPartial: Boolean get() = fieldsInEvent || line.isNotEmpty()

    /** Feeds [count] chars from [buf]; returns the events completed by them, in order. */
    fun feed(buf: CharArray, offset: Int = 0, count: Int = buf.size): List<SseEvent> {
        val out = ArrayList<SseEvent>(2)
        for (i in offset until offset + count) {
            val c = buf[i]
            if (sawCr) {
                sawCr = false
                if (c == '\n') continue
            }
            when (c) {
                '\r' -> { sawCr = true; endLine(out) }
                '\n' -> endLine(out)
                else -> line.append(c)
            }
        }
        return out
    }

    fun feed(text: String): List<SseEvent> = text.toCharArray().let { feed(it, 0, it.size) }

    private fun endLine(out: MutableList<SseEvent>) {
        val l = line.toString()
        line.setLength(0)
        if (l.isEmpty()) {
            dispatch(out)
            return
        }
        if (l[0] == ':') return
        val colon = l.indexOf(':')
        val field = if (colon < 0) l else l.substring(0, colon)
        var value = if (colon < 0) "" else l.substring(colon + 1)
        if (value.startsWith(' ')) value = value.substring(1)
        when (field) {
            "data" -> {
                if (hasData) data.append('\n')
                data.append(value)
                hasData = true
                fieldsInEvent = true
            }
            "event" -> { eventName = value; fieldsInEvent = true }
            "id" -> if (!value.contains('\u0000')) { lastEventId = value; fieldsInEvent = true }
            "retry" -> value.toLongOrNull()?.let { retryMs = it }
            else -> Unit
        }
    }

    private fun dispatch(out: MutableList<SseEvent>) {
        if (hasData) out.add(SseEvent(eventName, data.toString(), lastEventId))
        data.setLength(0)
        hasData = false
        eventName = null
        fieldsInEvent = false
    }
}

/**
 * Blocking reader over an HTTP body. [next] returns the next complete event, or null at end of stream.
 * Cancellation: the caller closes the underlying stream / disconnects the connection, which ends [next] with an
 * IOException that the provider maps to a NETWORK (or CANCELLED) failure.
 */
class SseReader(reader: Reader, private val bufferSize: Int = 2048) {
    constructor(input: InputStream) : this(InputStreamReader(input, Charsets.UTF_8))

    private val source = reader
    private val parser = SseParser()
    private val queue = ArrayDeque<SseEvent>()
    private val buf = CharArray(bufferSize)
    private var ended = false

    val lastEventId: String? get() = parser.lastEventId

    /** True when the body ended in the middle of an event (the cut event was dropped, never dispatched). */
    val endedMidEvent: Boolean get() = ended && parser.pendingPartial

    fun next(): SseEvent? {
        while (queue.isEmpty()) {
            if (ended) return null
            val n = source.read(buf, 0, buf.size)
            if (n < 0) {
                ended = true
                return null
            }
            queue.addAll(parser.feed(buf, 0, n))
        }
        return queue.removeFirst()
    }
}
