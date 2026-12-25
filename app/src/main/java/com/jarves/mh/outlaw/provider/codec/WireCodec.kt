package com.jarves.mh.outlaw.provider.codec

import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ToolDialect
import com.jarves.mh.outlaw.provider.sse.SseEvent
import org.json.JSONObject
import java.io.File
import java.util.Base64

/** One HTTP request a codec wants sent. [body] is UTF-8 JSON; the secret is already in [headers] (never logged). */
class HttpCall(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val body: String?,
) {
    /** Headers with every credential masked, for logs and diagnostics. */
    fun redactedHeaders(): Map<String, String> = headers.mapValues { (k, v) -> if (k.lowercase() in SECRET_HEADERS) "…" + v.takeLast(4).takeIf { v.length > 12 }.orEmpty() else v }

    override fun toString(): String = "HttpCall($method ${url.substringBefore('?')}, headers=${redactedHeaders()})"

    companion object {
        val SECRET_HEADERS = setOf("authorization", "x-api-key", "x-goog-api-key")
    }
}

/**
 * Neutral tool name (H3's registry) ↔ the name the model was trained on (the profile's `toolNames`, §7.3):
 * outgoing specs and history use [wire], incoming calls are mapped back with [neutral] so the registry resolves them.
 */
class ToolNaming(private val neutralToWire: Map<String, String>) {
    private val wireToNeutral = neutralToWire.entries.associate { (k, v) -> v to k }
    fun wire(neutral: String): String = neutralToWire[neutral] ?: neutral
    fun neutral(wire: String): String = wireToNeutral[wire] ?: wire

    companion object {
        val IDENTITY = ToolNaming(emptyMap())
    }
}

/** HF126 LT-3: the image type from its first bytes (JPEG, PNG, WebP, GIF), or null. */
fun sniffImageMime(b: ByteArray): String? {
    fun at(i: Int, s: String) = b.size >= i + s.length && s.indices.all { b[i + it] == s[it].code.toByte() }
    return when {
        b.size >= 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte() -> "image/jpeg"
        b.size >= 4 && b[0] == 0x89.toByte() && at(1, "PNG") -> "image/png"
        at(0, "RIFF") && at(8, "WEBP") -> "image/webp"
        at(0, "GIF8") -> "image/gif"
        else -> null
    }
}

