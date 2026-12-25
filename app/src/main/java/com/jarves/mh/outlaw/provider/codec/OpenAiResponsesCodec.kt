package com.jarves.mh.outlaw.provider.codec

import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.OpaqueBlock
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ToolDialect
import com.jarves.mh.outlaw.provider.sse.SseEvent
import org.json.JSONArray
import org.json.JSONObject

/**
 * OpenAI Responses API (§7.1, HX0b): `POST {base}/v1/responses`, `stream:true`, `store:false` (the neutral transcript
 * is ours, so failover keeps it), `function_call` / `function_call_output` items, the built-in `apply_patch` tool
 * (V4A diffs, `apply_patch_call` / `apply_patch_call_output`), `reasoning.effort` with encrypted reasoning items carried
 * back inside a tool loop, `prompt_cache_key`, `parallel_tool_calls`, `text.format` json_schema (strict).
 *
 * apply_patch on the wire ↔ the neutral transcript (RV-H2 MUST 1): an `apply_patch_call` becomes a ToolCall named
 * `apply_patch` (H3's ApplyPatchTool) whose argumentsJson is `{"input":"*** Begin Patch\n*** Update File: p\n<diff>\n*** End Patch"}`
 * — the V4A text H3 parses — plus the original `operation` kept beside it so the next step re-sends the call verbatim.
 * A call without `operation` (e.g. written by another provider before a failover) is turned back into one from its V4A text.
 * Public references: https://platform.openai.com/docs/api-reference/responses-streaming ,
 * https://platform.openai.com/docs/guides/tools-apply-patch , https://platform.openai.com/docs/guides/reasoning ,
 * https://platform.openai.com/docs/guides/prompt-caching , https://platform.openai.com/docs/guides/structured-outputs .
 */
