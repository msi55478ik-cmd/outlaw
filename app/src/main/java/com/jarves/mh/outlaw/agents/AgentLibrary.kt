package com.jarves.mh.outlaw.agents

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 0.2.0 AD4: an agent's Bibliothèque — the files, pages and links it kept for the person (block outlaw-keep
 * {"title":"…","url":"https://…"} or {"title":"…","path":"rapport.pdf"}), with « Épinglés » on top.
 */
data class LibraryItem(val title: String, val target: String, val kind: Kind, val pinned: Boolean, val at: Long) : AgentCard {
    enum class Kind { FILE, PAGE, LINK }
    val key: String get() = "k" + Integer.toHexString(target.trim().hashCode())
}

class AgentLibrary(private val dir: File) {
    private fun file(agentId: String) = File(dir, "library-" + agentId.filter { it.isLetterOrDigit() || it == '-' }.take(40) + ".json")

    /** Pinned first, then newest first. */
    fun all(agentId: String): List<LibraryItem> = runCatching {
        val f = file(agentId)
        if (!f.isFile) return emptyList()
        val a = JSONArray(f.readText())
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(::read) }
    }.getOrDefault(emptyList()).sortedWith(compareByDescending<LibraryItem> { it.pinned }.thenByDescending { it.at })

    fun keep(agentId: String, item: LibraryItem) = synchronized(this) {
        val old = all(agentId).firstOrNull { it.key == item.key }
        save(agentId, (all(agentId).filterNot { it.key == item.key } + item.copy(pinned = old?.pinned ?: item.pinned)).sortedByDescending { it.at }.take(MAX))
    }

    fun setPinned(agentId: String, key: String, pinned: Boolean) = synchronized(this) {
        save(agentId, all(agentId).map { if (it.key == key) it.copy(pinned = pinned) else it })
    }

    fun remove(agentId: String, key: String) = synchronized(this) { save(agentId, all(agentId).filterNot { it.key == key }) }

    private fun save(agentId: String, list: List<LibraryItem>) {
        dir.mkdirs()
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("title", it.title).put("target", it.target).put("kind", it.kind.name).put("pinned", it.pinned).put("at", it.at)) }
        file(agentId).writeText(a.toString())
    }

    companion object {
        const val MAX = 200
        private fun read(o: JSONObject): LibraryItem? {
            val t = o.optString("target").takeIf { it.isNotBlank() } ?: return null
            val kind = runCatching { LibraryItem.Kind.valueOf(o.optString("kind")) }.getOrDefault(LibraryItem.Kind.LINK)
            return LibraryItem(o.optString("title").ifBlank { t }, t, kind, o.optBoolean("pinned"), o.optLong("at"))
        }

        /** An outlaw-keep block: an https link (a page), or a file path inside the project (never outside, never a URI scheme). */
        fun parse(o: JSONObject, now: Long = System.currentTimeMillis()): LibraryItem? {
            val title = o.optString("title").trim().take(120)
            val url = o.optString("url").trim()
            val path = o.optString("path").trim()
            return when {
                url.startsWith("https://") && url.length <= 2_000 -> LibraryItem(title.ifBlank { url }, url, if (o.optString("kind") == "page") LibraryItem.Kind.PAGE else LibraryItem.Kind.LINK, false, now)
                path.isNotEmpty() && !path.contains("..") && !path.contains(":") && !path.startsWith("/") && path.length <= 300 ->
                    LibraryItem(title.ifBlank { path.substringAfterLast('/') }, path, LibraryItem.Kind.FILE, false, now)
                else -> null
            }
        }

        const val BRIEF = "Pour garder un fichier, une page ou un lien dans ta bibliothèque : bloc outlaw-keep {\"title\":\"…\",\"url\":\"https://…\"} ou {\"title\":\"…\",\"path\":\"rapport.pdf\"}.\n"
    }
}
