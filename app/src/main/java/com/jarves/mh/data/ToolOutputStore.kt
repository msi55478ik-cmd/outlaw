package com.jarves.mh.data

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ChatMessage
import java.io.File
import org.json.JSONObject

/**
 * 1.0 memory (0.4 L8): a finished tool card keeps only the tail of its command/output in memory
 * ([MEMORY_CHARS] each); the whole text it had goes once to a small file next to the chat, and the card's
 * "Voir tout" reads it back from there. Files live in `chats/<project>/<chat>.older/tool/`, so deleting the
 * chat deletes them.
 */
object ToolOutputStore {
    const val MEMORY_CHARS = 1_500

    fun dir(filesDir: File, projectId: String, chatId: String): File =
        File(File(File(File(filesDir, "chats"), projectId), "$chatId.older"), "tool")

    fun needsCap(item: ActivityItem): Boolean =
        item.detail.length > MEMORY_CHARS || (item.output?.length ?: 0) > MEMORY_CHARS

    /** [m] with every long finished tool item spilled to [dir] and cut to its tail (live items are left alone). */
    fun cap(dir: File, m: ChatMessage): ChatMessage {
        if (m.workItems.none { it.isComplete && needsCap(it) }) return m
        return m.copy(workItems = m.workItems.map { item -> if (item.isComplete && needsCap(item)) spill(dir, "${safe(m.id)}-${safe(item.id)}", item) else item })
    }

    fun spill(dir: File, key: String, item: ActivityItem): ActivityItem {
        val ref = item.fullRef ?: key
        val file = File(dir, "$ref.json")
        if (!file.exists()) {
            var tmp: File? = null
            var copying = false
            try {
                dir.mkdirs()
                // Code critic r7 N1: a temporary file of its own, so two spills of one card never share (or delete) one.
                val own = File.createTempFile(".$ref.", ".tmp", dir).also { tmp = it }
                own.writeText(JSONObject().put("detail", item.detail).put("output", item.output ?: JSONObject.NULL).toString())
                if (!own.renameTo(file)) { copying = true; own.copyTo(file, overwrite = true) }
            } catch (e: java.io.IOException) {
                // Code critic r6 M2: a full disk. The card keeps its whole text in memory (capped once space returns);
                // opening a chat or starting a turn no longer crashes. No half-written file is left to « Voir tout »
                // (only this call's own copy is removed, never a file another spill finished).
                runCatching { android.util.Log.w("Outlaw", "tool output kept in memory: ${e.javaClass.simpleName}") } // r7 N2
                if (copying) file.delete()
                return item
            } finally {
                // Code critic r8 N2: this call's own temporary file never outlives it (renamed: already gone).
                tmp?.delete()
            }
        }
        return item.copy(detail = tail(item.detail), output = item.output?.let(::tail), fullRef = ref)
    }

    /** The whole (detail, output) a card had, or null when the file is gone. */
    fun read(dir: File, ref: String): Pair<String, String?>? = runCatching {
        val o = JSONObject(File(dir, "$ref.json").readText())
        o.getString("detail") to o.optString("output").takeIf { !o.isNull("output") }
    }.getOrNull()

    private fun tail(s: String): String =
        if (s.length <= MEMORY_CHARS) s else "\u2026\n" + s.takeLast(MEMORY_CHARS).substringAfter('\n', s.takeLast(MEMORY_CHARS))

    private fun safe(id: String): String = id.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
}
