package com.jarves.mh.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 0.2.5 item 6 (Hermes chat): how much of the work a chat shows. [showUsage] = the model and the tokens under each
 * answer (off by default: the thread stays a conversation).
 */
object ChatDetails {
    private const val PREFS = "outlaw_ui"
    private const val KEY_USAGE = "chat_show_usage"
    private const val KEY_CONVERSATION = "chat_conversation_only"

    var showUsage by mutableStateOf(false)
        private set

    /** 0.2.5 item 6 (Hermes « conversation only »): a finished turn shows its answer, not its steps. */
    var conversationOnly by mutableStateOf(false)
        private set

    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        showUsage = p.getBoolean(KEY_USAGE, false)
        conversationOnly = p.getBoolean(KEY_CONVERSATION, false)
    }

    fun setConversationOnly(context: Context, on: Boolean) {
        conversationOnly = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_CONVERSATION, on).apply()
    }

    /** While the agent works its steps stay (Stop and steering need them); once done they go in « conversation only ». */
    fun hidesWork(turnRunning: Boolean): Boolean = conversationOnly && !turnRunning

    fun setShowUsage(context: Context, on: Boolean) {
        showUsage = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_USAGE, on).apply()
    }
}
