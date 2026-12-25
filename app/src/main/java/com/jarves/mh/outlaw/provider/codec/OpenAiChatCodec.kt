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
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ToolDialect
import com.jarves.mh.outlaw.provider.sse.SseEvent
import org.json.JSONArray
import org.json.JSONObject

/**
 * OpenAI-compatible chat/completions (§7.1) for DeepSeek, OpenRouter and any custom base URL:
 * `POST {base}/v1/chat/completions`, `stream:true` + `stream_options.include_usage`, `tools[].function`, tool-call
 * argument fragments by index. DeepSeek's `reasoning_content` / OpenRouter's `reasoning` stream as thinking; DeepSeek
 * cache-hit tokens (`prompt_cache_hit_tokens`) and OpenAI's `prompt_tokens_details.cached_tokens` both feed the meter.
 * OpenRouter: `reasoning.effort`, and Anthropic/Gemini models get `cache_control` on the system part.
 * Public references: https://platform.openai.com/docs/api-reference/chat-streaming ,
 * https://api-docs.deepseek.com/guides/function_calling , https://api-docs.deepseek.com/guides/kv_cache ,
 * https://openrouter.ai/docs/guides/best-practices/prompt-caching , https://openrouter.ai/docs/use-cases/reasoning-tokens .
 */
