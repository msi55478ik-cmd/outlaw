package com.jarves.mh.harness

import org.json.JSONObject

/**
 * "Résumer et continuer" (0.3, context compaction). agy 1.3.4 has no CLI compaction (only its TUI
 * does), so Outlaw does it itself: one read-only plan-mode call in the current conversation asks
 * for a structured summary, the summary becomes a divider card in the chat, and the next turn starts
 * a NEW agy conversation with the summary as its preamble (same path as Edit/Retry's preamble).
 * Undo restores the previous conversation while no new turn has been sent. Pure logic, no Android.
 */
data class ContextSummary(
    /** The agy conversation the summary replaced; Undo puts it back. Null when there was none. */
    val previousConversationId: String?,
    /** Person turns the summary covers (shown on the card, and the advisor's baseline). */
    val turnsCovered: Int,
    val createdAtMillis: Long,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("prev", previousConversationId ?: JSONObject.NULL)
        .put("turns", turnsCovered)
        .put("at", createdAtMillis)

    companion object {
        fun fromJson(o: JSONObject): ContextSummary = ContextSummary(
            previousConversationId = o.optString("prev").takeIf { !o.isNull("prev") && it.isNotBlank() },
            turnsCovered = o.optInt("turns", 0),
            createdAtMillis = o.optLong("at", 0L),
        )
    }
}

/** One chat message as the compaction logic sees it (kept free of the Android model classes). */
data class CompactionTurn(
    val fromUser: Boolean,
    val text: String,
    /** Tool output and thinking the agent saw for this turn (counts toward the context size). */
    val extraChars: Int = 0,
    val summary: Boolean = false,
    /** Welcome line, auto-fix request, verify result or diff card: never history. */
    val system: Boolean = false,
)

/** When to suggest "Résumer et continuer": a small inline card under the last answer. */
object CompactionAdvisor {
    /** agy's own count when its result reports usage: input + cache-read tokens of the last turn. */
    const val TOKEN_THRESHOLD = 120_000L
    /** Without a token count: the visible transcript plus tool output since the last summary. */
    const val CHAR_THRESHOLD = 48_000
    const val TURN_THRESHOLD = 16
    /** Never suggest for a short chat, whatever its size (one huge paste is not a long conversation). */
    const val MIN_TURNS = 4
    /** After "Plus tard", stay quiet for this many more turns. */
    const val SNOOZE_TURNS = 8

    data class Measure(val turns: Int, val chars: Int)

    /** Person turns and transcript size since the last summary (or since the start). */
    fun measure(turns: List<CompactionTurn>): Measure {
        val start = turns.indexOfLast { it.summary } + 1
        var count = 0
        var chars = 0
        for (turn in turns.drop(start)) {
            if (turn.system) continue
            if (turn.fromUser) count++
            chars += turn.text.length + turn.extraChars
        }
        return Measure(count, chars)
    }

    /**
     * True when the chat is long enough that a summary pays off. [contextTokens] wins when agy
     * reported it for the current conversation; otherwise size or turn count decide.
     * [snoozedAtTurns] is the turn count when the person last said "Plus tard".
     */
    fun shouldSuggest(measure: Measure, contextTokens: Long?, snoozedAtTurns: Int?): Boolean {
        if (measure.turns < MIN_TURNS) return false
        if (snoozedAtTurns != null && measure.turns < snoozedAtTurns + SNOOZE_TURNS) return false
        if (contextTokens != null && contextTokens > 0) return contextTokens >= TOKEN_THRESHOLD
        return measure.chars >= CHAR_THRESHOLD || measure.turns >= TURN_THRESHOLD
    }
}

object ContextCompaction {
    /** The summary card text is capped so a runaway answer can't become a 50 k preamble. */
    const val MAX_SUMMARY_CHARS = 8_000

