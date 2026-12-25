package com.jarves.mh.harness

import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ReplyUsage

/**
 * 0.2.5 item 6 (Hermes chat: « usage, cost and model per reply »): the native engine's token counts for one run, summed
 * while it works and stamped on the answer it ended with. Engines that report no usage leave the answer without a line.
 */
object ReplyStats {
    private val live = HashMap<String, ReplyUsage>()

    @Synchronized fun start(runId: String, model: String) { live[runId] = ReplyUsage(model.trim(), 0, 0) }

    @Synchronized fun add(runId: String, inputTokens: Long, outputTokens: Long) {
        val u = live[runId] ?: return
        live[runId] = u.copy(inputTokens = u.inputTokens + inputTokens.coerceAtLeast(0), outputTokens = u.outputTokens + outputTokens.coerceAtLeast(0))
    }

    /** The run's totals, once (null when it reported nothing). */
    @Synchronized fun take(runId: String): ReplyUsage? = live.remove(runId)?.takeIf { it.inputTokens + it.outputTokens > 0 }

    /** The answer of the turn that just ended — the last agent message after the person's last one — carries [u]. */
    fun stamp(messages: List<ChatMessage>, u: ReplyUsage): List<ChatMessage> {
        val lastUser = messages.indexOfLast { it.fromUser }
        val i = messages.indexOfLast { !it.fromUser && !it.auto && it.text.isNotBlank() }
        if (i < 0 || i < lastUser) return messages
        return messages.toMutableList().also { it[i] = it[i].copy(usage = u) }
    }

    /** « 12,3 k » · « 840 » · « 1,2 M » (decimal comma in French, point in English). */
    fun compact(n: Long, decimalComma: Boolean = true): String {
        fun one(x: Double): String {
            val s = if (x >= 100) x.toLong().toString() else String.format(java.util.Locale.ROOT, "%.1f", x).removeSuffix(".0")
            return if (decimalComma) s.replace('.', ',') else s
        }
        return when {
            n >= 1_000_000 -> one(n / 1_000_000.0) + "\u202fM"
            n >= 1_000 -> one(n / 1_000.0) + "\u202fk"
            else -> n.toString()
        }
    }

    /** The model's short name: « claude-sonnet-4-6 » stays, « openrouter/meta/llama-3 » → « llama-3 ». */
    fun shortModel(model: String): String = model.substringAfterLast('/').ifBlank { model }
}
