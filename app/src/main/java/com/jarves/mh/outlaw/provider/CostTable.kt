package com.jarves.mh.outlaw.provider

/**
 * Prices and the data/token meter hooks (scope 32 data side, MASTER_SPEC 1.9 meter, HA 82 usage report).
 *
 * Prices are USD per million tokens (input, output, cached input) by model-id prefix, the longest prefix wins.
 * They are the vendors' public list prices as known when this file was written (2026-10-15) and are NOT fetched live:
 * the « Clés & moteurs » screen lets the person correct one (`overrides`), and a model missing here shows tokens and
 * megabytes only, never an invented cost. Sources: https://ai.google.dev/gemini-api/docs/pricing ,
 * https://www.anthropic.com/pricing#api , https://platform.openai.com/docs/pricing , https://api-docs.deepseek.com/quick_start/pricing .
 */
data class Price(
    val inputPerMTok: Double,
    val outputPerMTok: Double,
    val cachedInputPerMTok: Double,
    /** Cache writes (Anthropic: 5-minute writes bill at 1.25× input). 0 = no separate rate: writes bill as plain input. */
    val cacheWritePerMTok: Double = 0.0,
)

class CostTable(private val overrides: Map<String, Price> = emptyMap()) {
    fun priceFor(model: String): Price? {
        val m = model.lowercase().substringAfterLast('/') // OpenRouter ids: "anthropic/claude-…"
        overrides.entries.filter { m.startsWith(it.key) }.maxByOrNull { it.key.length }?.let { return it.value }
        if (UNPRICED.any { m.startsWith(it) }) return null
        if (m.startsWith("muse-spark") && m.endsWith("-contributor")) return MUSE_CONTRIBUTOR
        DEFAULTS.entries.filter { m.startsWith(it.key) }.maxByOrNull { it.key.length }?.let { return it.value }
        return null
    }

    /**
     * Cost in micro-dollars of one call, or null when the model's price is unknown. [inputTokens] is the whole prompt
     * (contract v2 Usage: cache reads and cache writes included); cached input bills at the cached rate, cache writes at
     * the write rate (RV-H2 MUST 5), the rest at the input rate.
     */
    fun costMicros(model: String, inputTokens: Long, outputTokens: Long, cachedInputTokens: Long, cacheWriteTokens: Long = 0): Long? {
        val p = priceFor(model) ?: return null
        val fresh = (inputTokens - cachedInputTokens - cacheWriteTokens).coerceAtLeast(0)
        val writeRate = if (p.cacheWritePerMTok > 0) p.cacheWritePerMTok else p.inputPerMTok
        val usd = fresh * p.inputPerMTok / 1e6 + cachedInputTokens * p.cachedInputPerMTok / 1e6 +
            cacheWriteTokens * writeRate / 1e6 + outputTokens * p.outputPerMTok / 1e6
        return Math.round(usd * 1e6)
    }

    /** What the cache saved on one call, in micro-dollars (shown as « économisé grâce au cache »). */
    fun cacheSavingMicros(model: String, cachedInputTokens: Long): Long? {
        val p = priceFor(model) ?: return null
        return Math.round(cachedInputTokens * (p.inputPerMTok - p.cachedInputPerMTok))
    }

    companion object {
        val DEFAULTS: Map<String, Price> = linkedMapOf(
            "gemini-2.5-flash-lite" to Price(0.10, 0.40, 0.025),
            "gemini-2.5-flash" to Price(0.30, 2.50, 0.075),
            "gemini-2.5-pro" to Price(1.25, 10.0, 0.31),
            "gemini-3-pro" to Price(2.0, 12.0, 0.20),
            "gemini-3-flash" to Price(0.50, 3.0, 0.05),
            "deepseek-chat" to Price(0.28, 0.42, 0.028),
            "deepseek-reasoner" to Price(0.28, 0.42, 0.028),
            "claude-haiku-4" to Price(1.0, 5.0, 0.10, 1.25),
            "claude-sonnet-4" to Price(3.0, 15.0, 0.30, 3.75),
            "claude-opus-4-5" to Price(5.0, 25.0, 0.50, 6.25),
            "claude-opus-4-1" to Price(15.0, 75.0, 1.50, 18.75),
            "gpt-5-nano" to Price(0.05, 0.40, 0.005),
            "gpt-5-mini" to Price(0.25, 2.0, 0.025),
            "gpt-5" to Price(1.25, 10.0, 0.125),
            // MCPX-A8: Meta Muse, per 1M tokens, read 2026-10-17 (MCPX_PLAN §2).
            "muse-spark" to Price(1.25, 4.25, 0.15),
            "muse-wonder" to Price(4.0, 20.0, 0.20),
        )

        /** Prefixes a shorter DEFAULTS key would misprice (gpt-5-pro is ~12× gpt-5): unknown, never an invented cost. */
        val UNPRICED: List<String> = listOf("gpt-5-pro")

        /** Muse Spark « Mode contributeur » (opt-in): $0.10 in / $0.20 out / $0.002 cached (2026-10-17). */
        val MUSE_CONTRIBUTOR = Price(0.10, 0.20, 0.002)
    }
}

/** One finished model call as the meter sees it: tokens, cache, 4G bytes both ways, time, outcome. */
data class UsageSample(
    val provider: ProviderId,
    val model: String,
    val profileId: String?,
    val inputTokens: Long,
    val outputTokens: Long,
    val cachedInputTokens: Long,
    val bytesSent: Long,
    val bytesReceived: Long,
    val millis: Long,
    val costMicros: Long?,
    /** null = the call finished; else the failure kind's name (for the usage report: « ce qui a échoué »). */
    val failure: String?,
    val atMillis: Long,
    /** Contract v2 Usage: prompt tokens written to the provider's cache (part of [inputTokens]). */
    val cacheWriteTokens: Long = 0,
    /** Contract v2 Usage: reasoning tokens (part of [outputTokens]). */
    val reasoningTokens: Long = 0,
)

/** The meter's sink (H8's BudgetGuard / the « data du jour » status line). Must not block: called on the network thread. */
fun interface UsageMeter {
    fun record(sample: UsageSample)

    companion object {
        val NONE = UsageMeter { }
    }
}

/** A thread-safe in-memory meter with daily totals, enough for the budget cap and tests; the UI lane may persist it. */
class InMemoryUsageMeter : UsageMeter {
    private val samples = ArrayList<UsageSample>()

    @Synchronized override fun record(sample: UsageSample) {
        samples.add(sample)
        if (samples.size > 2_000) samples.subList(0, 1_000).clear()
    }

    @Synchronized fun all(): List<UsageSample> = samples.toList()

    @Synchronized fun bytesSince(sinceMillis: Long): Long = samples.filter { it.atMillis >= sinceMillis }.sumOf { it.bytesSent + it.bytesReceived }

    @Synchronized fun costMicrosSince(sinceMillis: Long): Long = samples.filter { it.atMillis >= sinceMillis }.sumOf { it.costMicros ?: 0 }
}
