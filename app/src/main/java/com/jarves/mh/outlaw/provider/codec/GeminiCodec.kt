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
import java.util.concurrent.atomic.AtomicLong

/** A server-side cached prefix (Gemini `cachedContents`): its resource name and how many leading messages it holds. */
data class CachedPrefix(val name: String, val messagesCovered: Int, val expiresAtMillis: Long)

/**
 * Gemini API generateContent (§7.1, the FIRST wire: it is also the person's way past the agy 403):
 * `POST {base}/v1beta/models/{model}:streamGenerateContent?alt=sse`, `x-goog-api-key`, native function calling
 * (`functionDeclarations` with full JSON Schema in `parametersJsonSchema`, `functionCall`/`functionResponse` parts),
 * thinking (`thinkingLevel` for Gemini 3, `thinkingBudget` for 2.5), thought signatures carried back on function-call
 * parts, implicit caching (stable prefix) and explicit `cachedContents` for long runs.
 * Gemini sends whole function calls (no argument fragments) and no call ids, so ids are minted here.
 * Public references: https://ai.google.dev/gemini-api/docs/function-calling , …/thinking , …/thought-signatures ,
 * …/caching , https://ai.google.dev/api/generate-content .
 */
class GeminiCodec(
    private val images: ImageSource = ImageSource.files(),
    /** The live cached prefix for a cache key, when one exists (HttpModelProvider manages creation and expiry). */
    private val cached: (String) -> CachedPrefix? = { null },
) : WireCodec {
    override val dialect = ToolDialect.GEMINI_FUNCTIONS
    private val counter = AtomicLong(System.currentTimeMillis() % 1_000_000)

    override fun buildCall(request: ModelRequest, config: ProviderConfig, secret: String, naming: ToolNaming): HttpCall =
        HttpCall(
            "POST",
            Urls.join(config.baseUrl, "/v1beta/models/${config.model}:streamGenerateContent") + "?alt=sse",
            mapOf("x-goog-api-key" to secret, "content-type" to "application/json", "accept" to "text/event-stream"),
            body(request, config.model, naming).toString(),
        )

    fun body(request: ModelRequest, model: String, naming: ToolNaming): JSONObject {
        val shape = request.shape
        val prefix = shape.cacheKey?.let(cached)?.takeIf { it.messagesCovered in 1..request.messages.size }
        val o = JSONObject()
        if (prefix != null) {
            o.put("cachedContent", prefix.name)
        } else {
            if (request.system.isNotEmpty()) o.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", request.system))))
            tools(request, naming)?.let { o.put("tools", it) }
        }
        o.put("contents", contents(request.messages, prefix?.messagesCovered ?: 0, naming))
        val gen = JSONObject().put("maxOutputTokens", request.maxOutputTokens)
        thinkingConfig(model, shape.thinking.effort ?: request.effort, shape.thinking.budgetTokens)?.let { gen.put("thinkingConfig", it) }
        shape.responseSchema?.let { gen.put("responseMimeType", "application/json").put("responseJsonSchema", schemaObject(it)) }
        o.put("generationConfig", gen)
        return o
    }

    /** Body of the `cachedContents` create call for the first [covered] messages (system + tools + stable prefix). */
    fun cacheCreateCall(request: ModelRequest, config: ProviderConfig, secret: String, naming: ToolNaming, covered: Int, ttlSeconds: Int): HttpCall {
        val o = JSONObject().put("model", "models/${config.model}").put("ttl", "${ttlSeconds}s")
        if (request.system.isNotEmpty()) o.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", request.system))))
        tools(request, naming)?.let { o.put("tools", it) }
        o.put("contents", contents(request.messages.take(covered), 0, naming))
        return HttpCall("POST", Urls.join(config.baseUrl, "/v1beta/cachedContents"), mapOf("x-goog-api-key" to secret, "content-type" to "application/json"), o.toString())
    }

    private fun tools(request: ModelRequest, naming: ToolNaming): JSONArray? {
        if (request.tools.isEmpty()) return null
        val decls = JSONArray()
        request.tools.forEach { t ->
            decls.put(JSONObject().put("name", naming.wire(t.name)).put("description", t.description).put("parametersJsonSchema", schemaObject(t.parametersSchema)))
        }
        return JSONArray().put(JSONObject().put("functionDeclarations", decls))
    }

    private fun contents(messages: List<ModelMessage>, skip: Int, naming: ToolNaming): JSONArray {
        val out = JSONArray()
        var role: String? = null
        var parts = JSONArray()
        fun flush() {
            if (role != null && parts.length() > 0) out.put(JSONObject().put("role", role).put("parts", parts))
            parts = JSONArray()
        }
        fun open(r: String) { if (role != r) { flush(); role = r } }
        messages.drop(skip).forEach { m ->
            when (m) {
                is ModelMessage.User -> {
                    open("user")
                    m.imagePaths.mapNotNull(images::load).forEach { (mime, b64) -> parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", mime).put("data", b64))) }
                    parts.put(JSONObject().put("text", m.text.ifEmpty { "…" }))
                }
                is ModelMessage.Assistant -> {
                    open("model")
                    if (m.text.isNotEmpty() || m.toolCalls.isEmpty()) parts.put(JSONObject().put("text", m.text.ifEmpty { "…" }))
                    m.toolCalls.forEachIndexed { i, c ->
                        val part = JSONObject().put("functionCall", JSONObject().put("name", naming.wire(c.name)).put("args", parseArgs(c.argumentsJson)))
                        // Gemini 3 validates the signature of the first call of a step; a call we never saw signed
                        // (failover, restored run) gets the documented bypass value.
                        val sig = c.signature ?: if (i == 0) SKIP_SIGNATURE else null
                        sig?.let { part.put("thoughtSignature", it) }
                        parts.put(part)
                    }
                }
                is ModelMessage.ToolReply -> {
                    open("user")
                    val resp = if (m.isError) JSONObject().put("error", m.content) else JSONObject().put("output", m.content)
                    parts.put(JSONObject().put("functionResponse", JSONObject().put("name", naming.wire(m.toolName)).put("response", resp)))
                    m.imagePaths.mapNotNull(images::load).forEach { (mime, b64) -> parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", mime).put("data", b64))) }
                }
            }
        }
        flush()
        return out
    }

    override fun decoder(request: ModelRequest, naming: ToolNaming): StreamDecoder = Decoder(naming)

    private inner class Decoder(private val naming: ToolNaming) : StreamDecoder {
        private var finishReason: String? = null
        private var usage: ModelEvent.Usage? = null
        private var sawTool = false
        override var finished = false
            private set

        override fun onEvent(event: SseEvent): List<ModelEvent> {
            if (finished) return emptyList()
            val o = runCatching { JSONObject(event.data) }.getOrNull() ?: return emptyList()
            o.optObj("error")?.let { e ->
                finished = true
                val status = e.optString("status")
                val kind = when {
                    HttpErrors.isContextTooLong(e.optString("message")) -> ProviderErrorKind.CONTEXT_TOO_LONG
                    status == "RESOURCE_EXHAUSTED" -> ProviderErrorKind.RATE_LIMIT
                    status == "UNAVAILABLE" || status == "INTERNAL" || e.optInt("code") >= 500 -> ProviderErrorKind.SERVER
                    status == "PERMISSION_DENIED" || status == "UNAUTHENTICATED" -> ProviderErrorKind.AUTH
                    else -> ProviderErrorKind.BAD_REQUEST
                }
                return listOf(ModelEvent.Failed(ProviderError(kind, HttpErrors.clean(e.optString("message").ifBlank { status }))))
            }
            val out = ArrayList<ModelEvent>()
            o.optObj("usageMetadata")?.let { u ->
                val thoughts = u.longOr("thoughtsTokenCount")
                usage = ModelEvent.Usage(u.longOr("promptTokenCount"), u.longOr("candidatesTokenCount") + thoughts, u.longOr("cachedContentTokenCount"), 0, thoughts)
            }
            o.optObj("promptFeedback")?.optString("blockReason")?.takeIf { it.isNotEmpty() }?.let { reason ->
                finished = true
                return listOf(ModelEvent.Failed(ProviderError(ProviderErrorKind.BAD_REQUEST, "demande bloquée par Gemini ($reason)")))
            }
            val cand = o.optJSONArray("candidates")?.optJSONObject(0) ?: return out
            val parts = cand.optObj("content")?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val p = parts.getJSONObject(i)
                    val fc = p.optObj("functionCall")
                    when {
                        fc != null -> {
                            sawTool = true
                            val id = fc.optString("id").ifEmpty { "gc_${counter.incrementAndGet()}" }
                            out.add(ModelEvent.ToolCallStart(id, naming.neutral(fc.optString("name"))))
                            out.add(ModelEvent.ToolCallArgs(id, (fc.optJSONObject("args") ?: JSONObject()).toString()))
                            out.add(ModelEvent.ToolCallEnd(id))
                            // Contract v2: a call-bound ProviderState becomes that call's ToolCall.signature.
                            p.optString("thoughtSignature").takeIf { it.isNotEmpty() }?.let { out.add(ModelEvent.ProviderState(id, OpaqueBlock(ToolDialect.GEMINI_FUNCTIONS, "thought", it))) }
                        }
                        p.has("text") -> {
                            val t = p.optString("text")
                            if (t.isNotEmpty()) out.add(if (p.optBoolean("thought")) ModelEvent.ThinkingDelta(t) else ModelEvent.TextDelta(t))
                        }
                    }
                }
            }
            cand.optString("finishReason").takeIf { it.isNotEmpty() && it != "FINISH_REASON_UNSPECIFIED" }?.let { finishReason = it }
            return out
        }

        private fun finish(): List<ModelEvent> {
            finished = true
            val out = ArrayList<ModelEvent>()
            usage?.let(out::add)
            if (finishReason == "MALFORMED_FUNCTION_CALL") {
                return out + ModelEvent.Failed(ProviderError(ProviderErrorKind.SERVER, "appel d’outil mal formé par le modèle (nouvel essai)"))
            }
            out.add(
                ModelEvent.Finished(
                    when (finishReason) {
                        "SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII", "IMAGE_SAFETY" -> FinishReason.CONTENT_FILTER
                        "MAX_TOKENS" -> FinishReason.MAX_TOKENS
                        null, "STOP" -> if (sawTool) FinishReason.TOOL_USE else FinishReason.END_TURN
                        else -> if (sawTool) FinishReason.TOOL_USE else FinishReason.OTHER
                    },
                ),
            )
            return out
        }

        override fun onEnd(cutMidEvent: Boolean): List<ModelEvent> {
            if (finished) return emptyList()
            if (finishReason != null && !cutMidEvent) return finish()
            finished = true
            return listOf(ModelEvent.Failed(ProviderError(ProviderErrorKind.NETWORK, "réponse incomplète (connexion coupée)")))
        }
    }

    companion object {
        /** Documented value for function calls Outlaw has no signature for (https://ai.google.dev/gemini-api/docs/thought-signatures). */
        const val SKIP_SIGNATURE = "skip_thought_signature_validator"

        /**
         * Gemini 3 takes `thinkingLevel` (Pro: low|high; Flash also minimal|medium); 2.5 takes `thinkingBudget`
         * (Flash 0 = off; Pro cannot turn thinking off, 128 is its floor). Null = model default.
         */
        fun thinkingConfig(model: String, effort: String?, budget: Int?): JSONObject? {
            val m = model.lowercase()
            if (m.startsWith("gemini-3")) {
                val pro = m.contains("pro")
                val level = when (effort) {
                    null, "", "none", "off" -> if (pro) "low" else "minimal"
                    "minimal" -> if (pro) "low" else "minimal"
                    "low" -> "low"
                    "medium" -> if (pro) "high" else "medium"
                    else -> "high"
                }
                return JSONObject().put("thinkingLevel", level).put("includeThoughts", level != "minimal")
            }
            if (m.startsWith("gemini-2.5")) {
                val pro = m.contains("pro")
                val b = budget ?: when (effort) {
                    "low" -> 1_024
                    "medium" -> 8_192
                    "high" -> 24_576
                    else -> if (pro) 128 else 0
                }
                val clamped = if (pro) b.coerceAtLeast(128) else b
                return JSONObject().put("thinkingBudget", clamped).put("includeThoughts", clamped > 0)
            }
            return null
        }
    }
}
