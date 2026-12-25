package com.jarves.mh.v2arch.telemetry

import com.jarves.mh.outlaw.provider.CostTable
import org.json.JSONObject

/**
 * B4.4 gap #5: the token counts (and the cost, when it is known) that Claude Code and Gemini CLI report themselves, read
 * for the same gauge as the native engine and Antigravity. Pure, so every shape is pinned on the JVM.
 *
 * - Claude Code (`--output-format stream-json --include-partial-messages`): each model step streams `message_start`
 *   (its prompt: input + cache-read + cache-write tokens) then `message_delta` (its answer's output tokens); the
 *   `result` line closes the turn with the turn's `usage` and `total_cost_usd` (Claude Code's own price of the turn).
 * - Gemini CLI 0.65.0 (read in its published bundle, buildPromptResponse): the `session/prompt` answer carries
 *   `usage {inputTokens, outputTokens, cachedReadTokens, thoughtTokens, totalTokens}` summed over the turn's model calls
 *   and `_meta.quota.model_usage` per model; Outlaw prices it with [CostTable] (a model it has no price for: tokens only).
 *
 * A cost is shown only where the person pays per token: a Claude subscription sign-in shows tokens, never dollars.
 */
object EngineUsage {
    /** One turn's reported counts; [costMicros] null = no known price (the gauge then shows tokens only). */
    data class TurnCost(
        val model: String,
        val inputTokens: Long,
        val outputTokens: Long,
        val cachedInputTokens: Long,
        val cacheWriteTokens: Long,
        val costMicros: Long?,
    )

    /**
     * Code review MUST 3: Claude Code's `total_cost_usd` is the running total of its process, and a warm process answers
     * several turns, so each turn costs the difference with the last total. A total lower than the last one is a new
     * process (its first turn). Null in, null out (a subscription shows no dollars).
     */
    class ClaudeCostTotals {
        private var last = 0L
        fun turn(totalMicros: Long?): Long? {
            totalMicros ?: return null
            val turn = if (totalMicros >= last) totalMicros - last else totalMicros
            last = totalMicros
            return turn
        }
    }

    /** Claude Code's per-step usage, as it streams: one (prompt, answer) pair per finished model step. */
    class ClaudeSteps {
        private var input = -1L

        /** The step's (prompt tokens, output tokens) when [event] closes a step, else null. Never throws. */
        fun consume(event: JSONObject): Pair<Long, Long>? = runCatching {
            when (event.optString("type")) {
                "message_start" -> {
                    val u = event.optJSONObject("message")?.optJSONObject("usage") ?: return null
                    input = prompt(u)
                    null
                }
                "message_delta" -> {
                    val u = event.optJSONObject("usage") ?: return null
                    val out = u.optLong("output_tokens", -1L)
                    val inp = if (u.has("input_tokens")) prompt(u).takeIf { it > 0 } ?: input else input
                    if (out < 0 || inp < 0) null else (inp to out).also { input = -1L }
                }
                else -> null
            }
        }.getOrNull()
    }

    private fun prompt(u: JSONObject): Long =
        u.optLong("input_tokens").coerceAtLeast(0) + u.optLong("cache_read_input_tokens").coerceAtLeast(0) + u.optLong("cache_creation_input_tokens").coerceAtLeast(0)

    /** Claude Code's `result` line, or null when it carries no usage. [billed] false (subscription): no dollars. */
    fun claudeResult(result: JSONObject, model: String, billed: Boolean): TurnCost? = runCatching {
        val u = result.optJSONObject("usage") ?: return null
        val out = u.optLong("output_tokens", -1L).takeIf { it >= 0 } ?: return null
        val cost = if (billed && result.has("total_cost_usd") && !result.isNull("total_cost_usd")) {
            result.optDouble("total_cost_usd", Double.NaN).takeIf { it.isFinite() && it >= 0 }?.let { Math.round(it * 1e6) }
        } else null
        TurnCost(
            model = model,
            inputTokens = prompt(u),
            outputTokens = out,
            cachedInputTokens = u.optLong("cache_read_input_tokens").coerceAtLeast(0),
            cacheWriteTokens = u.optLong("cache_creation_input_tokens").coerceAtLeast(0),
            costMicros = cost,
        )
    }.getOrNull()

    /**
     * An ACP `session/prompt` answer's usage (Gemini CLI), or null when it has none. The cost is the sum over the
     * models the turn used ([CostTable] per model, no cache split per model, so cached input bills at the input rate:
     * never under the real price); null as soon as one model has no price.
     */
    fun acpPrompt(answer: JSONObject, model: String, table: CostTable): TurnCost? = runCatching {
        val u = answer.optJSONObject("usage") ?: return null
        if (!u.has("inputTokens") || !u.has("outputTokens")) return null
        val input = u.optLong("inputTokens").coerceAtLeast(0)
        val output = u.optLong("outputTokens").coerceAtLeast(0)
        val cached = u.optLong("cachedReadTokens").coerceAtLeast(0)
        val written = u.optLong("cachedWriteTokens").coerceAtLeast(0)
        val perModel = answer.optJSONObject("_meta")?.optJSONObject("quota")?.optJSONArray("model_usage")
        val cost: Long? = if (perModel != null && perModel.length() > 0) {
            var sum = 0L
            var known = true
            for (i in 0 until perModel.length()) {
                val m = perModel.optJSONObject(i) ?: continue
                val c = m.optJSONObject("token_count") ?: continue
                val micros = table.costMicros(m.optString("model"), c.optLong("input_tokens").coerceAtLeast(0), c.optLong("output_tokens").coerceAtLeast(0), 0)
                if (micros == null) { known = false; break }
                sum += micros
            }
            if (known) sum else null
        } else {
            table.costMicros(model, input, output, cached, written)
        }
        TurnCost(model, input, output, cached, written, cost)
    }.getOrNull()
}
