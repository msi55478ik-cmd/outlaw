package com.jarves.mh.outlaw.provider

import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.provider.codec.HttpCall
import com.jarves.mh.outlaw.provider.codec.StreamDecoder
import com.jarves.mh.outlaw.provider.sse.SseParser
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

/** Synthetic wire fixtures and fakes shared by H2's tests (no network, no real keys). */
object WireFixtures {
    const val FAKE_KEY = "test-key-not-real-0000WXYZ"

    val readFile = ToolSpec("read_file", "Read a file", """{"type":"object","properties":{"path":{"type":"string"}},"required":["path"]}""", ToolAccess.READ)
    val editFile = ToolSpec("edit_file", "Edit a file", """{"type":"object","properties":{"path":{"type":"string"},"old_string":{"type":"string"},"new_string":{"type":"string"}}}""", ToolAccess.WRITE)
    /** H3's ApplyPatchTool (EditStyle.APPLY_PATCH): `{"input": "<V4A patch>"}`. */
    val applyPatch = ToolSpec("apply_patch", "Apply a V4A patch", """{"type":"object","properties":{"input":{"type":"string"}},"required":["input"]}""", ToolAccess.WRITE)
    /** H3's StrReplaceEditorTool (EditStyle.STR_REPLACE): Anthropic text-editor commands. */
    val strReplaceEditor = ToolSpec("str_replace_editor", "View, create and edit files", """{"type":"object","properties":{"command":{"type":"string"},"path":{"type":"string"}},"required":["command","path"]}""", ToolAccess.WRITE)
    val shell = ToolSpec("shell", "Run a command", """{"type":"object","properties":{"command":{"type":"string"}}}""", ToolAccess.EXEC)

    fun request(vararg messages: ModelMessage, model: String = "m", tools: List<ToolSpec> = listOf(readFile, editFile, shell)) =
        ModelRequest(model = model, system = "SYS", messages = messages.toList().ifEmpty { listOf(ModelMessage.User("salut")) }, tools = tools)

    /** A two-step tool loop transcript: user → assistant(2 calls) → 2 replies. */
    fun toolLoop(): List<ModelMessage> = listOf(
        ModelMessage.User("lis a et b"),
        ModelMessage.Assistant("Je lis.", listOf(ToolCall("c1", "read_file", """{"path":"a"}"""), ToolCall("c2", "read_file", """{"path":"b"}"""))),
        ModelMessage.ToolReply("c1", "read_file", "A", false),
        ModelMessage.ToolReply("c2", "read_file", "refusé", true),
    )

    /** SSE text → events through a decoder, like the provider does. */
    fun decode(decoder: StreamDecoder, sse: String, cut: Boolean = false): List<ModelEvent> {
        val parser = SseParser()
        val out = ArrayList<ModelEvent>()
        for (e in parser.feed(sse)) {
            out += decoder.onEvent(e)
            if (decoder.finished) break
        }
        out += decoder.onEnd(cut || parser.pendingPartial)
        return out
    }

    fun sse(vararg data: String): String = data.joinToString("") { "data: $it\n\n" }

    fun named(vararg pairs: Pair<String, String>): String = pairs.joinToString("") { (e, d) -> "event: $e\ndata: $d\n\n" }

    /** Reassembles tool calls from events (what the loop does), with call-bound ProviderState as the signature (contract v2). */
    fun calls(events: List<ModelEvent>): List<ToolCall> {
        val names = LinkedHashMap<String, String>()
        val args = HashMap<String, StringBuilder>()
        val sigs = HashMap<String, String>()
        events.forEach { e ->
            when (e) {
                is ModelEvent.ToolCallStart -> { names[e.id] = e.name; args[e.id] = StringBuilder() }
                is ModelEvent.ToolCallArgs -> args.getValue(e.id).append(e.fragment)
                is ModelEvent.ProviderState -> e.callId?.let { sigs[it] = e.block.payload }
                else -> Unit
            }
        }
        return names.map { (id, n) -> ToolCall(id, n, args.getValue(id).toString(), sigs[id]) }
    }

    /** The assistant turn the loop stores from one streamed step: text, calls, and unbound provider state in order. */
    fun assistant(events: List<ModelEvent>): ModelMessage.Assistant =
        ModelMessage.Assistant(text(events), calls(events), events.filterIsInstance<ModelEvent.ProviderState>().filter { it.callId == null }.map { it.block })

    fun text(events: List<ModelEvent>) = events.filterIsInstance<ModelEvent.TextDelta>().joinToString("") { it.text }

    fun collect(provider: ModelProvider, request: ModelRequest): List<ModelEvent> = runBlocking { provider.stream(request).toList() }
}

/** One scripted HTTP answer; [failAfterBytes] simulates a 4G drop mid-body. */
class FakeAnswer(
    val status: Int,
    val body: String,
    val headers: Map<String, String> = emptyMap(),
    val failAfterBytes: Int? = null,
    val throwOnOpen: Exception? = null,
)

class FakeTransport(vararg answers: FakeAnswer) : HttpTransport {
    private val queue = ArrayDeque(answers.toList())
    val calls = ArrayList<HttpCall>()
    val gzipFlags = ArrayList<Boolean>()
    var closed = 0
        private set

    override fun open(call: HttpCall, net: NetConfig, gzipBody: Boolean): HttpResponse {
        calls += call
        gzipFlags += gzipBody
        val a = queue.removeFirstOrNull() ?: error("FakeTransport: no scripted answer left for ${call.url}")
        a.throwOnOpen?.let { throw it }
        val bytes = a.body.toByteArray()
        val stream: InputStream = if (a.failAfterBytes == null) ByteArrayInputStream(bytes) else DroppingStream(bytes, a.failAfterBytes)
        return HttpResponse(a.status, a.headers.mapKeys { it.key.lowercase() }, stream, (call.body?.length ?: 0).toLong()) { closed++ }
    }
}

private class DroppingStream(private val bytes: ByteArray, private val limit: Int) : InputStream() {
    private var pos = 0
    override fun read(): Int {
        if (pos >= limit) throw IOException("Connection reset (4G drop)")
        return if (pos < bytes.size) bytes[pos++].toInt() and 0xff else -1
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (pos >= limit) throw IOException("Connection reset (4G drop)")
        val n = minOf(len, limit - pos, bytes.size - pos)
        if (n <= 0) return -1
        System.arraycopy(bytes, pos, b, off, n)
        pos += n
        return n
    }
}
