package com.jarves.mh.boot

import java.io.File

/**
 * 0.2.5.1 (Guest 7 nov. 16:04, itel P55+: « je l’ai installé mais elle crash » — splash, then the app closes, every time,
 * after updating over 0.2.4; a fresh 0.2.5 opens on the test phones). No optional part of Outlaw may keep the app from
 * opening again:
 * - every launch leaves a mark ([LAUNCHING]) that only a launch which got going removes ([stable]: the screen stayed up
 *   [STABLE_AFTER_MS], or the person left the app normally);
 * - a launch that finds the previous mark still there counts a strike; one strike with a crash on record (or two in a
 *   row without) opens the recovery screen: the crash report to send, « mode sûr » (the optional parts stay off for this
 *   launch) or « réessayer normalement »;
 * - during the first seconds of a launch, a crash on a background thread is recorded and does not close the app
 *   ([com.jarves.mh.outlaw.devtools.CrashLog.Handler.spareBackgroundUntil]).
 * Plain files, never a throw: a broken boot folder is a normal launch.
 */
object BootGuard {
    const val DIR = "outlaw/boot"
    const val LAUNCHING = "launching"
    const val STRIKES = "strikes"
    const val STABLE_AFTER_MS = 8_000L
    /** Background-thread crashes are spared this long after the process starts. */
    const val SPARE_BACKGROUND_MS = 30_000L
    const val REPORT_MAX_CHARS = 6_000

    /** What this launch found. [report] is the previous launch's crash, when one was recorded. */
    data class Launch(val strikes: Int, val previousStart: Long?, val report: String?) {
        val recovery: Boolean get() = (strikes >= 1 && report != null) || strikes >= 2
    }

    /** True when the person chose « mode sûr » (or the app is on its way to the recovery screen). */
    @Volatile var safeMode: Boolean = false

    /** This process's launch, as [begin] read it (null until then, e.g. in a test without the Application). */
    @Volatile var current: Launch? = null

    /**
     * Called first thing in Application.onCreate. [crashReport] reads the newest crash recorded at or after a moment
     * (the crash folder, the system's exit record).
     */
    fun begin(dir: File, version: String?, now: Long, crashReport: (Long) -> String?): Launch {
        val launch = runCatching {
            dir.mkdirs()
            val mark = File(dir, LAUNCHING)
            val previousStart = if (mark.isFile) mark.readText().lineSequence().firstOrNull()?.trim()?.toLongOrNull() ?: 0L else null
            val strikes = if (previousStart != null) (readStrikes(dir) + 1).coerceAtMost(99) else 0
            File(dir, STRIKES).writeText(strikes.toString())
            mark.writeText("$now\n${version.orEmpty()}\n")
            val report = if (previousStart != null) runCatching { crashReport(previousStart) }.getOrNull()?.take(REPORT_MAX_CHARS) else null
            Launch(strikes, previousStart, report)
        }.getOrElse { Launch(0, null, null) }
        current = launch
        safeMode = launch.recovery
        return launch
    }

    /** This launch got going: the mark goes, the strikes go back to zero. Idempotent. */
    fun stable(dir: File) {
        runCatching {
            File(dir, LAUNCHING).delete()
            File(dir, STRIKES).takeIf { it.isFile }?.writeText("0")
        }
    }

    private fun readStrikes(dir: File): Int = runCatching { File(dir, STRIKES).readText().trim().toInt() }.getOrDefault(0).coerceAtLeast(0)
}
