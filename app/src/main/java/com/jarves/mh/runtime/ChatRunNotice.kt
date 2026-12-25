package com.jarves.mh.runtime

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.jarves.mh.MainActivity

/**
 * What the running-turn notification says about the chat it belongs to (0.4 L5, background runs).
 * The view model fills it from its run state machine; [RuntimeExecutionService] reads it when it
 * draws the ongoing notification ("Outlaw travaille… · <chat>", the number of messages waiting).
 * Process-wide on purpose: the service and the view model live in the same process.
 */
internal object ChatRunNotice {
    @Volatile var projectId: String? = null
    @Volatile var chatId: String? = null
    @Volatile var chatTitle: String? = null
    @Volatile var queued: Int = 0
    /** 0.2.0 AC1: the agent the running chat belongs to (« Jules travaille… »), null for a plain chat. */
    @Volatile var agentName: String? = null
    /**
     * True while the app's view model is alive: it posts the per-chat "Terminé / Échec" notification
     * itself (only when the person is not looking at that chat), so the service only stops.
     */
    @Volatile var appPostsResults: Boolean = false
    /** Set by the running service: redraws the ongoing notification after a change here. */
    @Volatile var refresh: (() -> Unit)? = null

    fun clearChat() {
        projectId = null
        chatId = null
        chatTitle = null
        queued = 0
        agentName = null
    }

    const val EXTRA_OPEN_PROJECT = "com.jarves.mh.open_project"
    const val EXTRA_OPEN_CHAT = "com.jarves.mh.open_chat"

    /** Opens the app on [chatId] of [projectId] (or just the app when either is null). */
    fun openChatIntent(context: Context, projectId: String?, chatId: String?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (projectId != null && chatId != null) {
                putExtra(EXTRA_OPEN_PROJECT, projectId)
                putExtra(EXTRA_OPEN_CHAT, chatId)
            }
        }
        // One request code per chat so two result notifications keep their own extras.
        val code = if (chatId == null) 1 else 1_000 + (chatId.hashCode() and 0x3fffffff) % 1_000_000
        return PendingIntent.getActivity(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** The per-chat result notification id (never the running one, 41, or the legacy result, 42). */
    fun resultNotificationId(chatId: String): Int = 10_000 + (chatId.hashCode() and 0x3fffffff) % 1_000_000
}
