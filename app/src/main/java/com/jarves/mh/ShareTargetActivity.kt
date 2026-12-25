package com.jarves.mh

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * B4.4 gap #7 (code review SHOULD 6): Android's share sheet starts its target inside the SENDING app's task, so a
 * share aimed at MainActivity (standard launch mode) brought up a second Outlaw beside the first — a second view model,
 * sessions and runtime start. This invisible door takes the share instead and hands it, with the read grant on its
 * files, to THE Outlaw (its own task, brought to front: onNewIntent, never a second instance), then closes itself.
 */
class ShareTargetActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        forward(intent)?.let { runCatching { startActivity(it) } }
        finish()
    }

    /** The share as an intent for MainActivity, or null when [incoming] is not a share. */
    private fun forward(incoming: Intent?): Intent? {
        incoming ?: return null
        if (incoming.action != Intent.ACTION_SEND && incoming.action != Intent.ACTION_SEND_MULTIPLE) return null
        return Intent(incoming).setClass(this, MainActivity::class.java).addFlags(FORWARD_FLAGS)
    }

    companion object {
        /** Outlaw's own task, its one MainActivity brought to front (onNewIntent), the files' read grant passed on. */
        const val FORWARD_FLAGS = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_GRANT_READ_URI_PERMISSION
    }
}
