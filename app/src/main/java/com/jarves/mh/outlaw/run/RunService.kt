package com.jarves.mh.outlaw.run

import android.app.Service
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.jarves.mh.mission.MissionProgress
import com.jarves.mh.runtime.RuntimeExecutionService
import com.jarves.mh.runtime.RuntimeTaskController
import kotlinx.coroutines.launch

/**
 * The RunHost's foreground service (H6a, NATIVE_HARNESS §11). There is ONE run service in the app: the manifest's
 * [RuntimeExecutionService] (the five CLI bridges already drive it, and one ongoing notification, id 41, must not be
 * fought over by two services). This object is its RunHost half:
 * - [RunHostImpl] tells it when anything is live or queued ([bind]); it then starts the service in the foreground and
 *   the service answers START_STICKY ([startMode]) until the host is idle — so Android restarts it after killing the
 *   process, and the Application's recovery resumes the runs;
 * - swiping the app out of Recents keeps the runs going ([keepOnTaskRemoved]; `stopWithTask="false"`);
 * - the ongoing notification shows « Étape N · durée » of the live run (lane N's MissionProgress line) with « Arrêter »,
 *   which stops every live run ([stopAll]); a wake lock is held while the host is live.
 * Android 14+: the service is declared `foregroundServiceType="specialUse"` and starts foreground with that type.
 */
object RunService {
    const val ACTION_HOST = "com.jarves.mh.RUN_HOST"
    const val ACTION_HOST_IDLE = "com.jarves.mh.RUN_HOST_IDLE"

    /** True while the host has a live or queued run (the service stays sticky and foreground). */
    @Volatile var hostLive: Boolean = false
        private set

    /** Starts the service (foreground when [foreground]); tests replace it. Throws when the platform refuses. */
    @Volatile internal var starter: (Context, Intent, Boolean) -> Unit = { context, intent, foreground ->
        if (foreground) ContextCompat.startForegroundService(context, intent) else context.startService(intent)
    }

    fun bind(context: Context, host: RunHostImpl) {
        val app = context.applicationContext
        host.onLiveChanged = { live -> onLive(app, live) }
        if (host.hasLiveWork) onLive(app, true)
    }

    @Synchronized
    fun onLive(context: Context, live: Boolean) {
        if (live == hostLive) return
        hostLive = live
        val intent = Intent(context, RuntimeExecutionService::class.java).setAction(if (live) ACTION_HOST else ACTION_HOST_IDLE)
        // SHOULD 5 (RV-H6a): a refused start (Android 12+ ForegroundServiceStartNotAllowedException from the background)
        // must not leave hostLive true with no service — the next onLive(true) tries again.
        runCatching { starter(context, intent, live) }.onFailure { if (live) hostLive = false }
    }

    /** START_STICKY while the host is live (Android re-creates the service after a kill), else START_NOT_STICKY. */
    fun startMode(): Int = if (hostLive) Service.START_STICKY else Service.START_NOT_STICKY

    /** A sticky re-creation (null intent): keep going only when the restarted host recovered live work. */
    fun keepAfterRestart(): Boolean {
        val host = RunHostImpl.peek() ?: return false
        hostLive = host.hasLiveWork
        return hostLive
    }

    /** The app was swiped out of Recents: the runs go on (the service stays) while the host or a CLI turn is live. */
    fun keepOnTaskRemoved(cliTurnRunning: Boolean): Boolean = hostLive || cliTurnRunning

    /** « Arrêter » on the notification: the chat turn stops through its chat, every submitted run through the host. */
    fun stopAll() {
        RuntimeTaskController.requestStop()
        val host = RunHostImpl.peek() ?: return
        // H6b emergency stop: every run, the queue, the network waits and the processes the runs started.
        host.scope.launch { host.stopAll() }
    }

    /**
     * The counter of a host-submitted run (the native engine's runs): lane N's ticker publishes the chat turns', so this
     * only fills [MissionProgress] when no chat turn holds it. Returns what it published.
     */
    fun publishProgress(now: Long = System.currentTimeMillis()): MissionProgress.Live? {
        val host = RunHostImpl.peek() ?: return null
        val run = host.liveRuns().filter { host.trackedRun(it.spec.chatId) != it.spec.runId }.maxByOrNull { host.startedAtMillis(it.spec.runId) ?: 0L }
            ?: return null
        val current = MissionProgress.live
        if (current != null && current.missionId != run.spec.chatId) return null
        val live = MissionProgress.Live(
            missionId = run.spec.chatId,
            step = run.step.coerceAtLeast(1),
            stepCount = null,
            verb = run.detail.takeIf(String::isNotBlank),
            startedAt = host.startedAtMillis(run.spec.runId) ?: now,
        )
        MissionProgress.update(live)
        return live
    }

    internal fun resetForTest() {
        hostLive = false
        starter = { context, intent, foreground ->
            runCatching { if (foreground) ContextCompat.startForegroundService(context, intent) else context.startService(intent) }
        }
    }
}
