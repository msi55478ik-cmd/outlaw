package com.jarves.mh.ui.obsidian

import com.jarves.mh.ui.poste.PosteRow

/**
 * 0.2.5 drawer (Guest 6 nov. 11:16 « Retravaille aussi »): what a chat row is called. A chat still called by the app's
 * placeholder (« Nouvelle conversation » in any of the app's languages) is named from its first exchange, like ChatGPT;
 * a chat with nothing in it is not listed at all. Never a placeholder on screen.
 */
object DrawerTitles {
    /** The app's own default chat names, every locale it ships (vm_new_chat, chat_new, ws_new_chat) + legacy ones. */
    val PLACEHOLDERS: Set<String> = setOf(
        "New chat", "New conversation", "Nouvelle conversation", "Nouvelle discussion", "Nuevo chat", "Nueva conversación",
        "Новый чат", "Новый диалог", "محادثة جديدة", "नई चैट", "नई बातचीत", "新聊天", "新建对话", "新建聊天", "Chat", "Main chat",
    ).map { it.lowercase() }.toSet()

    const val MAX = 42

    fun isPlaceholder(title: String): Boolean = title.isBlank() || title.trim().lowercase() in PLACEHOLDERS

    /** The row's title, or null when the chat is empty (not listed). */
    fun display(row: PosteRow): String? {
        if (!isPlaceholder(row.title)) return row.title
        val first = row.preview.replace(Regex("\\s+"), " ").trim()
        if (first.isEmpty()) return null
        return if (first.length <= MAX) first else first.take(MAX - 1).trimEnd() + "…"
    }
}

/** A group room (salon) in the drawer: its conversation opens from here (Buzz's channels). */
data class DrawerRoom(val id: String, val name: String, val members: Int = 0, val unread: Boolean = false)

/** An agent's private conversation (Buzz's direct messages). */
data class DrawerPrivate(val agentId: String, val name: String, val running: Boolean = false, val unread: Boolean = false)

const val DRAWER_ROOMS_TAG = "drawer-rooms"
const val DRAWER_PRIVATES_TAG = "drawer-privates"
const val DRAWER_ROW_MENU_TAG = "drawer-row-menu"
const val DRAWER_RENAME_FIELD_TAG = "drawer-rename-field"