class OpenAiResponsesCodec(
    private val images: ImageSource = ImageSource.files(),
) : WireCodec {
    override val dialect = ToolDialect.OPENAI_RESPONSES

    override fun buildCall(request: ModelRequest, config: ProviderConfig, secret: String, naming: ToolNaming): HttpCall =
        HttpCall(
            "POST",
            Urls.join(config.baseUrl, "/v1/responses"),
            mapOf("authorization" to "Bearer $secret", "content-type" to "application/json", "accept" to "text/event-stream"),
            body(request, config.model, naming).toString(),
        )

    fun body(request: ModelRequest, model: String, naming: ToolNaming): JSONObject {
        val shape = request.shape
        val effort = shape.thinking.effort ?: request.effort
        val o = JSONObject()
            .put("model", model)
            .put("stream", true)
            .put("store", false)
            .put("max_output_tokens", request.maxOutputTokens)
        if (request.system.isNotEmpty()) o.put("instructions", request.system)
        if (effort != null && supportsReasoning(model)) {
            o.put("reasoning", JSONObject().put("effort", effortFor(model, effort)).put("summary", "auto"))
            o.put("include", JSONArray().put("reasoning.encrypted_content"))
        }
        shape.cacheKey?.let { o.put("prompt_cache_key", it) }
        val input = JSONArray()
        /** call_ids sent as apply_patch_call: their replies must be apply_patch_call_output (and only theirs). */
        val patchCalls = HashSet<String>()
        request.messages.forEach { m ->
            when (m) {
                is ModelMessage.User -> {
                    val content = JSONArray()
                    m.imagePaths.mapNotNull(images::load).forEach { (mime, b64) -> content.put(JSONObject().put("type", "input_image").put("image_url", "data:$mime;base64,$b64")) }
                    content.put(JSONObject().put("type", "input_text").put("text", m.text))
                    input.put(JSONObject().put("type", "message").put("role", "user").put("content", content))
                }
                is ModelMessage.Assistant -> {
                    // Stateless reasoning items (encrypted_content) go back verbatim, before the turn's message and calls.
                    m.opaque.filter { it.dialect == ToolDialect.OPENAI_RESPONSES && it.kind == "reasoning" }.forEach { b ->
                        runCatching { JSONObject(b.payload) }.getOrNull()?.let(input::put)
                    }
                    if (m.text.isNotEmpty()) {
                        input.put(JSONObject().put("type", "message").put("role", "assistant").put("content", JSONArray().put(JSONObject().put("type", "output_text").put("text", m.text))))
                    }
                    m.toolCalls.forEach { c ->
                        val wire = naming.wire(c.name)
                        val op = if (wire == APPLY_PATCH) operationOf(c.argumentsJson) else null
                        if (op != null) {
                            patchCalls += c.id
                            input.put(JSONObject().put("type", "apply_patch_call").put("call_id", c.id).put("status", "completed").put("operation", op))
                        } else {
                            input.put(JSONObject().put("type", "function_call").put("call_id", c.id).put("name", wire).put("arguments", c.argumentsJson.ifBlank { "{}" }))
                        }
                    }
                }
                is ModelMessage.ToolReply -> {
                    if (m.callId in patchCalls) {
                        input.put(JSONObject().put("type", "apply_patch_call_output").put("call_id", m.callId).put("status", if (m.isError) "failed" else "completed").put("output", m.content))
                    } else {
                        input.put(JSONObject().put("type", "function_call_output").put("call_id", m.callId).put("output", if (m.isError) "ERROR: ${m.content}" else m.content))
                    }
                    val imgs = m.imagePaths.mapNotNull(images::load)
                    if (imgs.isNotEmpty()) {
                        val content = JSONArray()
                        imgs.forEach { (mime, b64) -> content.put(JSONObject().put("type", "input_image").put("image_url", "data:$mime;base64,$b64")) }
                        content.put(JSONObject().put("type", "input_text").put("text", "(images produites par l'outil ${m.toolName})"))
                        input.put(JSONObject().put("type", "message").put("role", "user").put("content", content))
                    }
                }
            }
        }
        o.put("input", input)
        if (request.tools.isNotEmpty()) {
            val tools = JSONArray()
            request.tools.forEach { t ->
                val wire = naming.wire(t.name)
                if (wire == APPLY_PATCH) {
                    tools.put(JSONObject().put("type", "apply_patch"))
                } else {
                    tools.put(JSONObject().put("type", "function").put("name", wire).put("description", t.description).put("parameters", schemaObject(t.parametersSchema)).put("strict", false))
                }
            }
            o.put("tools", tools)
            o.put("parallel_tool_calls", shape.parallelToolCalls)
        }
        shape.responseSchema?.let { schema ->
            o.put("text", JSONObject().put("format", JSONObject().put("type", "json_schema").put("name", "answer").put("strict", true).put("schema", schemaObject(schema))))
        }
        return o
    }

    override fun decoder(request: ModelRequest, naming: ToolNaming): StreamDecoder = Decoder(naming)

    private inner class Decoder(private val naming: ToolNaming) : StreamDecoder {
        /** item_id → call_id for function_call argument deltas. */
        private val callIds = HashMap<String, String>()
        private var sawTool = false
        private var sawText = false
        override var finished = false
            private set

        override fun onEvent(event: SseEvent): List<ModelEvent> {
            if (finished) return emptyList()
            val o = runCatching { JSONObject(event.data) }.getOrNull() ?: return emptyList()
            val type = o.optString("type", event.event.orEmpty())
            return when (type) {
                "response.output_text.delta" -> { sawText = true; listOf(ModelEvent.TextDelta(o.optString("delta"))) }
                "response.reasoning_summary_text.delta", "response.reasoning_text.delta" -> listOf(ModelEvent.ThinkingDelta(o.optString("delta")))
                "response.output_item.added" -> added(o.optObj("item"))
                "response.function_call_arguments.delta" -> {
                    val id = callIds[o.optString("item_id")] ?: return emptyList()
                    val d = o.optString("delta")
                    if (d.isEmpty()) emptyList() else listOf(ModelEvent.ToolCallArgs(id, d))
                }
                "response.output_item.done" -> done(o.optObj("item"))
                "response.completed", "response.incomplete" -> complete(o.optObj("response"), type == "response.incomplete")
                "response.failed" -> fail(o.optObj("response")?.optObj("error"))
                "error" -> fail(o.optObj("error") ?: o)
                else -> emptyList()
            }
        }

        private fun added(item: JSONObject?): List<ModelEvent> {
            item ?: return emptyList()
            if (item.optString("type") != "function_call") return emptyList()
            val callId = item.optString("call_id").ifEmpty { item.optString("id") }
            callIds[item.optString("id")] = callId
            sawTool = true
            return listOf(ModelEvent.ToolCallStart(callId, naming.neutral(item.optString("name"))))
        }

        private fun done(item: JSONObject?): List<ModelEvent> {
            item ?: return emptyList()
            return when (item.optString("type")) {
                "function_call" -> {
                    val callId = callIds[item.optString("id")] ?: return emptyList()
                    listOf(ModelEvent.ToolCallEnd(callId))
                }
                "apply_patch_call" -> {
                    val callId = item.optString("call_id").ifEmpty { item.optString("id") }
                    sawTool = true
                    val op = item.optJSONObject("operation") ?: JSONObject()
                    val args = JSONObject().put(PATCH_INPUT, v4a(op)).put("operation", op).toString()
                    listOf(ModelEvent.ToolCallStart(callId, naming.neutral(APPLY_PATCH)), ModelEvent.ToolCallArgs(callId, args), ModelEvent.ToolCallEnd(callId))
                }
                "reasoning" -> {
                    // Stateless (store:false) reasoning must go back verbatim (with encrypted_content) inside the tool loop.
                    if (item.has("encrypted_content")) listOf(ModelEvent.ProviderState(null, OpaqueBlock(ToolDialect.OPENAI_RESPONSES, "reasoning", item.toString()))) else emptyList()
                }
                else -> emptyList()
            }
        }

        private fun complete(resp: JSONObject?, incomplete: Boolean): List<ModelEvent> {
            finished = true
            val out = ArrayList<ModelEvent>()
            resp?.optObj("usage")?.let { u ->
                out.add(
                    ModelEvent.Usage(
                        u.longOr("input_tokens"),
                        u.longOr("output_tokens"),
                        u.optObj("input_tokens_details")?.longOr("cached_tokens") ?: 0,
                        0,
                        u.optObj("output_tokens_details")?.longOr("reasoning_tokens") ?: 0,
                    ),
                )
            }
            val why = resp?.optObj("incomplete_details")?.optString("reason").orEmpty()
            // RV-H2 MUST 2: an incomplete response is never TOOL_USE — a call cut by max_output_tokens is answered as an
            // error by the loop (MAX_TOKENS), never run. TOOL_USE only for a completed response.
            val reason = when {
                incomplete && why == "content_filter" -> FinishReason.CONTENT_FILTER
                incomplete && (why == "max_output_tokens" || why.isEmpty()) -> FinishReason.MAX_TOKENS
                incomplete -> FinishReason.OTHER
                sawTool -> FinishReason.TOOL_USE
                else -> FinishReason.END_TURN
            }
            out.add(ModelEvent.Finished(reason))
            return out
        }

        private fun fail(e: JSONObject?): List<ModelEvent> {
            finished = true
            val code = e?.optString("code").orEmpty()
            val kind = when {
                HttpErrors.isContextTooLong(code + " " + e?.optString("message").orEmpty()) -> ProviderErrorKind.CONTEXT_TOO_LONG
                code.contains("rate_limit") -> ProviderErrorKind.RATE_LIMIT
                code.contains("insufficient_quota") -> ProviderErrorKind.QUOTA
                code.contains("server_error") || code.isEmpty() -> ProviderErrorKind.SERVER
                code.contains("invalid_api_key") -> ProviderErrorKind.AUTH
                else -> ProviderErrorKind.BAD_REQUEST
            }
            return listOf(ModelEvent.Failed(ProviderError(kind, HttpErrors.clean(e?.optString("message").orEmpty().ifBlank { code.ifBlank { "erreur OpenAI" } }))))
        }

        override fun onEnd(cutMidEvent: Boolean): List<ModelEvent> {
            if (finished) return emptyList()
            finished = true
            return listOf(ModelEvent.Failed(ProviderError(ProviderErrorKind.NETWORK, if (sawText || sawTool) "connexion coupée au milieu d’une réponse" else "réponse incomplète (connexion coupée)")))
        }
    }

    companion object {
        /** The Responses built-in patch tool's name (the codex profile maps edit_file → apply_patch). */
        const val APPLY_PATCH = "apply_patch"

        /** H3's ApplyPatchTool argument: the whole V4A patch text. */
        const val PATCH_INPUT = "input"

        private val MINIMAL_OK = Regex("^gpt-5(-mini|-nano)?(-\\d{4}-\\d{2}-\\d{2})?$")

        /**
         * RV-H2 MUST 3: `minimal` is accepted by the original gpt-5 / gpt-5-mini / gpt-5-nano only; gpt-5-codex, gpt-5.1(-codex),
         * newer gpt-5.x and the o-series answer it with a 400. Elsewhere it becomes `low` (the lowest effort every reasoning model takes).
         */
        fun effortFor(model: String, effort: String): String {
            val m = model.lowercase().substringAfterLast('/')
            return if (effort == "minimal" && !MINIMAL_OK.matches(m)) "low" else effort
        }

        /** The V4A patch H3 parses, from one Responses `operation` (create_file / update_file / delete_file). */
        fun v4a(op: JSONObject): String {
            val path = op.optString("path")
            val diff = op.optString("diff").replace("\r\n", "\n").trimEnd('\n')
            val body = when (op.optString("type")) {
                "delete_file" -> "*** Delete File: $path"
                "create_file" -> {
                    val lines = if (diff.isEmpty()) emptyList() else diff.split('\n')
                    // RV-H2b SHOULD: diff form ("+" lines, maybe with bare blank lines between) keeps its "+" and a blank
                    // line becomes "+"; raw content (some non-blank line without "+") gets "+" on every line.
                    val diffForm = lines.all { it.startsWith("+") || it.isEmpty() } && lines.any { it.startsWith("+") }
                    val plus = if (diffForm) lines.map { if (it.isEmpty()) "+" else it } else lines.map { "+$it" }
                    (listOf("*** Add File: $path") + plus).joinToString("\n")
                }
                else -> {
                    val move = op.optString("move_to").ifEmpty { op.optString("new_path") }
                    (listOf("*** Update File: $path") + (if (move.isNotEmpty()) listOf("*** Move to: $move") else emptyList()) + (if (diff.isEmpty()) emptyList() else listOf(diff))).joinToString("\n")
                }
            }
            return "*** Begin Patch\n$body\n*** End Patch"
        }

        /**
         * The Responses `operation` for a neutral apply_patch call: the one kept from the wire, else one rebuilt from a
         * single-file V4A `input`. Null when there is none (a multi-file patch): the call then goes back as a function_call.
         */
        fun operationOf(argumentsJson: String): JSONObject? {
            val args = runCatching { JSONObject(argumentsJson) }.getOrNull() ?: return null
            args.optJSONObject("operation")?.let { return it }
            val text = args.optString(PATCH_INPUT).replace("\r\n", "\n")
            val lines = text.split('\n')
            val begin = lines.indexOfFirst { it.trim() == "*** Begin Patch" }
            val end = lines.indexOfLast { it.trim() == "*** End Patch" }
            if (begin < 0 || end <= begin) return null
            val body = lines.subList(begin + 1, end)
            val headers = body.withIndex().filter { (_, l) -> l.startsWith("*** Add File: ") || l.startsWith("*** Update File: ") || l.startsWith("*** Delete File: ") }
            if (headers.size != 1 || headers[0].index != 0) return null
            val head = body[0]
            var rest = body.drop(1)
            return when {
                head.startsWith("*** Delete File: ") -> JSONObject().put("type", "delete_file").put("path", head.removePrefix("*** Delete File: ").trim())
                head.startsWith("*** Add File: ") -> JSONObject().put("type", "create_file").put("path", head.removePrefix("*** Add File: ").trim()).put("diff", rest.joinToString("\n"))
                else -> {
                    val op = JSONObject().put("type", "update_file").put("path", head.removePrefix("*** Update File: ").trim())
                    if (rest.firstOrNull()?.startsWith("*** Move to: ") == true) {
                        op.put("move_to", rest.first().removePrefix("*** Move to: ").trim())
                        rest = rest.drop(1)
                    }
                    op.put("diff", rest.joinToString("\n"))
                }
            }
        }

        /** Only reasoning models take `reasoning` (sending it to gpt-4.1 & co is a 400: the R3-M1 lesson). */
        fun supportsReasoning(model: String): Boolean {
            val m = model.lowercase().substringAfterLast('/')
            return listOf("gpt-5", "o1", "o3", "o4", "codex").any { m.startsWith(it) }
        }
    }
}
