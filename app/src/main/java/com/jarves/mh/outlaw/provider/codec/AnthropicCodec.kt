package com.jarves.mh.outlaw.provider.codec

import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.OpaqueBlock
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.provider.CacheStrategy
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ThinkingSetting
import com.jarves.mh.outlaw.provider.ToolDialect
import com.jarves.mh.outlaw.provider.sse.SseEvent
import org.json.JSONArray
import org.json.JSONObject

/**
 * Anthropic Messages API (§7.1): `POST {base}/v1/messages`, `stream:true`, tool_use / input_json_delta / tool_result,
 * cache_control breakpoints (tools, system, last stable turn: 3 of the 4 allowed), extended thinking with signed
 * blocks carried back mid tool-loop, Claude's own text-editor and bash tool types.
 * Wire reference (public docs): https://docs.anthropic.com/en/api/messages-streaming ,
 * https://docs.anthropic.com/en/docs/build-with-claude/prompt-caching , …/extended-thinking , …/tool-use/text-editor-tool .
 */
class AnthropicCodec(
    private val images: ImageSource = ImageSource.files(),
) : WireCodec {
    override val dialect = ToolDialect.ANTHROPIC_MESSAGES

    override fun buildCall(request: ModelRequest, config: ProviderConfig, secret: String, naming: ToolNaming): HttpCall =
        build(request, config, secret, naming, forceAdaptive = false)

    /**
     * RV-126 #6: the same call with thinking sent in the adaptive shape whatever the model id says — used when an id with
     * no parsable version (an alias such as `claude-opus-latest`) refused `type:"enabled"` with a thinking 400.
     */
    fun buildCallAdaptive(request: ModelRequest, config: ProviderConfig, secret: String, naming: ToolNaming): HttpCall =
        build(request, config, secret, naming, forceAdaptive = true)

    private fun build(request: ModelRequest, config: ProviderConfig, secret: String, naming: ToolNaming, forceAdaptive: Boolean): HttpCall {
        val body = body(request, config.model, naming, forceAdaptive)
        val url = Urls.join(config.baseUrl, "/v1/messages")
        val headers = linkedMapOf(
            "x-api-key" to secret,
            "anthropic-version" to API_VERSION,
            "content-type" to "application/json",
            "accept" to "text/event-stream",
        )
        // RV-H2 SHOULD: Claude 4 thinks between tool calls only with the interleaved-thinking beta.
        // Adaptive thinking (Claude 4.7+) interleaves on its own and takes no beta header.
        if (body.has("thinking") && !forceAdaptive && !adaptiveThinking(config.model) && interleavedThinking(config.model)) headers["anthropic-beta"] = INTERLEAVED_THINKING_BETA
        return HttpCall("POST", url, headers, body.toString())
    }

    /**
     * LT-1: the same call with thinking left out — sent once when the API answered 400 about `thinking`
     * ([isThinkingRejection]), so a model whose thinking shape changed still answers instead of failing every step.
     */
    fun buildCallWithoutThinking(request: ModelRequest, config: ProviderConfig, secret: String, naming: ToolNaming): HttpCall =
        buildCall(request.copy(shape = request.shape.copy(thinking = ThinkingSetting.OFF), effort = null), config, secret, naming)

    /** Visible for tests: the JSON body. */
    fun body(request: ModelRequest, model: String, naming: ToolNaming, forceAdaptive: Boolean = false): JSONObject {
        val shape = request.shape
        val cache = shape.cache == CacheStrategy.EXPLICIT_BREAKPOINTS
        val structured = shape.responseSchema != null
        val lastLoop = lastAssistantInToolLoop(request.messages)
        val carried = lastLoop?.opaque?.filter { it.dialect == ToolDialect.ANTHROPIC_MESSAGES }.orEmpty()
        // UXA S3 (RV-FIX128 SHOULD-3): the budget is clamped so max_tokens (output + budget, capped) always stays above
        // budget_tokens; a profile budget near the cap used to make every step a deterministic size 400. When less than
        // 1024 tokens are left for thinking, the step runs without it.
        val budget = (shape.thinking.budgetTokens ?: effortBudget(shape.thinking.effort ?: request.effort))
            ?.coerceAtMost(MAX_TOKENS_CAP - request.maxOutputTokens)
        // Thinking needs ≥ 1024 tokens and a model that has it, is incompatible with a forced tool, and mid tool-loop
        // needs the step's signed blocks back (contract v2 Assistant.opaque); without them the step runs without thinking.
        val thinkingOn = budget != null && budget >= 1024 && !structured && supportsThinking(model) && (lastLoop == null || carried.isNotEmpty())

        val o = JSONObject()
        o.put("model", model)
        o.put("stream", true)
        o.put("max_tokens", if (thinkingOn) (request.maxOutputTokens + budget).coerceAtMost(MAX_TOKENS_CAP) else request.maxOutputTokens)
        if (request.system.isNotEmpty()) {
            val sys = JSONObject().put("type", "text").put("text", request.system)
            if (cache) sys.put("cache_control", EPHEMERAL())
            o.put("system", JSONArray().put(sys))
        }
        if (thinkingOn) {
            if (forceAdaptive || adaptiveThinking(model)) {
                // LT-1: Claude 4.7 and later reject `type:"enabled"` + budget_tokens with a 400; they take adaptive
                // thinking and an effort word instead.
                o.put("thinking", JSONObject().put("type", "adaptive"))
                o.put("output_config", JSONObject().put("effort", effortWord(shape.thinking.effort ?: request.effort, budget)))
            } else {
                o.put("thinking", JSONObject().put("type", "enabled").put("budget_tokens", budget))
            }
        }

        val tools = JSONArray()
        request.tools.forEach { spec ->
            val wire = naming.wire(spec.name)
            val t = when (wire) {
                TEXT_EDITOR -> JSONObject().put("type", TEXT_EDITOR_TYPE).put("name", TEXT_EDITOR)
                BASH -> JSONObject().put("type", BASH_TYPE).put("name", BASH)
                else -> JSONObject().put("name", wire).put("description", spec.description).put("input_schema", schemaObject(spec.parametersSchema))
            }
            tools.put(t)
        }
        if (structured) {
            tools.put(JSONObject().put("name", STRUCTURED_TOOL).put("description", "Return the final answer as JSON following the schema.").put("input_schema", schemaObject(shape.responseSchema)))
            o.put("tool_choice", JSONObject().put("type", "tool").put("name", STRUCTURED_TOOL))
        } else if (request.tools.isNotEmpty()) {
            o.put("tool_choice", JSONObject().put("type", "auto").put("disable_parallel_tool_use", !shape.parallelToolCalls))
        }
        if (tools.length() > 0) {
            if (cache) tools.getJSONObject(tools.length() - 1).put("cache_control", EPHEMERAL())
            o.put("tools", tools)
        }
        o.put("messages", messages(request, naming, if (thinkingOn) lastLoop else null, if (cache) shape.cacheablePrefixMessages else 0))
        return o
    }

    private fun messages(request: ModelRequest, naming: ToolNaming, loopTurn: ModelMessage.Assistant?, prefix: Int): JSONArray {
        val out = JSONArray()
        var role: String? = null
        var content = JSONArray()
        var markAt: JSONObject? = null
        fun flush() {
            if (role != null && content.length() > 0) out.put(JSONObject().put("role", role).put("content", content))
            content = JSONArray()
        }
        fun open(r: String) {
            if (role != r) { flush(); role = r }
        }
        request.messages.forEachIndexed { i, m ->
            when (m) {
                is ModelMessage.User -> {
                    open("user")
                    m.imagePaths.forEach { path ->
                        images.load(path)?.let { (mime, b64) ->
                            content.put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", mime).put("data", b64)))
                        }
                    }
                    content.put(JSONObject().put("type", "text").put("text", m.text.ifEmpty { "…" }))
                }
                is ModelMessage.Assistant -> {
                    open("assistant")
                    // Signed thinking blocks go back unmodified, first, only for the turn mid tool-loop (older ones are
                    // ignored by the API and would only cost 4G upload).
                    if (m === loopTurn) {
                        m.opaque.filter { it.dialect == ToolDialect.ANTHROPIC_MESSAGES }.forEach { b -> runCatching { JSONObject(b.payload) }.getOrNull()?.let(content::put) }
                    }
                    if (m.text.isNotEmpty() || m.toolCalls.isEmpty()) content.put(JSONObject().put("type", "text").put("text", m.text.ifEmpty { "…" }))
                    m.toolCalls.forEach { c ->
                        content.put(JSONObject().put("type", "tool_use").put("id", c.id).put("name", naming.wire(c.name)).put("input", parseArgs(c.argumentsJson)))
                    }
                }
                is ModelMessage.ToolReply -> {
                    open("user")
                    val imgs = m.imagePaths.mapNotNull(images::load)
                    val body: Any = if (imgs.isEmpty()) m.content else JSONArray().put(JSONObject().put("type", "text").put("text", m.content)).also { arr ->
                        imgs.forEach { (mime, b64) -> arr.put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", mime).put("data", b64))) }
                    }
                    content.put(JSONObject().put("type", "tool_result").put("tool_use_id", m.callId).put("content", body).put("is_error", m.isError))
                }
            }
            if (prefix > 0 && i == prefix - 1 && content.length() > 0) markAt = content.getJSONObject(content.length() - 1)
        }
        flush()
        markAt?.let { if (it.optString("type") != "thinking" && it.optString("type") != "redacted_thinking") it.put("cache_control", EPHEMERAL()) }
        return out
    }

    override fun decoder(request: ModelRequest, naming: ToolNaming): StreamDecoder = Decoder(naming)

    private inner class Decoder(private val naming: ToolNaming) : StreamDecoder {
        private val blocks = HashMap<Int, Block>()
        private var input = 0L
        private var cached = 0L
        private var cacheWrite = 0L
        private var output = 0L
        private var stop: String? = null
        private var sawTool = false
        override var finished = false
            private set

        private inner class Block(val type: String, val id: String?, val name: String?) {
            val text = StringBuilder()
            var signature: String? = null
            var data: String? = null
        }

        override fun onEvent(event: SseEvent): List<ModelEvent> {
            if (finished) return emptyList()
            val o = runCatching { JSONObject(event.data) }.getOrNull() ?: return emptyList() // malformed chunk: skip, the end marker decides
            return when (o.optString("type", event.event ?: "")) {
                "message_start" -> {
                    o.optObj("message")?.optObj("usage")?.let { u ->
                        cached = u.longOr("cache_read_input_tokens")
                        cacheWrite = u.longOr("cache_creation_input_tokens")
                        input = u.longOr("input_tokens") + cached + cacheWrite
                        output = u.longOr("output_tokens")
                    }
                    emptyList()
                }
                "content_block_start" -> start(o)
                "content_block_delta" -> delta(o)
                "content_block_stop" -> stopBlock(o.optInt("index"))
                "message_delta" -> {
                    o.optObj("delta")?.optString("stop_reason")?.takeIf { it.isNotEmpty() && it != "null" }?.let { stop = it }
                    o.optObj("usage")?.let { u -> output = u.longOr("output_tokens", output) }
                    emptyList()
                }
                "message_stop" -> finish()
                "error" -> {
                    finished = true
                    val e = o.optObj("error")
                    val type = e?.optString("type").orEmpty()
                    val kind = when (type) {
                        "overloaded_error", "api_error" -> ProviderErrorKind.SERVER
                        "rate_limit_error" -> ProviderErrorKind.RATE_LIMIT
                        "authentication_error", "permission_error" -> ProviderErrorKind.AUTH
                        "billing_error" -> ProviderErrorKind.QUOTA
                        else -> if (HttpErrors.isContextTooLong(e?.optString("message").orEmpty())) ProviderErrorKind.CONTEXT_TOO_LONG else ProviderErrorKind.BAD_REQUEST
                    }
                    listOf(ModelEvent.Failed(ProviderError(kind, HttpErrors.clean(e?.optString("message").orEmpty().ifBlank { type }))))
                }
                else -> emptyList() // ping and future event types
            }
        }

        private fun start(o: JSONObject): List<ModelEvent> {
            val cb = o.optObj("content_block") ?: return emptyList()
            val type = cb.optString("type")
            val b = Block(type, cb.optString("id").ifEmpty { null }, cb.optString("name").ifEmpty { null })
            blocks[o.optInt("index")] = b
            return when (type) {
                "tool_use" -> {
                    if (b.name == STRUCTURED_TOOL) return emptyList()
                    sawTool = true
                    listOf(ModelEvent.ToolCallStart(b.id.orEmpty(), naming.neutral(b.name.orEmpty())))
                }
                "redacted_thinking" -> { b.data = cb.optString("data"); emptyList() }
                "text" -> cb.optString("text").takeIf { it.isNotEmpty() }?.let { listOf(ModelEvent.TextDelta(it)) } ?: emptyList()
                else -> emptyList()
            }
        }

        private fun delta(o: JSONObject): List<ModelEvent> {
            val b = blocks[o.optInt("index")] ?: return emptyList()
            val d = o.optObj("delta") ?: return emptyList()
            return when (d.optString("type")) {
                "text_delta" -> listOf(ModelEvent.TextDelta(d.optString("text")))
                "thinking_delta" -> { val t = d.optString("thinking"); b.text.append(t); listOf(ModelEvent.ThinkingDelta(t)) }
                "signature_delta" -> { b.signature = d.optString("signature"); emptyList() }
                "input_json_delta" -> {
                    val f = d.optString("partial_json")
                    if (b.name == STRUCTURED_TOOL) listOf(ModelEvent.TextDelta(f)).filter { f.isNotEmpty() }
                    else if (f.isEmpty()) emptyList() else listOf(ModelEvent.ToolCallArgs(b.id.orEmpty(), f))
                }
                else -> emptyList()
            }
        }

        private fun stopBlock(index: Int): List<ModelEvent> {
            val b = blocks[index] ?: return emptyList()
            return when (b.type) {
                "tool_use" -> if (b.name == STRUCTURED_TOOL) emptyList() else listOf(ModelEvent.ToolCallEnd(b.id.orEmpty()))
                "thinking" -> listOf(state("thinking", JSONObject().put("type", "thinking").put("thinking", b.text.toString()).put("signature", b.signature.orEmpty())))
                "redacted_thinking" -> listOf(state("redacted_thinking", JSONObject().put("type", "redacted_thinking").put("data", b.data.orEmpty())))
                else -> emptyList()
            }
        }

        private fun state(kind: String, block: JSONObject) = ModelEvent.ProviderState(null, OpaqueBlock(ToolDialect.ANTHROPIC_MESSAGES, kind, block.toString()))

        private fun finish(): List<ModelEvent> {
            finished = true
            val reason = when (stop) {
                "tool_use" -> if (sawTool) FinishReason.TOOL_USE else FinishReason.END_TURN
                "max_tokens" -> FinishReason.MAX_TOKENS
                "stop_sequence" -> FinishReason.STOP_SEQUENCE
                "refusal" -> FinishReason.REFUSAL
                "pause_turn" -> FinishReason.PAUSE
                null, "end_turn" -> if (sawTool) FinishReason.TOOL_USE else FinishReason.END_TURN
                else -> FinishReason.OTHER
            }
            return listOf(ModelEvent.Usage(input, output, cached, cacheWrite), ModelEvent.Finished(reason))
        }

        override fun onEnd(cutMidEvent: Boolean): List<ModelEvent> {
            if (finished) return emptyList()
            finished = true
            return listOf(ModelEvent.Failed(ProviderError(ProviderErrorKind.NETWORK, if (cutMidEvent) "connexion coupée au milieu d’une réponse" else "réponse incomplète (connexion coupée)")))
        }
    }

    companion object {
        const val API_VERSION = "2023-06-01"
        const val TEXT_EDITOR = "str_replace_based_edit_tool"
        const val TEXT_EDITOR_TYPE = "text_editor_20250728"
        const val BASH = "bash"
        const val BASH_TYPE = "bash_20250124"
        const val STRUCTURED_TOOL = "outlaw_structured_answer"
        const val MAX_TOKENS_CAP = 64_000

        @Suppress("FunctionName")
        private fun EPHEMERAL() = JSONObject().put("type", "ephemeral")

        /** effort word → budget_tokens when a profile gave only an effort. */
        fun effortBudget(effort: String?): Int? = when (effort) {
            "low" -> 2_048
            "medium" -> 8_192
            "high" -> 16_384
            else -> null
        }

        /** The effort word adaptive thinking takes: the profile's own word when it is one, else from the budget. */
        fun effortWord(effort: String?, budget: Int): String = when (effort) {
            "low", "medium", "high" -> effort
            else -> when {
                budget <= 2_048 -> "low"
                budget <= 8_192 -> "medium"
                else -> "high"
            }
        }

        private val CLAUDE_VERSION = Regex("claude-[a-z]+-(\\d{1,2})(?:[-.](\\d{1,2}))?(?![0-9])")

        /**
         * LT-1: Claude 4.7 and later (Opus/Sonnet/Haiku/Fable 4.7, 5, 5.5…) take `thinking:{type:"adaptive"}` and reject
         * `type:"enabled"` with budget_tokens. A date suffix (claude-opus-4-5-20251101) is not a minor version.
         */
        fun adaptiveThinking(model: String): Boolean {
            val m = CLAUDE_VERSION.find(model.lowercase()) ?: return false
            val major = m.groupValues[1].toIntOrNull() ?: return false
            val minor = m.groupValues[2].toIntOrNull() ?: 0
            return major > 4 || (major == 4 && minor >= 7)
        }

        /** RV-126 #6: true when the id carries a Claude version [adaptiveThinking] can read (false for aliases like `claude-opus-latest`). */
        fun knowsClaudeVersion(model: String): Boolean = CLAUDE_VERSION.containsMatchIn(model.lowercase())

        /** RV-126 #6: the thinking shape a built body carries: "enabled", "adaptive", or null when it has no thinking. */
        fun thinkingShape(body: String?): String? =
            body?.let { runCatching { JSONObject(it).optJSONObject("thinking")?.optString("type")?.takeIf { t -> t.isNotEmpty() } }.getOrNull() }

        /** LT-1: a 400 whose text names thinking (the API refusing the thinking shape for this model). */
        fun isThinkingRejection(status: Int, body: String): Boolean = status == 400 && body.lowercase().contains("thinking")

        /**
         * FIX128 (RV-ARCHH SHOULD-3): a thinking 400 that refuses the thinking SHAPE itself (`thinking.type`, « enabled »
         * / « adaptive », « not supported »…), the only kind worth remembering for the model. A 400 about one request's
         * numbers (`budget_tokens` vs `max_tokens`) is not: that step is still retried once, nothing is remembered.
         */
        fun isThinkingShapeRejection(status: Int, body: String): Boolean {
            if (!isThinkingRejection(status, body)) return false
            val text = body.lowercase()
            // UXA S3: a refusal that names the shape outright wins, even when it also mentions budget_tokens.
            if (THINKING_STRONG_SHAPE_MARKERS.any { it in text }) return true
            if (THINKING_SIZE_MARKERS.any { it in text }) return false
            return THINKING_SHAPE_MARKERS.any { it in text }
        }

        private val THINKING_SIZE_MARKERS = listOf("budget_tokens", "max_tokens")
        private val THINKING_STRONG_SHAPE_MARKERS = listOf("thinking.type", "extra inputs are not permitted", "does not support thinking")
        private val THINKING_SHAPE_MARKERS = listOf(
            "thinking.type", "enabled", "adaptive", "not supported", "unsupported", "does not support",
            "not permitted", "extra inputs", "unexpected", "unknown",
        )

        const val INTERLEAVED_THINKING_BETA = "interleaved-thinking-2025-05-14"
        private val CLAUDE_4_PLUS = Regex("claude-(opus|sonnet|haiku)-[4-9]")

        /** Claude 4 and later take the interleaved-thinking beta; Claude 3.7 does not. */
        fun interleavedThinking(model: String): Boolean = CLAUDE_4_PLUS.containsMatchIn(model.lowercase())

        /** Extended thinking exists from Claude 3.7 on; older ids (and claude-2/instant) reject the field. */
        fun supportsThinking(model: String): Boolean {
            val m = model.lowercase()
            return listOf("claude-3-5", "claude-3-haiku", "claude-3-opus", "claude-3-sonnet", "claude-2", "claude-instant").none { m.contains(it) }
        }

        /** The last assistant turn when only its tool replies follow it (the model is mid tool-loop). */
        fun lastAssistantInToolLoop(messages: List<ModelMessage>): ModelMessage.Assistant? {
            val i = messages.indexOfLast { it is ModelMessage.Assistant }
            if (i < 0) return null
            val a = messages[i] as ModelMessage.Assistant
            if (a.toolCalls.isEmpty()) return null
            return if (messages.drop(i + 1).all { it is ModelMessage.ToolReply }) a else null
        }
    }
}

/** Base-URL joining that tolerates a trailing slash or an already-present `/v1` (custom OpenAI-compatible URLs). */
object Urls {
    fun join(base: String, path: String): String {
        val b = base.trimEnd('/')
        return if (path.startsWith("/v1/") && (b.endsWith("/v1") || b.endsWith("/v1beta"))) b + path.removePrefix("/v1") else b + path
    }
}