class OpenAiChatCodec(
    private val provider: ProviderId,
    private val images: ImageSource = ImageSource.files(),
    private val openRouterProviders: List<String> = emptyList(),
) : WireCodec {
    override val dialect = ToolDialect.OPENAI_CHAT_COMPAT

    override fun buildCall(request: ModelRequest, config: ProviderConfig, secret: String, naming: ToolNaming): HttpCall {
        val headers = linkedMapOf(
            "authorization" to "Bearer $secret",
            "content-type" to "application/json",
            "accept" to "text/event-stream",
        )
        if (provider == ProviderId.OPENROUTER) {
            // OpenRouter's optional app attribution headers.
            headers["HTTP-Referer"] = "https://outlaw.ci"
            headers["X-Title"] = "Outlaw"
        }
        return HttpCall("POST", Urls.join(config.baseUrl, "/v1/chat/completions"), headers, body(request, config.model, naming, config.baseUrl).toString())
    }

    fun body(request: ModelRequest, model: String, naming: ToolNaming, baseUrl: String = ""): JSONObject {
        val shape = request.shape
        val o = JSONObject()
            .put("model", model)
            .put("stream", true)
            .put("stream_options", JSONObject().put("include_usage", true))
            .put(outputTokenField(baseUrl), request.maxOutputTokens)
        val msgs = JSONArray()
        if (request.system.isNotEmpty()) {
            val sys = JSONObject().put("role", "system")
            if (provider == ProviderId.OPENROUTER && shape.cache == CacheStrategy.EXPLICIT_BREAKPOINTS) {
                sys.put("content", JSONArray().put(JSONObject().put("type", "text").put("text", request.system).put("cache_control", JSONObject().put("type", "ephemeral"))))
            } else {
                sys.put("content", request.system)
            }
            msgs.put(sys)
        }
        val loopTurn = AnthropicCodec.lastAssistantInToolLoop(request.messages)
        val pendingImages = ArrayList<Pair<String, String>>()
        fun flushImages() {
            if (pendingImages.isEmpty()) return
            val parts = JSONArray()
            pendingImages.forEach { (mime, b64) -> parts.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:$mime;base64,$b64"))) }
            parts.put(JSONObject().put("type", "text").put("text", "(images produites par les outils ci-dessus)"))
            msgs.put(JSONObject().put("role", "user").put("content", parts))
            pendingImages.clear()
        }
        request.messages.forEach { m ->
            if (m !is ModelMessage.ToolReply) flushImages()
            when (m) {
                is ModelMessage.User -> {
                    val imgs = m.imagePaths.mapNotNull(images::load)
                    if (imgs.isEmpty()) {
                        msgs.put(JSONObject().put("role", "user").put("content", m.text))
                    } else {
                        val parts = JSONArray()
                        imgs.forEach { (mime, b64) -> parts.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:$mime;base64,$b64"))) }
                        parts.put(JSONObject().put("type", "text").put("text", m.text))
                        msgs.put(JSONObject().put("role", "user").put("content", parts))
                    }
                }
                is ModelMessage.Assistant -> {
                    val a = JSONObject().put("role", "assistant").put("content", if (m.text.isEmpty() && m.toolCalls.isNotEmpty()) JSONObject.NULL else m.text)
                    if (m.toolCalls.isNotEmpty()) {
                        val calls = JSONArray()
                        m.toolCalls.forEach { c ->
                            calls.put(JSONObject().put("id", c.id).put("type", "function").put("function", JSONObject().put("name", naming.wire(c.name)).put("arguments", c.argumentsJson.ifBlank { "{}" })))
                        }
                        a.put("tool_calls", calls)
                        // DeepSeek thinking mode with tools: the turn's reasoning_content goes back inside the same tool loop only.
                        if (provider == ProviderId.DEEPSEEK && m === loopTurn) {
                            m.opaque.firstOrNull { it.dialect == ToolDialect.OPENAI_CHAT_COMPAT && it.kind == REASONING_KIND }?.let { a.put("reasoning_content", it.payload) }
                        }
                    }
                    msgs.put(a)
                }
                is ModelMessage.ToolReply -> {
                    msgs.put(JSONObject().put("role", "tool").put("tool_call_id", m.callId).put("content", if (m.isError) "ERROR: ${m.content}" else m.content))
                    // Chat tool messages carry text only: tool images follow as one user message after the replies.
                    pendingImages.addAll(m.imagePaths.mapNotNull(images::load))
                }
            }
        }
        flushImages()
        o.put("messages", msgs)
        if (request.tools.isNotEmpty()) {
            val tools = JSONArray()
            request.tools.forEach { t ->
                tools.put(JSONObject().put("type", "function").put("function", JSONObject().put("name", naming.wire(t.name)).put("description", t.description).put("parameters", schemaObject(t.parametersSchema))))
            }
            o.put("tools", tools)
            // Only OpenRouter documents parallel_tool_calls here; strict compatible servers reject unknown fields.
            if (provider == ProviderId.OPENROUTER && shape.dialect != null) o.put("parallel_tool_calls", shape.parallelToolCalls)
        }
        shape.responseSchema?.let { schema ->
            if (provider == ProviderId.DEEPSEEK) {
                o.put("response_format", JSONObject().put("type", "json_object"))
            } else {
                o.put("response_format", JSONObject().put("type", "json_schema").put("json_schema", JSONObject().put("name", "answer").put("strict", true).put("schema", schemaObject(schema))))
            }
        }
        val effort = shape.thinking.effort ?: request.effort
        if (provider == ProviderId.OPENROUTER) {
            if (effort != null) o.put("reasoning", JSONObject().put("effort", if (effort == "minimal") "low" else effort))
            if (openRouterProviders.isNotEmpty()) o.put("provider", JSONObject().put("order", JSONArray(openRouterProviders)))
        }
        return o
    }

    override fun decoder(request: ModelRequest, naming: ToolNaming): StreamDecoder = Decoder(naming)

    private inner class Decoder(private val naming: ToolNaming) : StreamDecoder {
        private val ids = HashMap<Int, String>()
        private val open = LinkedHashSet<String>()
        private val reasoning = StringBuilder()
        private var finishReason: String? = null
        private var usage: ModelEvent.Usage? = null
        private var sawTool = false
        private var minted = 0
        override var finished = false
            private set

        override fun onEvent(event: SseEvent): List<ModelEvent> {
            if (finished) return emptyList()
            if (event.isDone) return finish()
            val o = runCatching { JSONObject(event.data) }.getOrNull() ?: return emptyList()
            val out = ArrayList<ModelEvent>()
            o.optObj("error")?.let { e ->
                finished = true
                val code = e.opt("code")?.toString().orEmpty()
                val kind = when {
                    HttpErrors.isContextTooLong(code + " " + e.optString("message")) -> ProviderErrorKind.CONTEXT_TOO_LONG
                    code == "429" || code.contains("rate") -> ProviderErrorKind.RATE_LIMIT
                    code.startsWith("5") -> ProviderErrorKind.SERVER
                    code == "402" || code.contains("quota") -> ProviderErrorKind.QUOTA
                    code == "401" || code == "403" -> ProviderErrorKind.AUTH
                    else -> ProviderErrorKind.SERVER
                }
                return listOf(ModelEvent.Failed(ProviderError(kind, HttpErrors.clean(e.optString("message").ifBlank { "erreur du fournisseur" }))))
            }
            o.optObj("usage")?.let { u ->
                val details = u.optObj("prompt_tokens_details")
                val cached = details?.longOr("cached_tokens") ?: u.longOr("prompt_cache_hit_tokens")
                val reasoningTokens = u.optObj("completion_tokens_details")?.longOr("reasoning_tokens") ?: 0
                usage = ModelEvent.Usage(u.longOr("prompt_tokens"), u.longOr("completion_tokens"), cached, 0, reasoningTokens)
            }
            val choices = o.optJSONArray("choices") ?: return out
            if (choices.length() == 0) return out
            val ch = choices.getJSONObject(0)
            val d = ch.optObj("delta")
            if (d != null) {
                val rc = d.optString("reasoning_content").takeIf { d.has("reasoning_content") && !d.isNull("reasoning_content") }
                    ?: d.optString("reasoning").takeIf { d.has("reasoning") && !d.isNull("reasoning") }
                if (!rc.isNullOrEmpty()) { reasoning.append(rc); out.add(ModelEvent.ThinkingDelta(rc)) }
                if (d.has("content") && !d.isNull("content")) d.optString("content").takeIf { it.isNotEmpty() }?.let { out.add(ModelEvent.TextDelta(it)) }
                d.optJSONArray("tool_calls")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val tc = arr.getJSONObject(i)
                        val index = tc.optInt("index", i)
                        val fn = tc.optObj("function")
                        var id = ids[index]
                        if (id == null) {
                            id = tc.optString("id").ifEmpty { "call_${++minted}" }
                            ids[index] = id
                            open.add(id)
                            sawTool = true
                            out.add(ModelEvent.ToolCallStart(id, naming.neutral(fn?.optString("name").orEmpty())))
                        }
                        val frag = fn?.optString("arguments").orEmpty()
                        if (frag.isNotEmpty()) out.add(ModelEvent.ToolCallArgs(id, frag))
                    }
                }
            }
            if (ch.has("finish_reason") && !ch.isNull("finish_reason")) {
                finishReason = ch.optString("finish_reason")
                closeTools(out)
            }
            return out
        }

        private fun closeTools(out: MutableList<ModelEvent>) {
            open.forEach { out.add(ModelEvent.ToolCallEnd(it)) }
            open.clear()
        }

        private fun finish(): List<ModelEvent> {
            finished = true
            val out = ArrayList<ModelEvent>()
            closeTools(out)
            if (provider == ProviderId.DEEPSEEK && reasoning.isNotEmpty()) {
                out.add(ModelEvent.ProviderState(null, OpaqueBlock(ToolDialect.OPENAI_CHAT_COMPAT, REASONING_KIND, reasoning.toString())))
            }
            usage?.let(out::add)
            out.add(ModelEvent.Finished(reasonOf(finishReason, sawTool)))
            return out
        }

        override fun onEnd(cutMidEvent: Boolean): List<ModelEvent> {
            if (finished) return emptyList()
            // Some compatible servers end without [DONE] but after a finish_reason: that answer is complete.
            if (finishReason != null && !cutMidEvent) return finish()
            finished = true
            return listOf(ModelEvent.Failed(ProviderError(ProviderErrorKind.NETWORK, "réponse incomplète (connexion coupée)")))
        }
    }

    companion object {
        const val REASONING_KIND = "reasoning_content"

        /**
         * LT-6: OpenAI's own Chat Completions endpoint takes `max_completion_tokens`; its reasoning models (o-series,
         * gpt-5…) answer 400 to `max_tokens`, which OpenAI lists as deprecated. Every other OpenAI-compatible server
         * (DeepSeek, OpenRouter, Meta, local servers) keeps `max_tokens`, the field they document. Only the host
         * api.openai.com switches. UNVERIFIED: from OpenAI's published API reference, not from a live call here.
         */
        fun outputTokenField(baseUrl: String): String {
            val host = runCatching { java.net.URI(baseUrl.trim()).host }.getOrNull().orEmpty()
            return if (host.equals("api.openai.com", ignoreCase = true)) "max_completion_tokens" else "max_tokens"
        }

        fun reasonOf(reason: String?, sawTool: Boolean): FinishReason = when (reason) {
            "tool_calls", "function_call" -> FinishReason.TOOL_USE
            "length" -> FinishReason.MAX_TOKENS
            "content_filter" -> FinishReason.CONTENT_FILTER
            null, "stop", "eos", "end_turn" -> if (sawTool) FinishReason.TOOL_USE else FinishReason.END_TURN
            else -> if (sawTool) FinishReason.TOOL_USE else FinishReason.OTHER
        }
    }
}
