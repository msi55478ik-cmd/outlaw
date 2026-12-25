package com.jarves.mh.outlaw.ux

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.jarves.mh.outlaw.core.RunEnd

/** The person-visible words of the run notifications (the UI fills them from string resources, 7 locales). */
data class RunNotifierTexts(
    val channel: String = "Fin des tâches",
    val doneVerified: String = "Terminé · Vérifié",
    val done: String = "Terminé",
    val failed: String = "Échec",
    val parked: String = "En pause",
    val budget: String = BudgetGuard.PARK_TEXT,
    /** 0.2.0 AB1: « Jules a fini » / « Jules t’attend » ([agentDone] and [agentWaiting] carry %1$s = the agent). */
    val agentDone: String = "%1\$s a fini",
    val agentWaiting: String = "%1\$s t’attend",
    val waiting: String = "T’attend",
)

/**
 * Scope 35 — « Terminé · Vérifié », « Échec », « En pause »/« Budget atteint ». The approval question itself is NOT
 * posted here: the broker's approval notification stays the single answer path (« Attend ta validation »).
 */
object RunNotifier {
    /** (title, body) for a run end, or null when nothing is worth a notification (cancelled by the person). */
    fun textFor(end: RunEnd, project: String, recap: String, detail: String, texts: RunNotifierTexts = RunNotifierTexts()): Pair<String, String>? {
        val title = when (end) {
            RunEnd.VERIFIED -> texts.doneVerified
            RunEnd.DONE, RunEnd.UNVERIFIED -> texts.done
            RunEnd.FAILED, RunEnd.STEP_LIMIT, RunEnd.TIME_LIMIT -> texts.failed
            RunEnd.PARKED -> if (detail.contains(BudgetGuard.PARK_TEXT) || detail.contains(EngineTexts.current.park)) texts.budget else texts.parked
            RunEnd.CANCELLED -> return null
        }
        return "$title · $project" to recap.ifBlank { detail }.take(300)
    }
}

/** Posts the run-end notification when the app is not in front (the chat already shows it otherwise). */
class AndroidRunNotifier(
    private val context: Context,
    private val texts: () -> RunNotifierTexts,
    private val inForeground: () -> Boolean,
    private val smallIcon: Int,
) {
    /**
     * 0.2.0 AB1–AB3: only « fini » or « t’attend », once per run, never while the app is open, never for an agent whose
     * « Notifications » switch is off; the text is the start of the answer ([answer]).
     */
    fun ended(runId: String, project: String, end: RunEnd, recap: String, detail: String, answer: String = "", agent: String? = null, muted: Boolean = false, chatId: String? = null) {
        if (inForeground() || muted) return
        val (title, body) = NotifyPolicy.textFor(end, agent, project, answer, recap, detail, texts()) ?: return
        if (!NotifyPolicy.firstTime(runId) || !NotifyPolicy.claimChat(chatId)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, texts().channel, NotificationManager.IMPORTANCE_DEFAULT))
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val pi = launch?.let { android.app.PendingIntent.getActivity(context, runId.hashCode(), it, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT) }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(smallIcon)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .apply { if (pi != null) setContentIntent(pi) }
            .build()
        runCatching { nm.notify(TAG, runId.hashCode(), n) }
    }

    companion object {
        const val CHANNEL = "outlaw_run_end"
        const val TAG = "outlaw.run"
    }
}


/**
 * 0.2.0 AB1/AB3: a notification says only « Jules a fini » or « Jules t’attend », once per run, never while the app is
 * open, with the start of the answer as its text (the code blocks and markdown marks left out).
 */
object NotifyPolicy {
    enum class Kind { DONE, WAITING }

    fun kindOf(end: RunEnd): Kind? = when (end) {
        RunEnd.VERIFIED, RunEnd.DONE, RunEnd.UNVERIFIED -> Kind.DONE
        RunEnd.FAILED, RunEnd.STEP_LIMIT, RunEnd.TIME_LIMIT, RunEnd.PARKED -> Kind.WAITING
        RunEnd.CANCELLED -> null
    }

    private val posted = LinkedHashSet<String>()

    /** True the first time for [runId] (a bounded memory of the last 200 runs). */
    fun firstTime(runId: String): Boolean = synchronized(posted) {
        if (!posted.add(runId)) return false
        if (posted.size > 200) posted.remove(posted.first())
        true
    }

    private val chats = HashMap<String, Long>()

    /**
     * Once per chat turn across the two posters (this engine's notifier and the app's background-run notice): true for the
     * first claim of [chatId] within [windowMs] (null = nothing to share, true).
     */
    fun claimChat(chatId: String?, now: Long = System.currentTimeMillis(), windowMs: Long = 90_000L): Boolean {
        if (chatId == null) return true
        synchronized(chats) {
            val last = chats[chatId]
            if (last != null && now - last < windowMs) return false
            chats[chatId] = now
            if (chats.size > 200) chats.keys.firstOrNull()?.let(chats::remove)
            return true
        }
    }

    /** The answer's first words for a notification: no code block, no agent card, no markdown marks, one line. */
    fun answerStart(text: String, max: Int = 180): String {
        val noBlocks = text.replace(Regex("```.*?(```|$)", RegexOption.DOT_MATCHES_ALL), " ")
        val plain = noBlocks.replace(Regex("[*_`#>]+"), "").replace(Regex("\\[([^\\]]*)\\]\\([^)]*\\)"), "$1").replace(Regex("\\s+"), " ").trim()
        return if (plain.length > max) plain.take(max - 1).trimEnd() + "…" else plain
    }

    /** (title, body) for an agent's run end, or null when nothing is worth a notification. */
    fun textFor(end: RunEnd, agent: String?, project: String, answer: String, recap: String, detail: String, texts: RunNotifierTexts): Pair<String, String>? {
        val kind = kindOf(end) ?: return null
        val title = if (agent != null) (if (kind == Kind.DONE) texts.agentDone else texts.agentWaiting).replace("%1\$s", agent)
        else (if (kind == Kind.DONE) texts.done else texts.waiting) + (if (project.isNotBlank()) " · $project" else "")
        return title to answerStart(answer).ifBlank { recap.ifBlank { detail } }.take(300)
    }
}

/** 0.2.0 AB3: the run's last answer, kept between the end of the run and its notification. */
object RunAnswers {
    private val map = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun put(runId: String, text: String) { if (text.isNotBlank()) map[runId] = text.take(4_000) }
    fun take(runId: String): String = map.remove(runId).orEmpty()
}
