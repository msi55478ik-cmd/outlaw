package com.jarves.mh.outlaw.provider

import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import kotlin.random.Random
import kotlinx.coroutines.flow.Flow

/** The native engine's model vendors, in the order the « Clés & moteurs » screen lists them (Gemini first). */
enum class ProviderId(val stableId: String, val defaultBaseUrl: String) {
    GEMINI("gemini", "https://generativelanguage.googleapis.com"),
    DEEPSEEK("deepseek", "https://api.deepseek.com"),
    OPENAI_COMPATIBLE("openai-compatible", ""),
    ANTHROPIC("anthropic", "https://api.anthropic.com"),
    /** OpenAI's own API (Responses API, apply_patch); added by HX0b for the Codex-style profile. */
    OPENAI("openai", "https://api.openai.com"),
    OPENROUTER("openrouter", "https://openrouter.ai/api"),
    /** MCPX-A: Meta Model API (Muse Spark), OpenAI-compatible; the chat codec appends /v1/chat/completions. */
    META("meta", "https://api.meta.ai"),
}

/** Which provider, which endpoint, which model, and which stored key ([keyAlias]); never the key itself. */
data class ProviderConfig(
    val id: ProviderId,
    val model: String,
    val keyAlias: String,
    val baseUrl: String = id.defaultBaseUrl,
)

/**
 * One HTTPS model vendor (H2). [stream] is cold: collecting it sends one request (SSE where the vendor offers it)
 * and emits [ModelEvent]s ending with exactly one Finished or Failed. It never throws for HTTP or network
 * failures (they come back as [ModelEvent.Failed]); cancelling the collector aborts the request.
 * Retries are NOT inside [stream]: the loop applies [RetryPolicy] so a retry is visible and resumable.
 */
interface ModelProvider {
    val config: ProviderConfig
    fun stream(request: ModelRequest): Flow<ModelEvent>
}

/**
 * Backoff for retryable failures (4G drops, 429, 5xx). Delay = min(max, base * 2^attempt) minus up to [jitterRatio] of
 * it (so phones that lost the same cell do not retry in lockstep), or the provider's Retry-After (no jitter), capped.
 * A QUOTA error, or a Retry-After longer than [maxDelayMs], must PARK the run ([parks]), not loop.
 */
data class RetryPolicy(
    val maxAttempts: Int = 6,
    val baseDelayMs: Long = 2_000,
    val maxDelayMs: Long = 120_000,
    val jitterRatio: Double = 0.2,
) {
    fun delayFor(attempt: Int, retryAfterMs: Long?, random: Random = Random.Default): Long {
        if (retryAfterMs != null) return retryAfterMs.coerceIn(0L, maxDelayMs)
        val shift = attempt.coerceIn(0, 20)
        val full = (baseDelayMs shl shift).coerceAtMost(maxDelayMs)
        val ratio = jitterRatio.coerceIn(0.0, 1.0)
        if (ratio == 0.0) return full
        return full - (full * ratio * random.nextDouble()).toLong()
    }

    /** True when waiting would outlast a reasonable retry: the run ends PARKED (resumable), not FAILED, not looping. */
    fun parks(error: ProviderError): Boolean =
        error.kind == ProviderErrorKind.QUOTA || error.kind == ProviderErrorKind.BUDGET || (error.retryable && (error.retryAfterMs ?: 0L) > maxDelayMs)
}
