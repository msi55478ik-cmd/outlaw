package com.jarves.mh.outlaw.agents

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * OUTLAW 0.2.5 item 5 C (Guest 10:59 Nov 6, Buzz « shared canvas », block/buzz Apache-2.0): one shared page pinned to a
 * room — a plan, a list, decisions — that the person and every member read and rewrite. A member rewrites it with a
 * ```outlaw-canvas``` block (the whole new page; never shown as text: the bubble says « a mis à jour le canevas »). Each
 * change is a version (who, when) that can be put back. Saved per room under outlaw-agents/buzz-canvas/<room>.json.
 */
object BuzzCanvas {
    const val LANG = "outlaw-canvas"
    const val MAX = 8_000
    const val VERSIONS = 20
    /** How much of the page each member's turn carries. */
    const val BRIEF_MAX = 4_000

    data class Version(val text: String, /** member id; null = the person */ val by: String?, val at: Long)

    private val fence = Regex("```" + LANG + "[ \\t]*\\n(.*?)\\n?```", RegexOption.DOT_MATCHES_ALL)

    /** The new page in [text] (its last block), or null: none, or empty. */
    fun of(text: String): String? = fence.findAll(text).lastOrNull()?.groupValues?.get(1)?.trim()?.take(MAX)?.takeIf { it.isNotEmpty() }

    fun strip(text: String): String = fence.replace(text, "").trim()

    /** The room rule (engine words). */
    fun rule(): String =
        "- Le salon a un canevas partagé (une page commune : plan, liste, décisions). Pour le modifier, réécris la page ENTIÈRE dans un bloc ```$LANG``` " +
            "(markdown) ; ne le fais que si c’est utile, et dis en une phrase ce que tu as changé."

    /** The page as each member's turn reads it, or a line saying it is empty. */
    fun brief(current: Version?, nameOf: (String?) -> String): String {
        if (current == null || current.text.isBlank()) return "<canevas>\n(vide)\n</canevas>"
        val body = current.text.take(BRIEF_MAX) + if (current.text.length > BRIEF_MAX) "\n…" else ""
        return "<canevas modifie-par=\"${nameOf(current.by)}\">\n" + body.replace("</canevas>", "") + "\n</canevas>"
    }

    class Store(private val root: File, private val clock: () -> Long = System::currentTimeMillis) {
        private val dir get() = File(root, "buzz-canvas")
        private fun file(groupId: String) = File(dir, groupId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json")

        @Synchronized fun history(groupId: String): List<Version> {
            val a = runCatching { JSONObject(file(groupId).readText()).optJSONArray("versions") }.getOrNull() ?: return emptyList()
            return (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                Version(o.optString("text"), o.optString("by").takeIf { it.isNotBlank() }, o.optLong("at"))
            }
        }

        fun current(groupId: String): Version? = history(groupId).lastOrNull()

        /** Writes a new version (nothing when the page did not change). True when it changed. */
        @Synchronized fun update(groupId: String, text: String, by: String?): Boolean {
            val t = text.trim().take(MAX)
            val old = history(groupId)
            if (old.lastOrNull()?.text == t) return false
            val list = (old + Version(t, by, clock())).takeLast(VERSIONS)
            val a = JSONArray()
            list.forEach { v -> a.put(JSONObject().put("text", v.text).put("at", v.at).also { if (v.by != null) it.put("by", v.by) }) }
            dir.mkdirs()
            val f = file(groupId)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(JSONObject().put("versions", a).toString())
            if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
            return true
        }
    }
}
