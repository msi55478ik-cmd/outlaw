package com.jarves.mh.outlaw.agents

import android.content.Context

/**
 * 0.2.0 Y4: Réglages › Autorisations › Équipe « Les agents peuvent s’écrire entre eux » (on by default). Off: no
 * delegation leaves (the one relay, [com.jarves.mh.ui.myagents.dispatchDelegation], starts nothing) and the card says why.
 */
object AgentTalk {
    private const val PREFS = "outlaw_agent_talk"
    private const val KEY = "on"

    fun enabled(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)

    /**
     * 0.2.5 ROOT STEER 2: the toggle governs what one agent sends another. A relay with no sending agent — the team
     * watchdog's relaunch, a ticket the person gives — is the system or the person, and always goes through.
     */
    fun relayAllowed(context: Context, fromAgent: Boolean): Boolean = !fromAgent || enabled(context)

    fun set(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
    }
}
