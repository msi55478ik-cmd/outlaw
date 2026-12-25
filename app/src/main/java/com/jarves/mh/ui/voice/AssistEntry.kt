package com.jarves.mh.ui.voice

import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.agents.mainAgentOf

/**
 * 0.2.0 AC2: Outlaw as the phone's assistant. The long press on Home opens the main agent's latest chat and starts a voice
 * call there, once ([consume] answers true a single time for that agent).
 */
object AssistEntry {
    const val ACTION = "com.jarves.mh.action.ASSIST_CALL"
    const val EXTRA_TOKEN = "com.jarves.mh.extra.ASSIST_TOKEN"

    @Volatile private var token: String? = null

    /** A one-time token minted by [com.jarves.mh.AssistActivity] for its own hand-off (in memory only). */
    fun newToken(): String = java.util.UUID.randomUUID().toString().also { token = it }

    /** True once for the token just minted; any other intent (another app's) is refused. */
    @Synchronized fun accept(t: String?): Boolean {
        val ok = t != null && t == token
        if (ok) token = null
        return ok
    }

    data class Target(val agentId: String, val projectId: String, val chatId: String)

    @Volatile private var pending: String? = null

    /** The main agent and its newest chat that has a project; null when it has none yet (Outlaw then just opens). */
    fun target(agents: List<PersonalAgent>): Target? {
        val main = mainAgentOf(agents) ?: return null
        val usable = main.tasks.filter { it.projectId.isNotBlank() && it.chatId.isNotBlank() }
        // The person's own chats first (a delegation's chat only when there is nothing else).
        val task = (usable.filter { it.origin == null }.ifEmpty { usable }).maxByOrNull { it.startedAt } ?: return null
        return Target(main.id, task.projectId, task.chatId)
    }

    fun arm(agentId: String) { pending = agentId }

    /** True once, in the chat of the armed agent: that chat starts the call. */
    @Synchronized fun consume(agentId: String): Boolean {
        if (pending != agentId) return false
        pending = null
        return true
    }
}

/** 0.2.0 AC2: the system's « default apps » page (where the assistant is chosen); the plain settings when it is missing. */
object AssistSettings {
    fun open(context: android.content.Context) {
        val tries = listOf(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS, android.provider.Settings.ACTION_SETTINGS)
        for (a in tries) {
            if (runCatching { context.startActivity(android.content.Intent(a).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)) return
        }
    }
}
