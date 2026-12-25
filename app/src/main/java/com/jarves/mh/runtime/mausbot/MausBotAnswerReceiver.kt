package com.jarves.mh.runtime.mausbot

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.RemoteInput

/**
 * 0.2.6 item 3: a MausBot notification answered where it is — a tap (Allow, Deny, a choice, Done) or typed words —
 * goes to the MausBot server Outlaw started, through [MausBotInboxPoller.answer]. Private (not exported): only
 * Outlaw's own notifications reach it.
 */
class MausBotAnswerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val (row, words) = answerOf(intent) ?: return
        val pending = goAsync()
        MausBotInboxPoller.answerInBackground(context, row, words) { runCatching { pending.finish() } }
    }

    companion object {
        const val EXTRA_ROW = "mausbot_row"
        const val EXTRA_WORDS = "mausbot_words"
        const val KEY_TEXT = "mausbot_answer_text"

        /** The row and the words of a tap or a typed reply; null when it carries neither. */
        fun answerOf(intent: Intent): Pair<String, String>? {
            val row = intent.getStringExtra(EXTRA_ROW)?.takeIf { it.isNotBlank() } ?: return null
            val typed = runCatching { RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT)?.toString() }.getOrNull()
            val words = typed ?: intent.getStringExtra(EXTRA_WORDS) ?: return null
            return row to words
        }

        /** One action's intent: [words] for a tap, null for a typed reply (then mutable, so the system can add the words). */
        fun intent(context: Context, row: String, words: String?, code: Int): PendingIntent {
            val i = Intent(context, MausBotAnswerReceiver::class.java).setAction("mausbot.answer.$row.$code").putExtra(EXTRA_ROW, row)
            if (words != null) i.putExtra(EXTRA_WORDS, words)
            val mutable = if (words == null && Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else if (words == null) 0 else PendingIntent.FLAG_IMMUTABLE
            return PendingIntent.getBroadcast(context, ((row.hashCode() and 0xFFF) shl 3) + code, i, mutable or PendingIntent.FLAG_UPDATE_CURRENT)
        }
    }
}