    /**
     * The request sent in the current conversation (plan mode). French for a French UI, English
     * otherwise; the section titles are fixed so the card and the preamble read the same each time.
     * [transcript] is only set when there is no agy conversation to summarise (e.g. after a retry):
     * then the kept turns travel inline.
     */
    fun prompt(french: Boolean, transcript: String? = null): String = buildString {
        if (transcript != null) {
            appendLine(transcript)
            appendLine()
        }
        if (french) {
            appendLine("Résume notre conversation pour qu'une nouvelle session puisse reprendre le travail sans rien perdre.")
            appendLine("Ne modifie aucun fichier et n'exécute aucune commande. Réponds uniquement avec ces sections Markdown, en français, en restant bref et factuel :")
            appendLine("## Objectif")
            appendLine("## Décisions")
            appendLine("## Fichiers touchés")
            appendLine("## État actuel")
            appendLine("## À faire")
            append("Sous « Fichiers touchés », une ligne par fichier : `chemin` — ce qui a changé. Garde les noms exacts (fichiers, fonctions, commandes).")
        } else {
            appendLine("Summarise our conversation so a fresh session can continue the work without losing anything.")
            appendLine("Do not modify any file or run any command. Reply only with these Markdown sections, in English, brief and factual:")
            appendLine("## Goal")
            appendLine("## Decisions")
            appendLine("## Files touched")
            appendLine("## Current state")
            appendLine("## Open TODOs")
            append("Under “Files touched”, one line per file: `path` — what changed. Keep exact names (files, functions, commands).")
        }
    }

    /** Cleans agy's answer for the card: trims, drops a leading preface before the first heading, caps. */
    fun cleanSummary(answer: String): String? {
        val text = answer.trim()
        if (text.isEmpty()) return null
        val firstHeading = Regex("(?m)^#{1,3} ").find(text)?.range?.first ?: 0
        val body = if (firstHeading in 1..400) text.substring(firstHeading) else text
        return if (body.length > MAX_SUMMARY_CHARS) body.take(MAX_SUMMARY_CHARS - 1).trimEnd() + "…" else body
    }

    /**
     * The preamble for a turn that starts a NEW agy conversation in a chat that has a summary: the
     * latest summary, then the turns after it (compact, like [HistoryPreamble]). Null when the chat
     * has no summary, so callers fall back to [HistoryPreamble].
     */
    fun preamble(turns: List<CompactionTurn>, maxTotal: Int = HistoryPreamble.MAX_TOTAL_CHARS): String? {
        val index = turns.indexOfLast { it.summary }
        if (index < 0) return null
        val summary = turns[index].text.trim()
        val after = turns.drop(index + 1).filter { !it.system && !it.summary }
        val recent = after.mapNotNull { turn ->
            val text = turn.text.trim().replace(Regex("\\s+"), " ")
            if (text.isEmpty()) null
            else (if (turn.fromUser) "User: " else "Assistant: ") +
                (if (text.length > HistoryPreamble.MAX_TURN_CHARS) text.take(HistoryPreamble.MAX_TURN_CHARS - 1).trimEnd() + "…" else text)
        }
        val kept = ArrayDeque<String>()
        var used = 0
        for (line in recent.asReversed()) {
            if (used + line.length + 1 > maxTotal && kept.isNotEmpty()) break
            kept.addFirst(line)
            used += line.length + 1
        }
        return buildString {
            appendLine("<conversation_summary>")
            appendLine("This is a fresh session. The earlier conversation was summarised to save context; treat this summary as what you already know. The project files are as the summary describes.")
            appendLine(summary)
            appendLine("</conversation_summary>")
            if (kept.isNotEmpty()) {
                appendLine("<since_summary>")
                if (kept.size < recent.size) appendLine("(${recent.size - kept.size} older turns omitted.)")
                kept.forEach { appendLine(it) }
                appendLine("</since_summary>")
            }
        }.trimEnd()
    }

    /** Undo is possible while no person turn followed the latest summary. */
    fun canUndo(turns: List<CompactionTurn>): Boolean {
        val index = turns.indexOfLast { it.summary }
        return index >= 0 && turns.drop(index + 1).none { it.fromUser && !it.system }
    }
}
