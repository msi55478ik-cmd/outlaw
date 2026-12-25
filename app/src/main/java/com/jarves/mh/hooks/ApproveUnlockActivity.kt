package com.jarves.mh.hooks

import android.app.Activity
import android.app.KeyguardManager
import android.os.Bundle
import androidx.core.app.NotificationManagerCompat
import java.io.File

/**
 * ADR 0007 §3 — the notification's Autoriser. No UI, not exported, excluded from recents, no history.
 *
 * Locked (= `isKeyguardLocked || isDeviceLocked`, a swipe-only lock counts) → `requestDismissKeyguard`; only
 * `onDismissSucceeded` (or not locked at all) re-checks the request is still live and writes the allow, through
 * [ApprovalAnswers.allowAfterUnlock] → [AllowReplyWriter] (source: unlocked notification). Cancel, error
 * or an expired request → nothing is written. The decision itself is [UnlockApproval], unit-tested without Android.
 */
class ApproveUnlockActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val req = UnlockApproval.Request.from(
            requestId = intent?.getStringExtra(ApprovalNotifier.EXTRA_REQUEST),
            dir = intent?.getStringExtra(ApprovalNotifier.EXTRA_DIR),
            notificationId = intent?.getIntExtra(ApprovalNotifier.EXTRA_NOTIFICATION, 0) ?: 0,
            appDataDir = applicationInfo.dataDir,
        )
        if (req == null || savedInstanceState != null) { finish(); return }
        val km = getSystemService(KeyguardManager::class.java)
        val locked = km == null || UnlockApproval.isLocked(km.isKeyguardLocked, km.isDeviceLocked)
        if (!locked) {
            finishWith(req, UnlockApproval.Result.NotLocked)
            return
        }
        km.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = finishWith(req, UnlockApproval.Result.Succeeded)
                override fun onDismissCancelled() = finishWith(req, UnlockApproval.Result.Cancelled)
                override fun onDismissError() = finishWith(req, UnlockApproval.Result.Error)
            },
        )
    }

    private fun finishWith(req: UnlockApproval.Request, result: UnlockApproval.Result) {
        val app = applicationContext
        Thread {
            val allowed = runCatching { UnlockApproval.apply(req, result, System.currentTimeMillis()) }.getOrDefault(false)
            if (allowed) {
                runCatching { NotificationManagerCompat.from(app).cancel(req.notificationId) }
                ApprovalActionReceiver.onAnswered?.invoke(req.requestId)
            }
        }.start()
        finish()
    }
}

/** The unlock-then-allow decision of [ApproveUnlockActivity], without Android. */
object UnlockApproval {
    enum class Result { NotLocked, Succeeded, Cancelled, Error }

    data class Request(val requestId: String, val dir: File, val notificationId: Int) {
        companion object {
            /** Null for a missing/unsafe id or an approvals dir outside the app's own data dir. */
            fun from(requestId: String?, dir: String?, notificationId: Int, appDataDir: String?): Request? {
                val id = requestId?.takeIf(ApprovalLiveness::isSafeId) ?: return null
                val d = dir?.let { File(it).canonicalFile } ?: return null
                val root = appDataDir?.let { File(it).canonicalFile } ?: return null
                if (!d.path.startsWith(root.path + File.separator)) return null
                return Request(id, d, notificationId)
            }
        }
    }

    /** ADR 0007 §2: never loosened vs 0.4 — a swipe-only lock counts as locked. */
    fun isLocked(keyguardLocked: Boolean, deviceLocked: Boolean): Boolean = keyguardLocked || deviceLocked

    /** Writes the allow only after [Result.NotLocked] or [Result.Succeeded], and only if the request is still live. */
    fun apply(req: Request, result: Result, now: Long, broker: ApprovalBroker? = ApprovalBroker.live): Boolean = when (result) {
        Result.NotLocked, Result.Succeeded -> ApprovalAnswers.allowAfterUnlock(req.dir, req.requestId, now, broker)
        Result.Cancelled, Result.Error -> false
    }
}
