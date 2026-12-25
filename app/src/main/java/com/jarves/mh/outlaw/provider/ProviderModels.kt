package com.jarves.mh.outlaw.provider

import com.jarves.mh.outlaw.provider.codec.AnthropicCodec
import com.jarves.mh.outlaw.provider.codec.HttpCall
import com.jarves.mh.outlaw.provider.codec.HttpErrors
import com.jarves.mh.outlaw.provider.codec.Urls
import com.jarves.mh.outlaw.core.ProviderErrorKind
import org.json.JSONObject
import java.io.IOException

/** One model a key can use, for ModelSheet's families in the « Outlaw » engine (scope 4, MASTER_SPEC 4.3). */
data class ModelInfo(
    val id: String,
    val displayName: String,
    val inputTokenLimit: Long? = null,
    val supportsThinking: Boolean? = null,
    /** OpenRouter « :free » models and Gemini's free tier are labelled « gratuit » in the picker (HA 81). */
    val free: Boolean = false,
)

sealed interface ModelListResult {
    data class Ok(val models: List<ModelInfo>) : ModelListResult
    data class Failed(val status: KeyStatus, val message: String) : ModelListResult
}

/**
 * Lists models for a key with one cheap GET (also the key check of « Clés & moteurs »: 200 = OK, 401/403 = INVALID,
 * 402/quota = NO_QUOTA, network = UNREACHABLE). Filters to chat/generation models so the picker stays short.
 * Endpoints (public docs): Gemini GET /v1beta/models (https://ai.google.dev/api/models#method:-models.list),
 * OpenAI-compatible GET /v1/models, Anthropic GET /v1/models (https://docs.anthropic.com/en/api/models-list),
 * OpenRouter GET /api/v1/models (https://openrouter.ai/docs/api-reference/list-available-models).
 */
