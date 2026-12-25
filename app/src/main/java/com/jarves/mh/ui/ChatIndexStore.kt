package com.jarves.mh.ui

import org.json.JSONObject
import java.io.File

/**
 * Drawer metadata of one conversation, layered over the VM's [com.jarves.mh.model.ProjectChat] list:
 * a user-chosen title, pin time, archived flag and a delete tombstone (hidden at once, purged later so the
 * Undo snackbar can bring it back). Absent fields mean "as the chat list says".
 */
internal data class ChatMeta(
    val title: String? = null,
    val pinnedAtMillis: Long? = null,
    val archived: Boolean = false,
    val deletedAtMillis: Long? = null,
) {
    val pinned: Boolean get() = pinnedAtMillis != null
    val deleted: Boolean get() = deletedAtMillis != null
    val isDefault: Boolean get() = title == null && pinnedAtMillis == null && !archived && deletedAtMillis == null
}

/**
 * Small per-project store for rename / pin / archive / delete, keyed by chat id. One JSON object per file,
 * written atomically (temp file + rename) on every change, so it survives process death between two taps.
 * Lives next to the project's chats (chats/<projectId>/drawer-index.json), so deleting the project removes it.
 * Thread-safe; every method is cheap (a handful of entries) and may run on the main thread.
 */
internal class ChatIndexStore(private val file: File) {
    private val lock = Any()
    private var cache: Map<String, ChatMeta>? = null

    fun all(): Map<String, ChatMeta> = synchronized(lock) { cache ?: read().also { cache = it } }

    operator fun get(chatId: String): ChatMeta = all()[chatId] ?: ChatMeta()

    /** Blank or null restores the automatic title. Titles are trimmed, single-line and capped at [MAX_TITLE]. */
    fun rename(chatId: String, title: String?): Map<String, ChatMeta> =
        edit(chatId) { it.copy(title = cleanTitle(title)) }

    fun setPinned(chatId: String, pinned: Boolean, now: Long = System.currentTimeMillis()): Map<String, ChatMeta> =
        edit(chatId) { it.copy(pinnedAtMillis = if (pinned) (it.pinnedAtMillis ?: now) else null) }

    /** Archiving unpins (ChatGPT does the same): an archived chat never sits in the pinned section. */
    fun setArchived(chatId: String, archived: Boolean): Map<String, ChatMeta> =
        edit(chatId) { it.copy(archived = archived, pinnedAtMillis = if (archived) null else it.pinnedAtMillis) }

    /** Hides the chat now; [restore] undoes it, [forget] drops the entry once the chat itself is purged. */
    fun markDeleted(chatId: String, now: Long = System.currentTimeMillis()): Map<String, ChatMeta> =
        edit(chatId) { it.copy(deletedAtMillis = now) }

    fun restore(chatId: String): Map<String, ChatMeta> = edit(chatId) { it.copy(deletedAtMillis = null) }

    /** Puts back an exact earlier state (Undo of an archive restores the pin too). */
    fun put(chatId: String, meta: ChatMeta): Map<String, ChatMeta> = edit(chatId) { meta }

    fun forget(chatIds: Collection<String>): Map<String, ChatMeta> = synchronized(lock) {
        val next = all() - chatIds.toSet()
        write(next)
        next
    }

    /** Tombstones older than [olderThanMillis]: deletes whose Undo window ended (also after process death). */
    fun expiredTombstones(now: Long = System.currentTimeMillis(), olderThanMillis: Long = UNDO_WINDOW_MILLIS): List<String> =
        all().filter { (_, m) -> m.deletedAtMillis != null && now - m.deletedAtMillis >= olderThanMillis }.keys.toList()

    /** Drops entries for chats that no longer exist (the VM purged them). No-op for an empty list. */
    fun prune(existingChatIds: Collection<String>): Map<String, ChatMeta> = synchronized(lock) {
        val current = all()
        if (existingChatIds.isEmpty()) return current
        val keep = existingChatIds.toSet()
        val next = current.filterKeys { it in keep }
        if (next.size != current.size) write(next)
        next
    }

    private fun edit(chatId: String, change: (ChatMeta) -> ChatMeta): Map<String, ChatMeta> = synchronized(lock) {
        val current = all()
        val updated = change(current[chatId] ?: ChatMeta())
        val next = if (updated.isDefault) current - chatId else current + (chatId to updated)
        if (next != current) write(next)
        next
    }

    private fun read(): Map<String, ChatMeta> {
        if (!file.exists()) return emptyMap()
        return runCatching {
            val root = JSONObject(file.readText())
            if (root.optInt("v", 1) != VERSION) return@runCatching emptyMap()
            val chats = root.optJSONObject("chats") ?: return@runCatching emptyMap()
            chats.keys().asSequence().associateWith { id ->
                val o = chats.getJSONObject(id)
                ChatMeta(
                    title = o.optString("title").takeIf { o.has("title") && it.isNotBlank() },
                    pinnedAtMillis = if (o.has("pinnedAt")) o.getLong("pinnedAt") else null,
                    archived = o.optBoolean("archived", false),
                    deletedAtMillis = if (o.has("deletedAt")) o.getLong("deletedAt") else null,
                )
            }
        }.getOrDefault(emptyMap())
    }

    private fun write(entries: Map<String, ChatMeta>) {
        cache = entries
        val chats = JSONObject()
        entries.forEach { (id, m) ->
            chats.put(id, JSONObject().apply {
                m.title?.let { put("title", it) }
                m.pinnedAtMillis?.let { put("pinnedAt", it) }
                if (m.archived) put("archived", true)
                m.deletedAtMillis?.let { put("deletedAt", it) }
            })
        }
        val text = JSONObject().put("v", VERSION).put("chats", chats).toString()
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.writeText(text)
                tmp.delete()
            }
        }
    }

    companion object {
        const val VERSION = 1
        const val MAX_TITLE = 80
        /** Matches SnackbarDuration.Short (4 s, PRD 8.5 "Annuler 4 s") plus a margin for the tap. */
        const val UNDO_WINDOW_MILLIS = 10_000L

        fun forProject(filesDir: File, projectId: String) =
            ChatIndexStore(File(File(File(filesDir, "chats"), projectId), "drawer-index.json"))

        fun cleanTitle(title: String?): String? =
            title?.replace(Regex("\\s+"), " ")?.trim()?.take(MAX_TITLE)?.trimEnd()?.takeIf { it.isNotEmpty() }
    }
}

/**
 * Message texts of one saved chat, for drawer full-text search (same file AppPreferences.saveMessages writes:
 * chats/<projectId>/<chatId>.json, an array of objects with "text"). Welcome messages are skipped.
 * Any read or parse problem yields an empty list: search must never break the drawer.
 */
internal fun readChatTexts(filesDir: File, projectId: String, chatId: String): List<String> = runCatching {
    val dir = File(File(filesDir, "chats"), projectId)
    // 0.4 L8: a long chat's older messages live in `<chat>.older/` chunks; search covers them too.
    val chunks = File(dir, "$chatId.older").listFiles { f -> f.name.endsWith(".json") && !f.name.startsWith(".") }.orEmpty().sortedBy { it.name }
    (chunks + File(dir, "$chatId.json")).filter { it.exists() }.flatMap { file ->
        val arr = org.json.JSONArray(file.readText())
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            if (o.optBoolean("welcome", false)) null else o.optString("text").takeIf { it.isNotBlank() }
        }
    }
}.getOrDefault(emptyList())
