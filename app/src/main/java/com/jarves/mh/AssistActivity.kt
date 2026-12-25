package com.jarves.mh

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * 0.2.0 AC2: the phone's assistant entry (long press on Home, or the assistant gesture). No screen of its own: it hands
 * Outlaw the request, which opens the main agent's chat in a voice call. Only the system's ASSIST action counts, and
 * Outlaw accepts the hand-off only with this process's one-time token (gauntlet R1: no other app can start the call).
 */
class AssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == Intent.ACTION_ASSIST && holdsAssistantRole()) {
            startActivity(
                Intent(this, MainActivity::class.java).setAction(com.jarves.mh.ui.voice.AssistEntry.ACTION)
                    .putExtra(com.jarves.mh.ui.voice.AssistEntry.EXTRA_TOKEN, com.jarves.mh.ui.voice.AssistEntry.newToken())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        }
        finish()
    }

    /** Gauntlet R2: the call starts only while Outlaw IS the phone's assistant (a role only the person grants). */
    private fun holdsAssistantRole(): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= 29) runCatching { getSystemService(android.app.role.RoleManager::class.java)?.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT) == true }.getOrDefault(false)
        else true
}
