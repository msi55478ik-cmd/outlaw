package com.jarves.mh.outlaw.context

import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ToolDialect

/**
 * Fast token estimate (H5, NATIVE_HARNESS §10): no tokenizer on the phone, only character classes —
 * about 3.6 characters per token for Latin text and code, 1.5 for CJK — plus a fixed per-message and per-image cost.
 *
 * The estimate is calibrated by the provider's own Usage reports: [calibrate] learns, per key (a dialect or a
 * provider/model), the ratio reported / estimated as a moving average, so the budget math converges on each vendor's
 * real tokenizer after a few steps. [snapshot] / the constructor let the run store (H6) persist the learned ratios.
 * Thread-safe; pure Kotlin.
 */
class TokenEstimate(initialFactors: Map<String, Double> = emptyMap()) {
    private val factors = HashMap<String, Double>(initialFactors.filterValues { it in MIN_FACTOR..MAX_FACTOR })

    /** The learned multiplier for [key] (1.0 until a Usage report was seen). */
    @Synchronized
    fun factor(key: String?): Double = key?.let { factors[it] } ?: 1.0

    /** The learned ratios, for persistence. */
    @Synchronized
    fun snapshot(): Map<String, Double> = HashMap(factors)

    /** Raw characters → tokens, before calibration. */
    fun rawTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var cjk = 0
        var other = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (isCjk(cp)) cjk++ else other++
            i += Character.charCount(cp)
        }
        return ceil(other / LATIN_CHARS_PER_TOKEN + cjk / CJK_CHARS_PER_TOKEN)
    }

    /** Tokens of plain [text] for [key]'s tokenizer. */
    fun estimate(text: String, key: String? = null): Int = scale(rawTokens(text), key)

    /** Tokens one message costs on the wire: its text, tool calls, opaque reasoning payloads and images. */
    fun rawTokens(message: ModelMessage): Int = MESSAGE_OVERHEAD + when (message) {
        is ModelMessage.User -> rawTokens(message.text) + message.imagePaths.size * IMAGE_TOKENS
        is ModelMessage.Assistant -> rawTokens(message.text) +
            message.toolCalls.sumOf { CALL_OVERHEAD + rawTokens(it.name) + rawTokens(it.argumentsJson) + (it.signature?.length ?: 0) / OPAQUE_CHARS_PER_TOKEN } +
            message.opaque.sumOf { it.payload.length / OPAQUE_CHARS_PER_TOKEN }
        is ModelMessage.ToolReply -> CALL_OVERHEAD + rawTokens(message.content) + message.imagePaths.size * IMAGE_TOKENS
    }

    fun estimate(message: ModelMessage, key: String? = null): Int = scale(rawTokens(message), key)

    /** A whole request: system text, the tools' schemas and the messages. */
    fun estimate(system: String, messages: List<ModelMessage>, tools: List<ToolSpec> = emptyList(), key: String? = null): Int =
        scale(rawTokens(system) + messages.sumOf { rawTokens(it) } + tools.sumOf { toolTokens(it) }, key)

    fun toolTokens(spec: ToolSpec): Int = CALL_OVERHEAD + rawTokens(spec.name) + rawTokens(spec.description) + rawTokens(spec.parametersSchema)

    /**
     * Learns from one step: we estimated [rawEstimate] raw tokens for the prompt and the provider reported
     * [reportedInputTokens] (cached ones included). Exponential moving average, clamped to [MIN_FACTOR]..[MAX_FACTOR].
     */
    @Synchronized
    fun calibrate(key: String, rawEstimate: Int, reportedInputTokens: Long) {
        if (rawEstimate < MIN_SAMPLE_TOKENS || reportedInputTokens <= 0) return
        val observed = (reportedInputTokens.toDouble() / rawEstimate).coerceIn(MIN_FACTOR, MAX_FACTOR)
        val previous = factors[key]
        factors[key] = if (previous == null) observed else previous + ALPHA * (observed - previous)
    }

    /**
     * The provider said the prompt was too long although we estimated it fit: raise [key]'s factor so the same
     * prompt now estimates at least [atLeastTokens] (never lowers it).
     */
    @Synchronized
    fun raiseAfterOverflow(key: String, rawEstimate: Int, atLeastTokens: Int) {
        if (rawEstimate <= 0) return
        val needed = (atLeastTokens.toDouble() / rawEstimate).coerceIn(MIN_FACTOR, MAX_FACTOR)
        val previous = factors[key] ?: 1.0
        if (needed > previous) factors[key] = needed
    }

    private fun scale(raw: Int, key: String?): Int = ceil(raw * factor(key))

    /** Ceiling that ignores floating-point dust (36 / 3.6 is 10, not 11). */
    private fun ceil(x: Double): Int = Math.ceil(x - 1e-9).toInt()

    companion object {
        const val LATIN_CHARS_PER_TOKEN = 3.6
        const val CJK_CHARS_PER_TOKEN = 1.5
        const val MESSAGE_OVERHEAD = 4
        const val CALL_OVERHEAD = 8
        /** A phone screenshot after the provider's resize (Gemini ~258–1,290; Anthropic ~1,600): a middle value. */
        const val IMAGE_TOKENS = 1_100
        /** Signed thinking / encrypted reasoning is base64-like: about 4 characters per token. */
        const val OPAQUE_CHARS_PER_TOKEN = 4
        const val MIN_FACTOR = 0.5
        const val MAX_FACTOR = 2.5
        private const val ALPHA = 0.3
        private const val MIN_SAMPLE_TOKENS = 64

        /** Calibration key: one per wire dialect (each vendor family has its own tokenizer), else per provider/model. */
        fun keyFor(dialect: ToolDialect?): String? = dialect?.name

        fun keyFor(config: ProviderConfig): String = "${config.id.stableId}/${config.model}"

        fun isCjk(cp: Int): Boolean = when (Character.UnicodeScript.of(cp)) {
            Character.UnicodeScript.HAN,
            Character.UnicodeScript.HIRAGANA,
            Character.UnicodeScript.KATAKANA,
            Character.UnicodeScript.HANGUL,
            Character.UnicodeScript.THAI,
            -> true
            else -> false
        }
    }
}
