package com.jarves.mh.outlaw.agents

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.channels.Channel

/**
 * OUTLAW 0.2.5 item 5 B (Buzz « webhook » trigger): another app on the phone (Tasker, Automate, a script over adb) starts a
 * room automation by broadcasting [ACTION] with the automation's secret token in [EXTRA_TOKEN]. Nothing else is read from
 * the intent; a wrong token does nothing. The open app runs it in its room.
 * 0.2.7 item 3 (audit: « webhooks only while the app is open » = PARTIAL): with the app closed, the receiver hands the
 * token to [background] — production runs it on the app-scoped view model, the same door the schedules use
 * (ScheduleReceiver.onFired → AppViewModels.mainInBackground), so the room's agents work without the app on screen.
 */
object BuzzHooks {
    const val ACTION = "com.jarves.mh.outlaw.ROOM_HOOK"
    const val EXTRA_TOKEN = "token"
    val calls = Channel<String>(capacity = 8, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)

    /** 0.2.7: runs a valid token without the UI (set in OutlawApplication); null = only the open app runs it. */
    @Volatile var background: ((android.app.Application, String) -> Unit)? = null

    fun valid(token: String?): String? = token?.trim()?.takeIf { t -> t.length in 24..128 && t.all { it.isLetterOrDigit() } }

    fun accept(token: String?): Boolean {
        val t = valid(token) ?: return false
        return calls.trySend(t).isSuccess
    }

    /** The receiver's door: in the background when the app can run it there, else queued for the open app. */
    fun receive(app: android.app.Application?, token: String?): Boolean {
        val t = valid(token) ?: return false
        val run = background
        if (app != null && run != null) { run(app, t); return true }
        return calls.trySend(t).isSuccess
    }
}

class BuzzHookReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BuzzHooks.ACTION) return
        BuzzHooks.receive(context.applicationContext as? android.app.Application, intent.getStringExtra(BuzzHooks.EXTRA_TOKEN))
    }
}