/** Reads an image attached to a user message (the composer's « Montre le bug » capture, ~80 kB). */
fun interface ImageSource {
    /** (mimeType, base64) or null when unreadable / too big. */
    fun load(path: String): Pair<String, String>?

    companion object {
        /** At most [max] bytes of [s], without the API-33 InputStream.readNBytes. */
        internal fun readAtMost(s: java.io.InputStream, max: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (out.size() < max) {
                val n = s.read(buf, 0, minOf(buf.size, max - out.size()))
                if (n < 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }

        /** Reads from disk, refuses files above [maxBytes] so one image can't eat the 4G budget. */
        fun files(maxBytes: Long = 1_500_000): ImageSource = ImageSource { path ->
            val f = File(path)
            if (!f.isFile || f.length() > maxBytes) return@ImageSource null
            // ARCH-H (RV-126 #5, b2): one bounded read (a file that grows after the length check is refused, never
            // loaded whole), and the bytes alone decide the type: HEIC/AVIF/SVG or anything else unknown is refused
            // (the caller names it) instead of being sent under the extension's type and failing the whole step.
            // InputStream.readNBytes is API 33 (minSdk 28): on Android 9–12 it would throw and every image would be refused.
            val bytes = runCatching { f.inputStream().use { s -> readAtMost(s, (maxBytes + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) } }.getOrNull()
                ?: return@ImageSource null
            if (bytes.size > maxBytes) return@ImageSource null
            val mime = sniffImageMime(bytes) ?: return@ImageSource null
            mime to Base64.getEncoder().encodeToString(bytes)
        }
    }
}

/** Turns one stream's SSE events into [ModelEvent]s. A decoder is single-use (one per HTTP response). */
interface StreamDecoder {
    /** Events produced by one SSE event (may be empty). Never emits Finished/Failed twice. */
    fun onEvent(event: SseEvent): List<ModelEvent>
    /**
     * The body ended. Returns the terminal event if none was emitted yet: a stream that ended without its
     * provider's end marker is a NETWORK failure (4G drop) so the loop can retry the step.
     */
    fun onEnd(cutMidEvent: Boolean): List<ModelEvent>
    val finished: Boolean
}

/** One wire format (NATIVE_HARNESS §7.1). Stateless apart from the shared [ReasoningCarry]. */
interface WireCodec {
    val dialect: ToolDialect
    fun buildCall(request: ModelRequest, config: ProviderConfig, secret: String, naming: ToolNaming = ToolNaming.IDENTITY): HttpCall
    fun decoder(request: ModelRequest, naming: ToolNaming = ToolNaming.IDENTITY): StreamDecoder
    /** Maps a non-2xx answer (status, body text, Retry-After header) to a [ProviderError]. */
    fun errorFor(status: Int, body: String, retryAfter: String?): ProviderError = HttpErrors.map(status, body, retryAfter)
}

/** Status mapping shared by all wires (§7.1): 401/403 AUTH, 402/quota QUOTA, 429 RATE_LIMIT + Retry-After, 5xx SERVER. */
object HttpErrors {
    fun map(status: Int, body: String, retryAfter: String?): ProviderError {
        val msg = clean(messageOf(body).ifBlank { "HTTP $status" }).take(400)
        val lower = body.lowercase()
        val retryMs = parseRetryAfter(retryAfter) ?: retryDelayFromBody(body)
        val kind = when {
            status == 401 || status == 403 -> if (lower.contains("quota") && status == 403) ProviderErrorKind.QUOTA else ProviderErrorKind.AUTH
            status == 402 -> ProviderErrorKind.QUOTA
            status == 429 -> if (isHardQuota(lower)) ProviderErrorKind.QUOTA else ProviderErrorKind.RATE_LIMIT
            status == 404 -> ProviderErrorKind.MODEL_UNAVAILABLE
            status == 408 -> ProviderErrorKind.NETWORK
            (status == 400 || status == 413 || status == 422) && isContextTooLong(lower) -> ProviderErrorKind.CONTEXT_TOO_LONG
            status == 529 || status in 500..599 -> ProviderErrorKind.SERVER
            status == 400 && (lower.contains("model") && (lower.contains("not found") || lower.contains("does not exist") || lower.contains("not supported"))) -> ProviderErrorKind.MODEL_UNAVAILABLE
            status == 400 && lower.contains("api key not valid") -> ProviderErrorKind.AUTH
            else -> ProviderErrorKind.BAD_REQUEST
        }
        return ProviderError(kind, msg, if (kind == ProviderErrorKind.RATE_LIMIT || kind == ProviderErrorKind.SERVER) retryMs else null)
    }

    /**
     * A 429 that says the plan/credit is exhausted (OpenAI insufficient_quota, a daily free-tier limit) is not worth retrying.
     * Not the bare word "billing": OpenAI's per-minute 429 for low tiers links ".../account/billing" (RV-H2 SHOULD) and is transient.
     */
    private fun isHardQuota(lower: String): Boolean =
        lower.contains("insufficient_quota") || lower.contains("per day") || lower.contains("perday") ||
            lower.contains("credit balance") || lower.contains("insufficient balance")

    /** The prompt is over the model's window (each vendor's own words); H5 compacts and retries once. */
    fun isContextTooLong(text: String): Boolean {
        val t = text.lowercase()
        return CONTEXT_WORDS.any { t.contains(it) }
    }

    private val CONTEXT_WORDS = listOf(
        "prompt is too long", // Anthropic
        "context_length_exceeded", "maximum context length", "context window", // OpenAI, DeepSeek, OpenRouter
        "input token count", "exceeds the maximum number of tokens", // Gemini
        "too many tokens", "reduce the length",
    )

    /**
     * A provider message safe to show and log (contract v2): query strings are cut from any URL (a Gemini key may ride
     * in `?key=`), credential-looking tokens are masked. The rest of the words stay, so the person reads the real reason.
     */
    fun clean(message: String): String = message
        .replace(Regex("(https?://[^\\s?\"']+)\\?[^\\s\"']*"), "$1")
        .replace(Regex("(?i)(key|token|api_key|access_token)=[^&\\s\"')]+"), "$1=…")
        .replace(Regex("\\b(AIza[0-9A-Za-z_-]{20,}|sk-[A-Za-z0-9_-]{16,}|sk-ant-[A-Za-z0-9_-]{16,})"), "…")

    /** Retry-After: seconds or an HTTP date (dates are ignored: no clock trust on a phone). */
    fun parseRetryAfter(value: String?): Long? = value?.trim()?.toDoubleOrNull()?.let { (it * 1000).toLong() }

    /** Gemini puts `"retryDelay": "17s"` in its RetryInfo detail. */
    private fun retryDelayFromBody(body: String): Long? =
        Regex("\"retryDelay\"\\s*:\\s*\"([0-9.]+)s\"").find(body)?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 1000).toLong() }

    fun messageOf(body: String): String = runCatching {
        val o = JSONObject(body)
        val obj = o.optJSONObject("error")
        val text = o.optString("error")
        if (obj != null) obj.optString("message").ifBlank { obj.optString("type") } else text.ifBlank { o.optString("message") }
    }.getOrDefault(body.take(200))
}

/** Small JSON helpers over org.json (on Android it is the platform's; on the JVM tests it is org.json:json). */
internal fun parseArgs(json: String): Any = runCatching { JSONObject(json.ifBlank { "{}" }) }.getOrElse { JSONObject().put("_raw", json) }

internal fun schemaObject(schema: String): JSONObject =
    runCatching { JSONObject(schema.ifBlank { "{\"type\":\"object\",\"properties\":{}}" }) }.getOrElse { JSONObject().put("type", "object").put("properties", JSONObject()) }

internal fun JSONObject.optObj(name: String): JSONObject? = optJSONObject(name)

internal fun JSONObject.longOr(name: String, default: Long = 0): Long = if (has(name) && !isNull(name)) optLong(name, default) else default
