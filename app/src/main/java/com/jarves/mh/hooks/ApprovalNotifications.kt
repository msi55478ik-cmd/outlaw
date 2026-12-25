package com.jarves.mh.hooks

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.jarves.mh.R
import com.jarves.mh.runtime.ChatRunNotice
import com.jarves.mh.ui.AppStrings
import java.io.File

/** 0.4 L8: posts and cancels the background approval notifications planned by [ApprovalNoticePlanner]. */
internal class ApprovalNotifier(private val context: Context, private val approvalsDir: () -> File?) {

    fun execute(commands: List<ApprovalNoticeCommand>) {
        if (commands.isEmpty()) return
        val manager = NotificationManagerCompat.from(context)
        for (c in commands) when (c) {
            is ApprovalNoticeCommand.Cancel -> runCatching { manager.cancel(c.notificationId) }
            is ApprovalNoticeCommand.Post -> post(manager, c.notice)
        }
    }

    private fun allowed(): Boolean =
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun post(manager: NotificationManagerCompat, n: ApprovalNotice) {
        if (!allowed()) return
        val dir = approvalsDir() ?: return
        ensureChannel(context)
        val strings = AppStrings.context(context)
        val who = n.preset?.takeIf { it.isNotBlank() } ?: "Outlaw"
        // 0.2.0 CO: the same words as the in-chat card (E1) — « Jules veut lancer une commande »; a question keeps « Jules te demande ».
        val title = if (n.question) strings.getString(R.string.a_notif_title, who) else noticeTitle(strings, who, n.kind)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(n.detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(n.detail))
            // ADR 0007 §9: the content intent only opens the mission with the card focused; it never answers.
            .setContentIntent(ChatRunNotice.openChatIntent(context, n.projectId, n.chatId))
        if (n.question) {
            builder.addAction(replyAction(strings.getString(R.string.a_reply), receiverIntent(dir, n, ACTION_REPLY)))
            builder.addAction(0, strings.getString(R.string.a_refuse), receiverIntent(dir, n, ACTION_ANSWER))
        } else {
            // ADR 0007 §3: Autoriser opens ApproveUnlockActivity (keyguard dismiss first); Refuser stays a broadcast.
            builder.addAction(allowAction(strings.getString(R.string.a_allow), unlockIntent(dir, n)))
            builder.addAction(0, strings.getString(R.string.a_refuse), receiverIntent(dir, n, ACTION_ANSWER))
        }
        val notification = builder
            // R4-M3: the command stays off the lock screen; a generic version is shown there instead.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(strings.getString(R.string.a_notif_private)))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setTimeoutAfter(ApprovalProtocol.WAIT_SECONDS * 1000L)
            .build()
        try {
            manager.notify(n.notificationId, notification)
        } catch (_: SecurityException) {
            // Permission withdrawn between the check and the post.
        }
    }

    private fun publicVersion(title: String) = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(title)
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .build()

