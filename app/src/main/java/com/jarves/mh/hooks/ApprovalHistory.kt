package com.jarves.mh.hooks

import java.io.File
import org.json.JSONObject

/**
 * OUTLAW 0.2.2 B2 item 2 (Top 20 n°4; Hark's approvals history, ChatGPT's « Recently blocked »): what the person
 * answered on each card, per agent (an agent's space is its project slug), kept app-private for the « Autorisations »
 * page. A record only — nothing here allows anything; a « Toujours » grant still lives in the broker's own list.
 */
object ApprovalHistory {
    enum class Outcome { ALLOWED, ALWAYS, REFUSED, EXPIRED }

    /** [what] is the card's own plain question (« Installer lodash ? »), never a raw command or a tool id. */
    data class Entry(val at: Long, val slug: String, val what: String, val outcome: Outcome, val category: String = "")

    const val FILE = "approval-history.jsonl"
    const val KEEP = 300
    /** « Récemment bloqué »: refusals and expiries of the last seven days that were not allowed since. */
    const val BLOCKED_WINDOW_MS = 7L * 24 * 3600 * 1000

    @Synchronized
    fun record(dir: File, e: Entry) {
        if (e.what.isBlank() || e.slug.isBlank()) return
        runCatching {
            dir.mkdirs()
            val f = File(dir, FILE)
            val line = JSONObject().put("at", e.at).put("slug", e.slug).put("what", e.what.take(160)).put("outcome", e.outcome.name).put("category", e.category).toString()
            val kept = (if (f.isFile) f.readLines() else emptyList()).takeLast(KEEP - 1) + line
            f.writeText(kept.joinToString("\n", postfix = "\n"))
        }
    }

    /** Newest first; only [slug]'s when given. Unreadable lines are skipped. */
    fun recent(dir: File, slug: String? = null): List<Entry> {
        val f = File(dir, FILE)
        if (!f.isFile) return emptyList()
        return f.readLines().mapNotNull { l ->
            runCatching {
                val o = JSONObject(l)
                Entry(o.getLong("at"), o.getString("slug"), o.getString("what"), Outcome.valueOf(o.getString("outcome")), o.optString("category"))
            }.getOrNull()
        }.filter { slug == null || it.slug == slug }.sortedByDescending { it.at }
    }

    /** The refused or expired asks of the last week whose same question was not allowed afterwards, newest first, once each. */
    fun blocked(entries: List<Entry>, now: Long): List<Entry> {
        val newestFirst = entries.sortedByDescending { it.at }
        val seen = HashSet<String>()
        return newestFirst.filter { e ->
            val first = seen.add(e.slug + "\u0000" + e.what)
            first && (e.outcome == Outcome.REFUSED || e.outcome == Outcome.EXPIRED) && now - e.at <= BLOCKED_WINDOW_MS
        }
    }
}
