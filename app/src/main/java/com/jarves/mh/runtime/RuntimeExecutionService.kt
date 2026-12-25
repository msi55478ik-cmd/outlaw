package com.jarves.mh.runtime

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.net.wifi.WifiManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.jarves.mh.outlaw.run.RunService
import com.jarves.mh.MainActivity
import com.jarves.mh.R
import com.jarves.mh.ui.AppStrings

internal object RuntimeTaskController {
    @Volatile var stopAction: (() -> Unit)? = null

    fun requestStop() {
        stopAction?.invoke()
    }
}

class RuntimeExecutionService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    /** b4h1: Wi-Fi kept awake with the CPU (Android 13 and older; the lock does nothing from Android 14). */
    private var wifiLock: WifiManager.WifiLock? = null
    /** b4h1: the agent the running turn belongs to (« Antigravity »), shown with its phase. */
    private var agentLabel: String? = null
    private var phase: TurnPhase = TurnPhase.RUNNING
    /**
     * b4h1 (Guest 2026-10-28: « network is unreachable » 3 s after a dropped agy turn): an automatic resume between two
     * turns holds the service foreground, so Android never sees a background app in between (no network cut, no freeze).
     */
    private val holds = linkedSetOf<String>()
    private val lingerStop = Runnable { stopIfIdle() }
    // Resolved lazily: string resources are not reachable before the Service is attached.
    private var projectNameOverride: String? = null
    private var notificationTitleOverride: String? = null
    private val projectName: String
        get() = projectNameOverride ?: AppStrings.get(this, R.string.rt_exec_default_project)
    private val notificationTitle: String
        get() = notificationTitleOverride ?: AppStrings.get(this, R.string.rt_exec_default_title)
    private var canStop: Boolean = true
    private var taskRunning: Boolean = false
    /** The last step shown, so a chat/queue change (0.4 L5) redraws the same line. */
    private var lastDetail: String? = null
    /** H6a: the RunHost has a live or queued run; the service stays foreground and sticky until it is idle. */
    private var hostMode: Boolean = false
    private val hostTick = object : Runnable {
        override fun run() {
            if (!hostMode) return
            RunService.publishProgress()
            // 0.1.1 J (perf audit P0-2): redraw only changed words; hold the CPU only while a run really executes.
            if (!taskRunning) {
                val text = hostDetail()
                if (com.jarves.mh.outlaw.run.HostKeepAwake.shouldRenotify(lastHostText, text)) {
                    getSystemService(NotificationManager::class.java)
                        .notify(RUNNING_NOTIFICATION_ID, runningNotification(text, includeStop = true))
                    lastHostText = text
                }
            }
            val states = com.jarves.mh.outlaw.run.RunHostImpl.peek()?.liveRuns()?.map { it.state }.orEmpty()
            if (taskRunning || com.jarves.mh.outlaw.run.HostKeepAwake.needsWakeLock(states)) {
                if (com.jarves.mh.outlaw.run.HostKeepAwake.mayReacquire(wakeHeldSince, System.currentTimeMillis(), MAX_WAKE_LOCK_MS)) acquireWakeLock()
            } else {
                releaseWakeLock()
            }
            mainHandler.postDelayed(this, HOST_TICK_MS)
        }
    }
    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    /** 0.1.1 J: the host notification's last words, and when the current continuous wake-lock hold began. */
    private var lastHostText: String? = null
    private var wakeHeldSince: Long? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannels(this)
        ChatRunNotice.refresh = {
            mainHandler.post {
                val detail = lastDetail
                if (taskRunning && detail != null) {
                    getSystemService(NotificationManager::class.java)
                        .notify(RUNNING_NOTIFICATION_ID, runningNotification(detail, includeStop = canStop))
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (handledHostIntent(intent)) return RunService.startMode()
        intent?.getStringExtra(EXTRA_PROJECT_NAME)?.takeIf(String::isNotBlank)?.let { projectNameOverride = it }
        intent?.getStringExtra(EXTRA_TITLE)?.takeIf(String::isNotBlank)?.let { notificationTitleOverride = it }
        if (intent?.hasExtra(EXTRA_CAN_STOP) == true) canStop = intent.getBooleanExtra(EXTRA_CAN_STOP, true)
        when (intent?.action ?: ACTION_START) {
            ACTION_STOP -> {
                // « Arrêter »: the chat turn stops through its chat, every RunHost run through the host (H6a).
                RunService.stopAll()
                phase = TurnPhase.STOPPING
                getSystemService(NotificationManager::class.java).notify(
                    RUNNING_NOTIFICATION_ID,
                    runningNotification(AppStrings.get(this, R.string.rt_exec_stopping), includeStop = false),
                )
            }
            ACTION_PROGRESS -> {
                // Live step updates only matter while a task is actually running.
                if (!taskRunning) return RunService.startMode()
                val detail = intent?.getStringExtra(EXTRA_DETAIL)?.takeIf { it.isNotBlank() }
                    ?: AppStrings.get(this, R.string.rt_exec_working_in, projectName)
                lastDetail = detail
                getSystemService(NotificationManager::class.java).notify(
                    RUNNING_NOTIFICATION_ID,
                    runningNotification(detail, includeStop = canStop),
                )
            }
            ACTION_COMPLETE -> finishTask(
                title = AppStrings.get(this, R.string.rt_exec_task_completed),
                detail = intent?.getStringExtra(EXTRA_DETAIL) ?: AppStrings.get(this, R.string.rt_exec_finished_in, projectName),
                failed = false,
            )
            ACTION_FAILED -> finishTask(
                title = AppStrings.get(this, R.string.rt_exec_task_attention),
                detail = intent?.getStringExtra(EXTRA_DETAIL) ?: AppStrings.get(this, R.string.rt_exec_could_not_finish),
                failed = true,
            )
            ACTION_CANCELLED -> {
                taskRunning = false
                stopIfIdle()
            }
            ACTION_HOLD -> {
                holds += intent?.getStringExtra(EXTRA_HOLD_KEY) ?: DEFAULT_HOLD_KEY
                intent?.getStringExtra(EXTRA_AGENT)?.takeIf(String::isNotBlank)?.let { agentLabel = it }
                phase = if (intent?.getBooleanExtra(EXTRA_WAITING_NETWORK, false) == true) TurnPhase.WAITING_NETWORK else TurnPhase.RESUMING
                mainHandler.removeCallbacks(lingerStop)
                startForegroundTyped(runningNotification(lastDetail.orEmpty(), includeStop = canStop))
                acquireWakeLock()
            }
            ACTION_RELEASE -> {
                holds -= intent?.getStringExtra(EXTRA_HOLD_KEY) ?: DEFAULT_HOLD_KEY
                // The resumed turn's own start may still be on its way: a short grace before the service lets go.
                if (!busy()) lingerThenStop()
            }
            else -> {
                taskRunning = true
                phase = TurnPhase.RUNNING
                agentLabel = intent?.getStringExtra(EXTRA_AGENT)?.takeIf(String::isNotBlank)
                mainHandler.removeCallbacks(lingerStop)
                val detail = intent?.getStringExtra(EXTRA_DETAIL)?.takeIf(String::isNotBlank)
                    ?: AppStrings.get(this, R.string.rt_exec_working_in, projectName)
                lastDetail = detail
                startForegroundTyped(runningNotification(detail, includeStop = canStop))
                acquireWakeLock()
            }
        }
        return RunService.startMode()
    }

    private fun startForegroundTyped(notification: android.app.Notification) {
        // Android 14+: the declared specialUse type is passed explicitly.
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        // SHOULD 5 (RV-H6a): a sticky null-intent restart may be refused foreground (Android 12+, background start):
        // never crash in the background — the run goes on and the person still gets a plain notification.
        try {
            ServiceCompat.startForeground(this, RUNNING_NOTIFICATION_ID, notification, type)
        } catch (e: Exception) {
            runCatching { (getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager).notify(RUNNING_NOTIFICATION_ID, notification) }
        }
    }

    private fun hostDetail(): String {
        val host = com.jarves.mh.outlaw.run.RunHostImpl.peek()
        val parked = host?.liveRuns()?.any { it.state == com.jarves.mh.outlaw.run.RunState.PARKED } == true
        return if (parked) AppStrings.get(this, R.string.rt_exec_working_in, projectName)
        else lastDetail ?: AppStrings.get(this, R.string.rt_exec_working_in, projectName)
    }

    /** The RunHost's own intents, and the sticky re-creation (null intent). True when handled. */
    private fun handledHostIntent(intent: Intent?): Boolean {
        when {
            intent == null -> {
                // START_STICKY re-creation after Android killed the process: the Application already recovered the runs.
                if (RunService.keepAfterRestart()) enterHostMode() else stopSelf()
            }
            intent.action == RunService.ACTION_HOST -> enterHostMode()
            intent.action == RunService.ACTION_HOST_IDLE -> leaveHostMode()
            else -> return false
        }
        return true
    }

    private fun enterHostMode() {
        val wasHost = hostMode
        hostMode = true
        if (!taskRunning) startForegroundTyped(runningNotification(hostDetail(), includeStop = true))
        acquireWakeLock()
        if (!wasHost) mainHandler.postDelayed(hostTick, HOST_TICK_MS)
    }

    private fun leaveHostMode() {
        hostMode = false
        mainHandler.removeCallbacks(hostTick)
        stopIfIdle()
    }

    private fun busy(): Boolean = taskRunning || hostMode || holds.isNotEmpty()

    /** b4h1: foreground, wake lock and service end together, and only when no turn, run or resume needs them. */
    private fun stopIfIdle() {
        if (busy()) return
        mainHandler.removeCallbacks(lingerStop)
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun lingerThenStop() {
        mainHandler.removeCallbacks(lingerStop)
        mainHandler.postDelayed(lingerStop, RESUME_LINGER_MS)
    }

    /** Swiped out of Recents: runs keep going (the service is `stopWithTask="false"` and stays foreground). */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!RunService.keepOnTaskRemoved(taskRunning)) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun runningNotification(detail: String, includeStop: Boolean): android.app.Notification {
        // 0.4 L5: the chat the turn belongs to, and how many messages wait behind it.
        val chatTitle = ChatRunNotice.chatTitle
        // Lane N (ADR 0003): the one counter, « Étape 3 sur 5 · 1 min 12 s », with the agent's line below it.
        val live = com.jarves.mh.mission.MissionProgress.live
        val counter = live?.let {
            val r = AppStrings.context(this).resources
            com.jarves.mh.mission.MissionProgress.line(
                it,
                System.currentTimeMillis(),
                com.jarves.mh.mission.MissionProgress.Templates(
                    stepOf = r.getString(R.string.n_notif_step_of),
                    step = r.getString(R.string.n_notif_step),
                    seconds = r.getString(R.string.n_dur_s),
                    minutesSeconds = r.getString(R.string.n_dur_ms),
                    hoursMinutes = r.getString(R.string.n_dur_hm),
                ),
            )
        }
        val agentLine = com.jarves.mh.mission.MissionProgress.stripElapsed(detail)
        // b4h1: title « Outlaw », value = the agent and its phase (« Antigravity · en cours »); the step lines below it.
        val agent = agentLabel
        val value = if (agent != null && (taskRunning || holds.isNotEmpty())) "$agent · ${AppStrings.get(this, phase.label)}"
        else counter ?: detail.ifBlank { notificationTitle }
        val lines = listOfNotNull(value, counter, agentLine.takeIf(String::isNotBlank)).distinct()
        // 0.2.0 AC1: an agent's turn reads « Jules travaille… » with the step below (and Stop), as a Live Update on Android 16.
        val workingAgent = ChatRunNotice.agentName?.takeIf { taskRunning || hostMode || holds.isNotEmpty() }
        val appTitle = notificationTitleOverride ?: AppStrings.get(this, R.string.app_name)
        val title = LiveWorkNotice.title(workingAgent, AppStrings.get(this, R.string.v020_live_working, "%1\$s"), appTitle)
        val shown = if (workingAgent != null) listOfNotNull(counter, agentLine.takeIf(String::isNotBlank)).distinct().ifEmpty { listOf(value) } else lines
        val builder = NotificationCompat.Builder(this, RUNNING_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(shown.first())
        if (shown.size > 1) builder.setStyle(NotificationCompat.BigTextStyle().bigText(shown.joinToString("\n")))
        if (workingAgent != null) {
            LiveWorkNotice.extras(android.os.Build.VERSION.SDK_INT, LiveWorkNotice.chip(live?.step, live?.stepCount))?.let { builder.addExtras(it) }
            // 0.2.3: the bar under « Jules travaille… » (step of total, or moving while it works without a count).
            LiveWorkNotice.progress(live?.step, live?.stepCount).let { (max, at, moving) -> builder.setProgress(max, at, moving) }
        }
        if (chatTitle != null) builder.setSubText(chatTitle)
        if (live != null) builder.setWhen(live.startedAt).setShowWhen(true).setUsesChronometer(true)
        builder
            .setContentIntent(ChatRunNotice.openChatIntent(this, ChatRunNotice.projectId, ChatRunNotice.chatId))
        val queued = ChatRunNotice.queued
        if (queued > 0) {
            val waiting = AppStrings.context(this).resources.getQuantityString(R.plurals.l5_notif_queued, queued, queued)
            builder.setSubText(listOfNotNull(chatTitle, waiting).joinToString(" · "))
        }
        builder
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (includeStop) {
            val stopIntent = PendingIntent.getService(
                this,
                2,
                Intent(this, RuntimeExecutionService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(0, AppStrings.get(this, R.string.rt_exec_stop_task), stopIntent)
        }
        return builder.build()
    }

    private fun finishTask(title: String, detail: String, failed: Boolean) {
        taskRunning = false
        lastDetail = null
        // H6a: another run (or the queue) is still live in the RunHost: stay foreground for it.
        // b4h1: so does a resume that holds the service; and a failed turn keeps it a few seconds, so the automatic
        // resume that follows a drop finds the app still foreground (its hold lands within that grace).
        val keep = busy()
        if (!keep && failed) lingerThenStop()
        else if (!keep) stopIfIdle()
        if (ChatRunNotice.appPostsResults) {
            // The app posts the per-chat result itself, and only when the person is not looking at it.
            return
        }
        val notification = NotificationCompat.Builder(this, RESULT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .setCategory(if (failed) NotificationCompat.CATEGORY_ERROR else NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        getSystemService(NotificationManager::class.java).notify(RESULT_NOTIFICATION_ID, notification)
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        1,
        Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun acquireWakeLock() {
        if (wakeHeldSince == null) wakeHeldSince = System.currentTimeMillis()
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "com.jarves.mh:active-coding-task")
            .apply { acquire(MAX_WAKE_LOCK_MS) }
        acquireWifiLock()
    }

    private fun acquireWifiLock() {
        // WIFI_MODE_FULL_HIGH_PERF keeps Wi-Fi up with the screen off on Android 9-13; from Android 14 it is a no-op.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE || wifiLock?.isHeld == true) return
        wifiLock = runCatching {
            @Suppress("DEPRECATION")
            applicationContext.getSystemService(WifiManager::class.java)
                ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "com.jarves.mh:active-coding-task")
                ?.apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
    }

    private fun releaseWakeLock() {
        wakeHeldSince = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(hostTick)
        mainHandler.removeCallbacks(lingerStop)
        ChatRunNotice.refresh = null
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.jarves.mh.START_RUNTIME"
        const val ACTION_STOP = "com.jarves.mh.STOP_RUNTIME"
        const val ACTION_PROGRESS = "com.jarves.mh.PROGRESS_RUNTIME"
        const val ACTION_COMPLETE = "com.jarves.mh.COMPLETE_RUNTIME"
        const val ACTION_FAILED = "com.jarves.mh.FAIL_RUNTIME"
        const val ACTION_CANCELLED = "com.jarves.mh.CANCEL_RUNTIME"
        const val EXTRA_PROJECT_NAME = "project_name"
        const val EXTRA_DETAIL = "detail"
        const val EXTRA_TITLE = "title"
        const val EXTRA_CAN_STOP = "can_stop"
        /** b4h1: holds the service through an automatic resume ([hold] / [release]). */
        const val ACTION_HOLD = "com.jarves.mh.HOLD_RUNTIME"
        const val ACTION_RELEASE = "com.jarves.mh.RELEASE_RUNTIME"
        const val EXTRA_AGENT = "agent"
        const val EXTRA_HOLD_KEY = "hold_key"
        const val EXTRA_WAITING_NETWORK = "waiting_network"
        private const val DEFAULT_HOLD_KEY = "hold"
        /** How long a failed turn (or a released hold) keeps the service before it stops. */
        internal const val RESUME_LINGER_MS = 15_000L

        private const val RUNNING_CHANNEL_ID = "runtime"
        internal const val RESULT_CHANNEL_ID = "task-results"
        private const val RUNNING_NOTIFICATION_ID = 41
        private const val RESULT_NOTIFICATION_ID = 42
        private const val MAX_WAKE_LOCK_MS = 90 * 60 * 1_000L
        private const val HOST_TICK_MS = 1_000L

        /** b4h1: the agent's name in the running notification (« Antigravity », « Claude Code », « Gemini CLI »). */
        fun agentName(kind: com.jarves.mh.model.AgentKind): String =
            if (kind == com.jarves.mh.model.AgentKind.ANTIGRAVITY) "Antigravity" else kind.title

        /** b4h1: keeps the service foreground (and the wake lock) until [release] with the same [key]. */
        fun hold(context: android.content.Context, key: String, agent: String, waitingNetwork: Boolean) {
            runCatching {
                androidx.core.content.ContextCompat.startForegroundService(
                    context,
                    Intent(context, RuntimeExecutionService::class.java).setAction(ACTION_HOLD)
                        .putExtra(EXTRA_HOLD_KEY, key).putExtra(EXTRA_AGENT, agent).putExtra(EXTRA_WAITING_NETWORK, waitingNetwork),
                )
            }.onFailure { android.util.Log.w("RuntimeExec", "hold not taken: ${it.javaClass.simpleName}") }
        }

        fun release(context: android.content.Context, key: String) {
            runCatching {
                context.startService(Intent(context, RuntimeExecutionService::class.java).setAction(ACTION_RELEASE).putExtra(EXTRA_HOLD_KEY, key))
            }
        }

        fun ensureNotificationChannels(context: android.content.Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(
                    RUNNING_CHANNEL_ID,
                    AppStrings.get(context, R.string.rt_exec_channel_running),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = AppStrings.get(context, R.string.rt_exec_channel_running_description)
                },
            )
            manager.createNotificationChannel(
                NotificationChannel(
                    RESULT_CHANNEL_ID,
                    AppStrings.get(context, R.string.rt_exec_channel_results),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = AppStrings.get(context, R.string.rt_exec_channel_results_description)
                },
            )
        }
    }
}

/** b4h1: what the running notification says after the agent's name. */
internal enum class TurnPhase(@androidx.annotation.StringRes val label: Int) {
    RUNNING(R.string.b4h1_notif_running),
    WAITING_NETWORK(R.string.b4h1_notif_waiting_network),
    RESUMING(R.string.b4h1_notif_resuming),
    STOPPING(R.string.rt_exec_stopping),
}
