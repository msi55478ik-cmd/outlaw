package com.jarves.mh.ui

import com.jarves.mh.model.ProjectChat
import java.text.Normalizer
import java.util.Calendar

/** Date sections of the drawer (PRD 8.5): Today, Yesterday, Last 7 days, Older. Pinned sits above them. */
enum class ChatAge { TODAY, YESTERDAY, WEEK, EARLIER }

internal fun chatAge(updatedAtMillis: Long, now: Long = System.currentTimeMillis()): ChatAge {
    val start = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val day = 86_400_000L
    return when {
        updatedAtMillis >= start -> ChatAge.TODAY
        updatedAtMillis >= start - day -> ChatAge.YESTERDAY
        updatedAtMillis >= start - 6 * day -> ChatAge.WEEK
        else -> ChatAge.EARLIER
    }
}

/** One row of the drawer: the chat, its shown title (rename wins), its metadata and, for search, a snippet. */
internal data class DrawerChat(
    val chat: ProjectChat,
    val title: String,
    val meta: ChatMeta = ChatMeta(),
    /** A short excerpt of the message that matched, when the match is in the text, not the title. */
    val snippet: String? = null,
) {
    val id: String get() = chat.id
}

internal sealed interface DrawerGroup {
    val chats: List<DrawerChat>
    data class Pinned(override val chats: List<DrawerChat>) : DrawerGroup
    data class Dated(val age: ChatAge, override val chats: List<DrawerChat>) : DrawerGroup
}

/** What the main list shows: pinned first, then dated groups; archived and deleted chats are counted, not shown. */
internal data class DrawerListing(val groups: List<DrawerGroup>, val archivedCount: Int) {
    val isEmpty: Boolean get() = groups.isEmpty()
}

internal fun drawerListing(
    chats: List<ProjectChat>,
    meta: Map<String, ChatMeta>,
    titleOf: (ProjectChat) -> String,
    now: Long = System.currentTimeMillis(),
): DrawerListing {
    val live = chats.filter { meta[it.id]?.deleted != true }
    val (archived, active) = live.partition { meta[it.id]?.archived == true }
    val rows = active.map { DrawerChat(it, meta[it.id]?.title ?: titleOf(it), meta[it.id] ?: ChatMeta()) }
    val pinned = rows.filter { it.meta.pinned }.sortedByDescending { it.meta.pinnedAtMillis }
    val rest = rows.filterNot { it.meta.pinned }.sortedByDescending { it.chat.updatedAtMillis }
    val groups = buildList {
        if (pinned.isNotEmpty()) add(DrawerGroup.Pinned(pinned))
        rest.groupBy { chatAge(it.chat.updatedAtMillis, now) }.toSortedMap().forEach { (age, list) -> add(DrawerGroup.Dated(age, list)) }
    }
    return DrawerListing(groups, archived.size)
}

internal fun archivedChats(
    chats: List<ProjectChat>,
    meta: Map<String, ChatMeta>,
    titleOf: (ProjectChat) -> String,
): List<DrawerChat> = chats
    .filter { meta[it.id]?.archived == true && meta[it.id]?.deleted != true }
    .sortedByDescending { it.updatedAtMillis }
    .map { DrawerChat(it, meta[it.id]?.title ?: titleOf(it), meta[it.id] ?: ChatMeta()) }

/** Lower case, accents stripped ("Paramètres" matches "parametre"), whitespace collapsed. */
internal fun searchKey(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .lowercase()
        .replace(Regex("\\s+"), " ")

/**
 * Search results: title matches first (most recent first), then text-only matches with their snippet.
 * Archived chats are included (their row says so); deleted ones never.
 */
internal fun drawerSearch(
    chats: List<ProjectChat>,
    meta: Map<String, ChatMeta>,
    titleOf: (ProjectChat) -> String,
    query: String,
    bodyHits: Map<String, String> = emptyMap(),
): List<DrawerChat> {
    val q = searchKey(query).trim()
    if (q.isEmpty()) return emptyList()
    val live = chats.filter { meta[it.id]?.deleted != true }.sortedByDescending { it.updatedAtMillis }
    val rows = live.map { DrawerChat(it, meta[it.id]?.title ?: titleOf(it), meta[it.id] ?: ChatMeta()) }
    val byTitle = rows.filter { q in searchKey(it.title) }
    val titleIds = byTitle.map { it.id }.toSet()
    val byBody = rows.filter { it.id !in titleIds && it.id in bodyHits }.map { it.copy(snippet = bodyHits[it.id]) }
    return byTitle + byBody
}

/**
 * Full-text search over message texts, for chats whose title did not match. [load] returns a chat's message
 * texts (from disk, off the main thread); stops after [limit] hits. Returns chat id to snippet.
 */
internal fun searchChatBodies(
    query: String,
    chatIds: List<String>,
    load: (String) -> List<String>,
    limit: Int = 30,
    cancelled: () -> Boolean = { false },
): Map<String, String> {
    val q = searchKey(query).trim()
    if (q.length < 2) return emptyMap()
    val hits = LinkedHashMap<String, String>()
    for (id in chatIds) {
        // A superseded search (the person typed on) stops reading transcripts at the next chat (RV-N2 nit).
        if (hits.size >= limit || cancelled()) break
        val texts = runCatching { load(id) }.getOrDefault(emptyList())
        val text = texts.firstOrNull { q in searchKey(it) } ?: continue
        hits[id] = snippetAround(text, q)
    }
    return hits
}

/**
 * About [radius] characters each side of the first match of the normalized [key], single line, with an
 * ellipsis where cut. Positions map 1:1 because [searchKey] keeps one char per char for Latin text;
 * if the mapping drifts (rare scripts), the snippet still contains the start of the text.
 */
internal fun snippetAround(text: String, key: String, radius: Int = 36): String {
    val flat = text.replace(Regex("\\s+"), " ").trim()
    val folded = searchKey(flat)
    val at = folded.indexOf(key).coerceAtLeast(0).coerceAtMost(flat.length)
    val from = (at - radius).coerceAtLeast(0)
    val to = (at + key.length + radius).coerceAtMost(flat.length)
    val start = if (from > 0) flat.indexOf(' ', from).takeIf { it in from until at }?.plus(1) ?: from else 0
    return (if (start > 0) "…" else "") + flat.substring(start, to).trim() + (if (to < flat.length) "…" else "")
}