    /** Refuser (deny) and Répondre (andon reply): broadcasts to the non-exported [ApprovalActionReceiver]. No allow extra exists. */
    private fun receiverIntent(dir: File, n: ApprovalNotice, action: String): PendingIntent {
        val intent = Intent(context, ApprovalActionReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_REQUEST, n.requestId)
            putExtra(EXTRA_DIR, dir.absolutePath)
            putExtra(EXTRA_NOTIFICATION, n.notificationId)
        }
        val reply = action == ACTION_REPLY
        val code = n.notificationId * 4 + if (reply) 2 else 0
        // RemoteInput needs a mutable PendingIntent (the system adds the typed text); Refuser stays immutable.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (reply) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, code, intent, flags)
    }

    /** Autoriser: an activity PendingIntent (not a trampoline, works on target 28 and 36). */
    private fun unlockIntent(dir: File, n: ApprovalNotice): PendingIntent {
        val intent = Intent(context, ApproveUnlockActivity::class.java).apply {
            putExtra(EXTRA_REQUEST, n.requestId)
            putExtra(EXTRA_DIR, dir.absolutePath)
            putExtra(EXTRA_NOTIFICATION, n.notificationId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        }
        return PendingIntent.getActivity(context, n.notificationId * 4 + 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    companion object {
        const val CHANNEL_ID = "approvals"

        /** 0.2.0 CO: « {agent} veut {action} », the in-chat card's title (ApprovalKindText.wants), never a tool id. */
        fun noticeTitle(strings: Context, who: String, kind: ActionKind): String =
            strings.getString(R.string.v020_appr_wants, who, strings.getString(com.jarves.mh.ui.approval.ApprovalKindText.wants(kind)))

        /**
         * R4-M3: "Autoriser" needs the phone unlocked (API 31+: the system asks for the PIN/fingerprint before the
         * action runs; older systems are covered by [ApprovalActionReceiver.mayApply]). "Refuser" stays one tap.
         */
        fun allowAction(label: String, intent: PendingIntent): NotificationCompat.Action =
            NotificationCompat.Action.Builder(0, label, intent)
                .setAuthenticationRequired(true)
                .build()
        fun replyAction(label: String, intent: PendingIntent): NotificationCompat.Action =
            NotificationCompat.Action.Builder(0, label, intent)
                .addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel(label).build())
                .setAllowGeneratedReplies(false)
                .build()

        /** Refuser (the only answer a broadcast may carry). */
        const val ACTION_ANSWER = "com.jarves.mh.APPROVAL_ANSWER"
        /** Andon Répondre (RemoteInput text). */
        const val ACTION_REPLY = "com.jarves.mh.APPROVAL_REPLY"
        const val KEY_REPLY = "com.jarves.mh.approval_reply_text"
        const val EXTRA_REQUEST = "com.jarves.mh.approval_request"
        const val EXTRA_DIR = "com.jarves.mh.approval_dir"
        const val EXTRA_NOTIFICATION = "com.jarves.mh.approval_notification"

        fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, AppStrings.get(context, R.string.a_channel_name), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = AppStrings.get(context, R.string.a_channel_desc)
                },
            )
        }
    }
}

/**
 * Refuser and Répondre on the notification: answers the hook without opening the app. ADR 0007 §1/§3: this receiver
 * can never allow — there is no allow extra, and an allow from the notification exists only in [ApproveUnlockActivity].
 */
class ApprovalActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != ApprovalNotifier.ACTION_ANSWER && action != ApprovalNotifier.ACTION_REPLY) return
        val id = intent.getStringExtra(ApprovalNotifier.EXTRA_REQUEST)?.takeIf(ApprovalLiveness::isSafeId) ?: return
        val dir = intent.getStringExtra(ApprovalNotifier.EXTRA_DIR)?.let(::File) ?: return
        val text = if (action == ApprovalNotifier.ACTION_REPLY) {
            RemoteInput.getResultsFromIntent(intent)?.getCharSequence(ApprovalNotifier.KEY_REPLY)?.toString()?.takeIf { it.isNotBlank() } ?: return
        } else {
            null
        }
        val notificationId = intent.getIntExtra(ApprovalNotifier.EXTRA_NOTIFICATION, ApprovalNoticePlanner.notificationId(id))
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                runCatching { if (text != null) ApprovalAnswers.reply(dir, id, text) else ApprovalAnswers.deny(dir, id) }
                runCatching { NotificationManagerCompat.from(app).cancel(notificationId) }
                onAnswered?.invoke(id)
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        /** Set by the live view model so its planner forgets the request at once. */
        @Volatile var onAnswered: ((String) -> Unit)? = null

        /** ADR 0007 §3: a broadcast never applies an allow, locked or not; a deny always applies. */
        fun mayApply(allow: Boolean, @Suppress("UNUSED_PARAMETER") keyguardLocked: Boolean): Boolean = !allow
    }
}
