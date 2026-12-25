package com.jarves.mh

import android.app.Application
import com.jarves.mh.outlaw.run.RunHostImpl
import com.jarves.mh.outlaw.run.RunService
import com.jarves.mh.outlaw.run.RunTexts
import com.jarves.mh.outlaw.run.Autonomy
import com.jarves.mh.outlaw.run.DeviceMonitor
import com.jarves.mh.outlaw.run.EnvSnapshot
import com.jarves.mh.outlaw.run.OfflineQueue
import com.jarves.mh.outlaw.run.ResumePolicy
import com.jarves.mh.outlaw.run.ScheduleAlarm
import com.jarves.mh.outlaw.run.MailTrigger
import com.jarves.mh.outlaw.run.ScheduleReceiver
import com.jarves.mh.outlaw.run.ScheduleWiring
import com.jarves.mh.outlaw.run.Schedules

/**
 * H6a (NATIVE_HARNESS §11): the process's RunHost is created here, before any activity or service, so runs belong to
 * the application — not to an activity or a view model. On a process start after a kill, the journal is read at once:
 * unfinished runs are recovered ([RunHostImpl.loadOnStart]; RUNNING → resume, PARKED → ask again, QUEUED stays),
 * and the foreground [RunService] comes back while anything is live.
 */
class OutlawApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // beta2.1 (Guest 15:33Z): a crash thrown from the glass code (Backdrop lens, Haze blur, a RuntimeShader) marks
        // « Complet indisponible » for this build before the process dies, whenever it happens — the next launch is Allégé
        // with the note, never the same crash again. Installed first, so the crash log below wraps it: the crash is
        // recorded, then marked here, then handed to the system handler.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        val glassDir = filesDir
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { if (com.jarves.mh.ui.glass.GlassCompletFlag.isGlassCrash(error)) com.jarves.mh.ui.glass.GlassCompletFlag.mark(glassDir, BuildConfig.VERSION_CODE, error) }
            previous?.uncaughtException(thread, error)
        }
        // ARCH-H G16: a local crash log (classes and frames only, no message), before anything else can throw.
        val crashDir = java.io.File(filesDir, com.jarves.mh.outlaw.devtools.CrashLog.DIR)
        val crashHandler = com.jarves.mh.outlaw.devtools.CrashLog.install(crashDir, runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull())
        // 0.2.5.1: no optional part may close the app while it opens (crash on a background thread = recorded, spared),
        // and a launch after one that crashed opens the recovery screen (report, « mode sûr »).
        val startedAt = System.currentTimeMillis()
        crashHandler.spareBackgroundUntil = startedAt + com.jarves.mh.boot.BootGuard.SPARE_BACKGROUND_MS
        com.jarves.mh.boot.BootGuard.begin(java.io.File(filesDir, com.jarves.mh.boot.BootGuard.DIR), crashHandler.version, startedAt) { since ->
            com.jarves.mh.outlaw.devtools.CrashLog.reportSince(this, crashDir, since)
        }
        val safe = com.jarves.mh.boot.BootGuard.safeMode
        Thread({ com.jarves.mh.outlaw.devtools.CrashLog.recordPastAnrs(this, crashDir) }, "outlaw-anr-log").apply { isDaemon = true }.start()
        // F4: a Godot start's quiet window records its pauses; one left by a process killed inside it is resumed here.
        com.jarves.mh.runtime.GuestQuiet.recordFile = java.io.File(filesDir, "outlaw/guest-quiet-paused")
        // 4.6: Salons is no longer part of the app; what beta 4.5 installed for it is removed once, in the background.
        com.jarves.mh.boot.BootSafe.step("legacy-salons", ::bootStepFailed) { com.jarves.mh.runtime.LegacySalonsCleanup.runOnce(this) }
        Thread({ runCatching { com.jarves.mh.runtime.GuestQuiet.resumeLeftovers() } }, "outlaw-quiet-sweep").apply { isDaemon = true }.start()
        // 0.2.0 AD2: once a day, each agent's Mémoire loses its duplicates (shown on its Mémoire tab).
        if (!safe) Thread({ runCatching { com.jarves.mh.ui.myagents.MemoryTidyRunner.runIfDue(this) } }, "outlaw-memory-tidy").apply { isDaemon = true }.start()
        // 0.2.5 items 7–8 (« Garder MausBot actif », Herdr): they come back with the app, but only once its first screen is
        // up — MainActivity calls [startOptionalServices] after the first frame (0.2.5.1: never during the launch itself).
        com.jarves.mh.runtime.NetworkHygiene.apply()
        val host = RunHostImpl.install(this)
        // SHOULD 4 (RV-H6a): the run details the notification and the run card show, in the person's language.
        host.texts = RunTexts(
            resumingAfterRestart = getString(R.string.run_detail_resuming),
            interruptedByRestart = getString(R.string.run_detail_interrupted_by_restart),
            engineUnavailable = getString(R.string.run_detail_engine_unavailable),
            engineBusy = getString(R.string.f5_run_engine_busy),
            resumeImpossible = getString(R.string.run_detail_resume_impossible),
            cancelled = getString(R.string.run_detail_cancelled),
            stopped = getString(R.string.run_detail_stopped),
            interrupted = getString(R.string.run_detail_interrupted),
            parkRefused = getString(R.string.run_detail_park_refused),
            queued = getString(R.string.run_detail_queued),
            waitPrevious = getString(R.string.run_wait_previous),
            waitNetwork = getString(R.string.run_wait_network),
            waitWifi = getString(R.string.run_wait_wifi),
            waitCharging = getString(R.string.run_wait_charging),
            waitBattery = getString(R.string.run_wait_battery),
            waitThermal = getString(R.string.run_wait_thermal),
            previousFailed = getString(R.string.run_detail_previous_failed),
            waitingNetwork = getString(R.string.run_detail_waiting_network),
            pausedNetwork = getString(R.string.run_detail_paused_network),
            emergencyStop = getString(R.string.run_detail_emergency_stop),
            undelivered = getString(R.string.run_detail_undelivered),
        )
        com.jarves.mh.boot.BootSafe.step("autonomy", ::bootStepFailed) { installAutonomy(host) }
        RunService.bind(this, host)
        // A chat turn that was live when the process died resumes in its own chat, even with no activity on screen.
        host.onChatRecoveries = { app ->
            android.os.Handler(mainLooper).post { com.jarves.mh.ui.AppViewModels.mainInBackground(app) }
        }
        // 0.2.5.1: never fatal at launch (a failure is recorded, the app opens).
        com.jarves.mh.boot.BootSafe.step("run-recovery", ::bootStepFailed) { host.recoverOnProcessStart(this) }
        // IDEAS-3 (RV-IDEAS2 MUST-1): scheduled-run recovery awaits the journal rebuilt just above (it does not rely on this
        // order), re-runs once what a previous process lost, follows the host's statuses, then fires the missed slots.
        com.jarves.mh.boot.BootSafe.step("schedule-recovery", ::bootStepFailed) {
            Autonomy.schedules?.let { s ->
                ScheduleWiring.startRecovery(
                    host.scope, host::awaitJournalLoaded, s, { id -> host.status(id)?.state }, host.runs,
                    restartEnd = { ScheduleWiring.isRestartEnd(it, host.texts) },
                ) { ScheduleReceiver.onFired(this) }
            }
        }
    }

    /**
     * 0.2.5 items 7–8, moved off the launch in 0.2.5.1: « Garder MausBot actif » and Herdr come back with the app once its
     * first screen is up (MainActivity, after the first frame), on a background thread, each on its own, never in « mode
     * sûr », and a failure is only recorded. Idempotent per process.
     */
    fun startOptionalServices() {
        if (com.jarves.mh.boot.BootGuard.safeMode || !optionalStarted.compareAndSet(false, true)) return
        Thread({
            com.jarves.mh.boot.BootSafe.step("mausbot-background", ::bootStepFailed) {
                if (com.jarves.mh.ui.engines.MausBotPrefs.enabled(this) && com.jarves.mh.ui.engines.MausBotPrefs.background(this) &&
                    com.jarves.mh.runtime.mausbot.MausBotInstaller(this, com.jarves.mh.runtime.RuntimeInstaller(this)).isInstalled()
                ) com.jarves.mh.ui.engines.MausBotController.start(this)
            }
            com.jarves.mh.boot.BootSafe.step("herdr", ::bootStepFailed) {
                if (com.jarves.mh.runtime.herdr.HerdrPrefs.on(this) &&
                    com.jarves.mh.runtime.herdr.HerdrInstaller(this, com.jarves.mh.runtime.RuntimeInstaller(this)).isInstalled()
                ) com.jarves.mh.runtime.herdr.HerdrRuntime.start(this)
            }
        }, "outlaw-optional-start").apply { isDaemon = true }.start()
    }

    private val optionalStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    /** A boot step that failed: written to the crash folder (the bug report reads it), the launch goes on. */
    private fun bootStepFailed(step: String, t: Throwable) {
        val now = System.currentTimeMillis()
        com.jarves.mh.outlaw.devtools.CrashLog.write(
            java.io.File(filesDir, com.jarves.mh.outlaw.devtools.CrashLog.DIR),
            "Outlaw boot step « $step » failed (the app went on)\n" + com.jarves.mh.outlaw.devtools.CrashLog.format(t, false, now, null),
            now,
        )
    }

    /**
     * H6b (R2): the task queue's conditions, « Mode Sobre », the 4G resume, the offline queue, the env snapshots and the
     * schedules, read from the phone ([DeviceMonitor]) and wired into the host.
     */
    private fun installAutonomy(host: RunHostImpl) {
        Autonomy.env = EnvSnapshot(java.io.File(filesDir, "outlaw/envsnap"))
        val offline = OfflineQueue.forApp(filesDir)
        Autonomy.offline = offline
        host.offlineQueue = offline
        host.admission = Autonomy.queue::admit
        host.resumePolicy = ResumePolicy(weather = Autonomy.weather)
        host.online = { Autonomy.conditions.value.online }
        var wasOnline = true
        Autonomy.addListener { c ->
            val back = c.online && !wasOnline
            wasOnline = c.online
            if (back) host.onNetworkChanged(true) else host.pump()
        }
        // IDEAS-1b (1): the person's « Compacter au repos » choice, read once here and written by Réglages.
        com.jarves.mh.outlaw.context.IdleCompactionSettings.enabled = runCatching { com.jarves.mh.data.AppPreferences(this).idleCompaction }.getOrDefault(true)
        // IDEAS-1b (4): a schedule whose project was deleted turns off instead of running; run statuses fill its history.
        val schedulePrefs = com.jarves.mh.data.AppPreferences(this)
        val schedules = Schedules.forApp(
            filesDir,
            submit = host::submit,
            projectMode = { id -> Autonomy.projectMode(id) },
            arm = { at, open -> ScheduleAlarm.arm(this, at, keepBoot = open) },
            projectExists = { id -> ScheduleWiring.projectExists(id) { schedulePrefs.loadProjects().map { it.id } } },
            // SEC12 (IDEAS-1 RV SHOULD-5): the host cuts a scheduled run at its cap + grace, even mid tool call or approval wait.
            cancelRun = { id -> host.cancel(id) },
            watchdog = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
            // v21 (hf2 critic S4): an agent routine's brief is composed when it fires, with the agent's memory of that moment.
            agentPrompt = { id, instruction -> ScheduleWiring.agentPrompt(java.io.File(filesDir, "outlaw-agents"), id, instruction) },
            agentArchived = { id -> ScheduleWiring.agentArchived(java.io.File(filesDir, "outlaw-agents"), id) },
            // F5 S7 (root decision 2026-10-27): the routine runs on its agent's own engine and model; « Par défaut » = the
            // engine chosen in Outlaw now. A CLI engine's run waits in the host's queue while that engine runs a chat.
            agentEngine = { id -> ScheduleWiring.agentEngine(java.io.File(filesDir, "outlaw-agents"), id) },
            defaultEngine = { com.jarves.mh.ui.VmRunHost.defaultRoutineEngine(schedulePrefs.agentKind) },
        )
        // 0.2.0 AA1: the person's « Règles » apply to every run (deny rules merged into each project's rules).
        runCatching { com.jarves.mh.outlaw.tool.HumanRules.install(this) }
        // 0.2.0 X3: a « nouveau mail qui correspond à… » routine reads the connected mailbox when it wakes.
        schedules.mailCheck = { words, after, since -> MailTrigger.check(this, words, after, since) }
        Autonomy.schedules = schedules
        // F7 « Cerveau »: every agent turn (chat, delegation, routine) reads its pack and Vécu from here.
        com.jarves.mh.outlaw.brain.AgentBrain.install(this)
        ScheduleReceiver.onFired = { app -> android.os.Handler(mainLooper).post { com.jarves.mh.ui.AppViewModels.mainInBackground(app) } }
        // 0.2.7 item 3: a room automation's webhook runs even with the app closed (same background view model).
        com.jarves.mh.outlaw.agents.BuzzHooks.background = { app, token ->
            android.os.Handler(mainLooper).post {
                runCatching { com.jarves.mh.ui.myagents.fireRoomHook(com.jarves.mh.ui.AppViewModels.mainInBackground(app), app.filesDir, token) }
            }
        }
        runCatching { DeviceMonitor(this).start() }
    }
}
