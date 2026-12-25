package com.jarves.mh.session

import android.content.Context
import android.content.SharedPreferences
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ChatMessage
import org.json.JSONObject

/**
 * 1.0 process death (0.4 L8). What Android may kill without onDestroy and Outlaw brings back:
 *
 * | state                         | where it lives                                        |
 * |-------------------------------|-------------------------------------------------------|
 * | projects, chats, transcripts  | AppPreferences (files) — already                      |
 * | diff cards, checkpoints/undo  | ChatMessage.changes / checkpointId in the transcript + CheckpointStore on disk — already |
 * | queued messages               | AppPreferences.queuedSends (N-M2) — already           |
 * | open project + chat, screen   | [RestoreStore] (new)                                  |
 * | composer draft                | [RestoreStore] per chat (was rememberSaveable only: lost when the task was not restored) |
 * | scroll position (roughly)     | [RestoreStore] per chat, counted from the end (paging-proof) |
 * | running turn                  | interrupted marker in the transcript + [RestoreStore.runningChat] → resume offer |
 * | pending approvals             | request files under ~/.outlaw/approvals: their hook died with the process, so they are answered
 * |                               | "deny", removed, and listed in the chat's interrupted block; "Reprendre" asks again |
 */
class RestoreStore(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    /** The project on screen when the process went away, while its workspace was open; null on Home. */
    var lastProjectId: String?
        get() = prefs.getString(K_PROJECT, null)
        set(value) = prefs.edit().apply { if (value == null) remove(K_PROJECT) else putString(K_PROJECT, value) }.apply()

    fun lastChatId(projectId: String): String? = prefs.getString(K_CHAT + projectId, null)
    fun setLastChatId(projectId: String, chatId: String) {
        if (lastChatId(projectId) != chatId) prefs.edit().putString(K_CHAT + projectId, chatId).apply()
    }

    fun draft(chatId: String): String = prefs.getString(K_DRAFT + chatId, null).orEmpty()
    fun saveDraft(chatId: String, text: String) {
        val e = prefs.edit()
        if (text.isEmpty()) e.remove(K_DRAFT + chatId) else e.putString(K_DRAFT + chatId, text.take(MAX_DRAFT_CHARS))
        e.apply()
    }

    /** First visible item counted from the end of the list (stable when older messages are paged in), and its pixel offset. */
    data class ScrollAnchor(val fromEnd: Int, val offset: Int)

    fun scroll(chatId: String): ScrollAnchor? = prefs.getString(K_SCROLL + chatId, null)?.split(':')?.let { p ->
        val a = p.getOrNull(0)?.toIntOrNull() ?: return@let null
        ScrollAnchor(a, p.getOrNull(1)?.toIntOrNull() ?: 0)
    }

    /** null = the reader was at the bottom (the default when the chat opens). */
    fun saveScroll(chatId: String, anchor: ScrollAnchor?) {
        val e = prefs.edit()
        if (anchor == null) e.remove(K_SCROLL + chatId) else e.putString(K_SCROLL + chatId, "${anchor.fromEnd}:${anchor.offset}")
        e.apply()
    }

    /** The chat a turn runs in, written when it starts and cleared when it ends: still set after a kill. */
    var runningChat: Pair<String, String>?
        get() {
            val v = prefs.getString(K_RUNNING, null) ?: return null
            val i = v.indexOf('\n'); if (i <= 0) return null
            return v.substring(0, i) to v.substring(i + 1)
        }
        set(value) {
            // commit, not apply: this is exactly what must be on disk if the process dies next.
            prefs.edit().apply { if (value == null) remove(K_RUNNING) else putString(K_RUNNING, value.first + "\n" + value.second) }.commit()
        }

    fun forgetChat(chatId: String) {
        prefs.edit().remove(K_DRAFT + chatId).remove(K_SCROLL + chatId).apply()
    }

    companion object {
        const val FILE = "outlaw_restore"
        const val MAX_DRAFT_CHARS = 20_000
        private const val K_PROJECT = "project"
        private const val K_CHAT = "chat:"
        private const val K_DRAFT = "draft:"
        private const val K_SCROLL = "scroll:"
        private const val K_RUNNING = "running"
    }
}

/** Pure decisions of the restore (unit-tested without the view model). */
object AppRestore {
    /** Marker id prefix of the work block ChatSession.persistMessages saves for a turn in flight. */
    const val INTERRUPTED_PREFIX = "interrupted-"

    /**
     * Offer "Reprendre" when the saved transcript stops mid-turn: on the person's message (nothing came back),
     * or on the interrupted work block a running turn persists (agy had already streamed something).
     */
    fun canOfferResume(messages: List<ChatMessage>, isRunning: Boolean): Boolean {
        if (isRunning || messages.size < 2) return false
        val last = messages.last()
        return last.fromUser || last.id.startsWith(INTERRUPTED_PREFIX)
    }

    /** Which chat to reopen in a project: the remembered one when it still exists, else the first (most recent). */
    fun chatToOpen(chatIds: List<String>, remembered: String?): String? =
        remembered?.takeIf { it in chatIds } ?: chatIds.firstOrNull()

    /** Index to scroll to for [anchor] in a list of [count] items (null: stay at the bottom). */
    fun scrollIndex(anchor: RestoreStore.ScrollAnchor?, count: Int): Int? {
        if (anchor == null || count <= 0 || anchor.fromEnd <= 0) return null
        return (count - 1 - anchor.fromEnd).coerceAtLeast(0)
    }

    /** The anchor to save for the reader's position (null when at the bottom). */
    fun anchorFor(firstVisible: Int, offset: Int, count: Int, atBottom: Boolean): RestoreStore.ScrollAnchor? =
        if (atBottom || count <= 0) null else RestoreStore.ScrollAnchor((count - 1 - firstVisible).coerceAtLeast(0), offset)

    /**
     * Adds [waiting] (what needed the person's OK) to the transcript's interrupted block, before its final
     * "interrupted" item; a transcript that stopped on the person's message gets a new interrupted block.
     */
    fun withWaitingApprovals(messages: List<ChatMessage>, waiting: List<ActivityItem>, interrupted: ActivityItem): List<ChatMessage> {
        if (waiting.isEmpty() || messages.isEmpty()) return messages
        val last = messages.last()
        return if (last.id.startsWith(INTERRUPTED_PREFIX)) {
            val items = last.workItems
            val cut = items.indexOfLast { it.kind == interrupted.kind && it.title == interrupted.title }.takeIf { it >= 0 } ?: items.size
            messages.dropLast(1) + last.copy(workItems = items.take(cut) + waiting + items.drop(cut))
        } else {
            messages + ChatMessage(id = INTERRUPTED_PREFIX + "restored-" + last.id, fromUser = false, text = "", workItems = waiting + interrupted)
        }
    }

    /** JSON helper for tests and the copy-log. */
    fun describe(store: RestoreStore, projectId: String?): JSONObject = JSONObject().apply {
        put("project", store.lastProjectId ?: JSONObject.NULL)
        projectId?.let { put("chat", store.lastChatId(it) ?: JSONObject.NULL) }
        put("running", store.runningChat?.let { "${it.first}/${it.second}" } ?: JSONObject.NULL)
    }
}
