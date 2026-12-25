package com.jarves.mh.outlaw.context

import com.jarves.mh.outlaw.provider.ModelProfile
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.codec.AnthropicCodec

/**
 * PERF127 G6: the context budget keeps room for the largest answer the request may actually ask for, instead of a
 * fixed 8 192 tokens. An Anthropic model with thinking asks for max_tokens = answer + thinking budget, up to
 * [AnthropicCodec.MAX_TOKENS_CAP] (AnthropicCodec.body); a prompt that leaves less room than that was refused and cost
 * one more round trip on 4G. Every other codec sends exactly the request's maxOutputTokens (8 192 by default), so
 * unknown and other models keep 8 192. The reserve never takes more than half the window.
 */
object OutputReserve {
    const val DEFAULT_TOKENS: Int = 8_192
    private const val MIN_THINKING_BUDGET: Int = 1_024

    /**
     * RV-127 S3: the reserve is the max_tokens AnthropicCodec.body really sends. Answer + thinking budget (capped at
     * [AnthropicCodec.MAX_TOKENS_CAP]) only when thinking is actually on (a Claude model that has it and a budget of at
     * least 1 024); otherwise the request's own maxOutputTokens (8 192). Never more than half the window.
     */
    fun tokensFor(config: ProviderConfig, windowTokens: Int, requestedOutputTokens: Int = DEFAULT_TOKENS, thinkingBudgetTokens: Int? = null): Int {
        val budget = thinkingBudgetTokens?.takeIf {
            it >= MIN_THINKING_BUDGET && config.id == ProviderId.ANTHROPIC && AnthropicCodec.supportsThinking(config.model)
        }
        val wanted = if (budget != null) (requestedOutputTokens + budget).coerceAtMost(AnthropicCodec.MAX_TOKENS_CAP) else requestedOutputTokens
        return wanted.coerceAtMost(windowTokens / 2).coerceAtLeast(0)
    }

    /** The largest thinking budget [profile] gives any step kind, or null when thinking is off for every kind. */
    fun thinkingBudgetOf(profile: ModelProfile): Int? =
        profile.thinkingByTask.values.mapNotNull { it.budgetTokens ?: AnthropicCodec.effortBudget(it.effort) }.maxOrNull()
}