class ProviderModels(
    private val transport: HttpTransport = UrlConnectionTransport(),
    private val net: NetConfig = NetConfig(),
    /** MCPX-A8: Meta « Mode contributeur » models are listed only when the person opted in (never by default). */
    private val contributorMode: () -> Boolean = { false },
) {
    fun callFor(id: ProviderId, baseUrl: String, secret: String): HttpCall = when (id) {
        ProviderId.GEMINI -> HttpCall("GET", Urls.join(baseUrl, "/v1beta/models") + "?pageSize=200", mapOf("x-goog-api-key" to secret), null)
        ProviderId.ANTHROPIC -> HttpCall("GET", Urls.join(baseUrl, "/v1/models") + "?limit=100", mapOf("x-api-key" to secret, "anthropic-version" to AnthropicCodec.API_VERSION), null)
        else -> HttpCall("GET", Urls.join(baseUrl, "/v1/models"), mapOf("authorization" to "Bearer $secret"), null)
    }

    fun list(id: ProviderId, baseUrl: String, secret: String): ModelListResult {
        val call = callFor(id, baseUrl, secret)
        return try {
            transport.open(call, net, false).use { r ->
                val text = HttpModelProvider.readCapped(r.body, 4 * 1024 * 1024)
                if (r.status !in 200..299) {
                    val err = HttpErrors.map(r.status, text, null)
                    val status = when (err.kind) {
                        // RV-H1b2 MUST 1b: only a provider that says the KEY is rejected makes it INVALID; a captive portal,
                        // a region block, a disabled API or an org permission is the network's or the account's, not the key's.
                        ProviderErrorKind.AUTH -> if (keyRejected(r.status, text)) KeyStatus.INVALID else KeyStatus.UNREACHABLE
                        ProviderErrorKind.QUOTA -> KeyStatus.NO_QUOTA
                        ProviderErrorKind.NETWORK, ProviderErrorKind.SERVER -> KeyStatus.UNREACHABLE
                        // A 429 still proves the key is valid.
                        ProviderErrorKind.RATE_LIMIT -> return ModelListResult.Ok(emptyList())
                        // RV-H1b3 SHOULD 1: anything else (a 407 proxy page, Gemini's 400 « location not supported »)
                        // is INVALID only when the provider's own words reject the key.
                        else -> if (keyRejected(r.status, text)) KeyStatus.INVALID else KeyStatus.UNREACHABLE
                    }
                    return ModelListResult.Failed(status, err.message)
                }
                ModelListResult.Ok(parse(id, text, contributorMode()))
            }
        } catch (e: IOException) {
            ModelListResult.Failed(KeyStatus.UNREACHABLE, e.javaClass.simpleName)
        }
    }

    companion object {
        /**
         * Whether a 401/403 (or Gemini's 400 « API key not valid ») says the key itself is rejected. Not the key's fault,
         * so never INVALID: a body that is not the provider's JSON (captive portal, carrier proxy, Cloudflare page),
         * OpenAI's `unsupported_country_region_territory`, Anthropic's `permission_error` (model/feature not allowed for
         * the org), Gemini's PERMISSION_DENIED for an API that is not enabled (SERVICE_DISABLED, « has not been used in
         * project »). A 401 from the provider's JSON is a rejection (OpenAI invalid_api_key, Anthropic
         * authentication_error, DeepSeek « Authentication Fails »); a 403 only when its words name the key.
         */
        fun keyRejected(status: Int, body: String): Boolean {
            val json = runCatching { JSONObject(body.trim()) }.getOrNull() ?: return false
            if (!json.has("error") && !json.has("message")) return false
            val lower = body.lowercase()
            if (NOT_THE_KEY.any { lower.contains(it) }) return false
            if (KEY_WORDS.any { lower.contains(it) }) return true
            return status == 401
        }

        private val NOT_THE_KEY = listOf(
            "unsupported_country", "country, region, or territory", "permission_error", "service_disabled",
            "has not been used in project", "api has not been used", "accessnotconfigured",
        )
        private val KEY_WORDS = listOf(
            "invalid_api_key", "incorrect api key", "invalid api key", "api key not valid", "api_key_invalid",
            "invalid x-api-key", "authentication_error", "api key expired", "api_key_expired", "unregistered callers",
            // RV-H1b3 SHOULD 3: Gemini's 403 « Your API key was reported as leaked » — the key is dead, replace it.
            "reported as leaked",
        )

        fun parse(id: ProviderId, text: String, contributorMode: Boolean = false): List<ModelInfo> {
            val o = runCatching { JSONObject(text) }.getOrNull() ?: return emptyList()
            return when (id) {
                ProviderId.GEMINI -> {
                    val arr = o.optJSONArray("models") ?: return emptyList()
                    (0 until arr.length()).mapNotNull { i ->
                        val m = arr.optJSONObject(i) ?: return@mapNotNull null
                        val methods = m.optJSONArray("supportedGenerationMethods")
                        val gen = methods == null || (0 until methods.length()).any { methods.optString(it) == "generateContent" }
                        val name = m.optString("name").removePrefix("models/")
                        if (!gen || !name.startsWith("gemini")) return@mapNotNull null
                        ModelInfo(name, m.optString("displayName").ifEmpty { name }, m.optLong("inputTokenLimit").takeIf { it > 0 }, m.optBoolean("thinking", false).takeIf { m.has("thinking") })
                    }
                }
                else -> {
                    val arr = o.optJSONArray("data") ?: return emptyList()
                    (0 until arr.length()).mapNotNull { i ->
                        val m = arr.optJSONObject(i) ?: return@mapNotNull null
                        val mid = m.optString("id")
                        if (mid.isEmpty() || NON_CHAT.any { mid.contains(it) }) return@mapNotNull null
                        if (id == ProviderId.META && (!MetaModels.isChatEngine(mid) || (!contributorMode && MetaModels.isContributor(mid)))) return@mapNotNull null
                        val ctx = m.optLong("context_length").takeIf { it > 0 }
                        val free = id == ProviderId.OPENROUTER && (mid.endsWith(":free") || m.optJSONObject("pricing")?.let { p -> p.optString("prompt") == "0" && p.optString("completion") == "0" } == true)
                        ModelInfo(mid, m.optString("display_name").ifEmpty { m.optString("name").ifEmpty { mid } }, ctx, null, free)
                    }
                }
            }
        }

        private val NON_CHAT = listOf("embedding", "embed", "tts", "whisper", "dall-e", "moderation", "image", "audio", "realtime", "transcribe", "search")
    }
}
