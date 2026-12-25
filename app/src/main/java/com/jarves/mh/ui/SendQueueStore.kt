package com.jarves.mh.ui

import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.ChatAttachment
import org.json.JSONArray
import org.json.JSONObject

/**
 * The send queue on disk (N-M2): a message typed offline or behind a running task must survive
 * the phone killing Outlaw. Small JSON in the app preferences, rewritten on every change.
 */
internal object SendQueueStore {
    fun encode(queue: Collection<QueuedFollowUp>): String = JSONArray().apply {
        queue.forEach { q ->
            put(
                JSONObject()
                    .put("id", q.id)
                    .put("project", q.projectId)
                    .put("chat", q.chatId ?: "")
                    .put("prompt", q.prompt)
                    .put("mode", q.modeOverride?.key ?: "")
                    .put("preamble", q.historyPreamble ?: "")
                    // hf2: an agent's brief around the prompt survives the phone killing Outlaw too.
                    .also { o -> q.wrap?.let { o.put("brief", it.toJson()) } }
                    // B4.4 group fix: a group member's own engine travels with its queued message (kept across a kill).
                    .also { o -> q.engine?.let { o.put("engine", it.toJson()) } }
                    .put("attachments", JSONArray().apply {
                        q.attachments.forEach { a ->
                            put(JSONObject().put("id", a.id).put("name", a.displayName).put("path", a.relativePath).put("mime", a.mimeType).put("size", a.sizeBytes))
                        }
                    }),
            )
        }
    }.toString()

    fun decode(raw: String?): List<QueuedFollowUp> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            runCatching {
                val o = array.getJSONObject(i)
                val attachments = o.optJSONArray("attachments")?.let { a ->
                    (0 until a.length()).map { j ->
                        val x = a.getJSONObject(j)
                        ChatAttachment(x.getString("id"), x.getString("name"), x.getString("path"), x.optString("mime"), x.optLong("size"))
                    }
                }.orEmpty()
                QueuedFollowUp(
                    id = o.getString("id"),
                    projectId = o.getString("project"),
                    chatId = o.optString("chat").takeIf(String::isNotBlank),
                    prompt = o.getString("prompt"),
                    attachments = attachments,
                    modeOverride = AgyMode.fromKey(o.optString("mode")),
                    historyPreamble = o.optString("preamble").takeIf(String::isNotBlank),
                    wrap = com.jarves.mh.model.PromptWrap.fromJson(o.optJSONObject("brief")),
                    engine = TurnEngine.fromJson(o.optJSONObject("engine")),
                )
            }.getOrNull()
        }
    }

    /** True when [item] belongs to the chat on screen (an item without a chat belongs to its project). */
    fun belongsTo(item: QueuedFollowUp, projectId: String?, chatId: String?): Boolean =
        projectId != null && item.projectId == projectId && (item.chatId == null || item.chatId == chatId)

    /** Minor 9: the oldest item of [projectId] queued in a chat other than [chatId], or null. */
    fun nextInOtherChat(queue: Collection<QueuedFollowUp>, projectId: String?, chatId: String?): QueuedFollowUp? =
        queue.firstOrNull { projectId != null && it.projectId == projectId && it.chatId != null && it.chatId != chatId }

    /** The next item to send in the chat on screen; items of other chats wait for theirs. */
    fun next(queue: Collection<QueuedFollowUp>, projectId: String?, chatId: String?): QueuedFollowUp? =
        queue.firstOrNull { belongsTo(it, projectId, chatId) }
}
