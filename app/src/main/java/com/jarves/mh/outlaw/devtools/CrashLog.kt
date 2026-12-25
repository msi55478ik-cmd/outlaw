package com.jarves.mh.outlaw.devtools

import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * ARCH-H G16: a local crash log. When the process dies on an uncaught throwable, one small file is written under
 * `filesDir/outlaw/crash/` before the platform's own handler runs (which still shows the system dialog and kills the
 * process). The file keeps only the throwable classes and their stack frames — never a message (a provider's error
 * text can echo a prompt, an exception can carry a path or a key) and never a thread name. Nothing leaves the phone:
 * the one-tap bug report ([BugReporter]) is where the person chooses to share it.
 *
 * On API 30+ the previous process's ANRs are recorded the same way at the next start, from the system's exit
 * reasons (timestamp and reason only, no trace and no description text).
 */
object CrashLog {
    const val DIR = "outlaw/crash"
    const val KEEP = 5
    const val MAX_FRAMES = 64
    const val MAX_CAUSES = 8
    private const val ANR_PREF = "crashlog_last_anr"
    private val seq = java.util.concurrent.atomic.AtomicInteger()

    /** Classes + frames of [t] and its causes/suppressed; no message text anywhere. */
    fun format(t: Throwable, threadMain: Boolean, atMillis: Long, version: String?): String = buildString {
        appendLine("Outlaw crash ${utc(atMillis)} ${version ?: "?"} thread=${if (threadMain) "main" else "background"}")
        appendThrowable(this, t, "", HashSet(), 0)
    }

    private fun appendThrowable(sb: StringBuilder, t: Throwable, prefix: String, seen: MutableSet<Throwable>, depth: Int) {
        if (!seen.add(t)) { sb.appendLine("$prefix[cycle] ${t.javaClass.name}"); return }
        sb.appendLine(prefix + t.javaClass.name)
        val frames = t.stackTrace
        frames.take(MAX_FRAMES).forEach { sb.appendLine("\tat " + frame(it)) }
        if (frames.size > MAX_FRAMES) sb.appendLine("\t... ${frames.size - MAX_FRAMES} more")
        if (depth >= MAX_CAUSES) return
        t.suppressed.forEach { appendThrowable(sb, it, "Suppressed: ", seen, depth + 1) }
        t.cause?.let { appendThrowable(sb, it, "Caused by: ", seen, depth + 1) }
    }

    /** `Class.method(File:line)` built field by field (StackTraceElement.toString adds module/loader names on newer JVMs). */
    private fun frame(e: StackTraceElement): String {
        val where = when {
            e.isNativeMethod -> "Native Method"
            e.fileName == null -> "Unknown Source"
            e.lineNumber >= 0 -> "${e.fileName}:${e.lineNumber}"
            else -> e.fileName
        }
        return "${e.className}.${e.methodName}($where)"
    }

    /** Writes one crash file into [dir], keeping the newest [KEEP]. Never throws. */
    fun write(dir: File, text: String, atMillis: Long): File? = runCatching {
        dir.mkdirs()
        val f = File(dir, "crash-${utc(atMillis).replace(":", "-")}-${"%04d".format(Locale.ROOT, seq.incrementAndGet() % 10000)}.txt")
        f.writeText(text)
        prune(dir)
        f
    }.getOrNull()

    fun prune(dir: File) {
        recent(dir, Int.MAX_VALUE).drop(KEEP).forEach { it.delete() }
    }

    /** The newest crash files, newest first (the bug report reads these). */
    fun recent(dir: File, max: Int = 2): List<File> =
        dir.listFiles { x -> x.isFile && x.name.startsWith("crash-") }
            ?.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
            ?.take(max).orEmpty()

    /**
     * The process-wide handler. Installing twice (Robolectric re-creates the Application per test in one JVM) re-points
     * the existing handler instead of wrapping it again.
     */
    class Handler internal constructor(
        @Volatile var dir: File,
        @Volatile var version: String?,
        private val previous: Thread.UncaughtExceptionHandler?,
    ) : Thread.UncaughtExceptionHandler {
        /** Writes the crash file only (no delegation). */
        fun record(thread: Thread, t: Throwable): File? = runCatching {
            val now = System.currentTimeMillis()
            write(dir, format(t, thread === mainThread, now, version), now)
        }.getOrNull()

        /**
         * 0.2.5.1: until this moment (uptime-free wall clock, ms), a crash on a background thread is recorded and does not
         * close the app — an optional part starting with the app (a background engine, a sweep) never kills the launch.
         * The main thread always goes on to the previous handler.
         */
        @Volatile var spareBackgroundUntil: Long = 0L

        /** Background crashes spared since the app started (the recovery screen and the bug report read the files). */
        @Volatile var spared: Int = 0
            private set

        override fun uncaughtException(thread: Thread, t: Throwable) {
            try { record(thread, t) } catch (_: Throwable) { }
            if (thread !== mainThread && System.currentTimeMillis() < spareBackgroundUntil) {
                spared++
                return
            }
            previous?.uncaughtException(thread, t)
        }
    }

    @Volatile private var mainThread: Thread? = null

    fun install(dir: File, version: String?): Handler {
        synchronized(this) {
            if (mainThread == null) mainThread = runCatching { android.os.Looper.getMainLooper()?.thread }.getOrNull() ?: Thread.currentThread()
            val current = Thread.getDefaultUncaughtExceptionHandler()
            if (current is Handler) { current.dir = dir; current.version = version; return current }
            val h = Handler(dir, version, current)
            Thread.setDefaultUncaughtExceptionHandler(h)
            return h
        }
    }

    /**
     * 0.2.5.1: the newest crash recorded at or after [sinceMillis] — a crash file of ours, else (API 30+) the system's own
     * record of how the last process ended when it was a crash, a native crash or an ANR. Null when the previous launch
     * did not crash. Never throws.
     */
    fun reportSince(context: android.content.Context?, dir: File, sinceMillis: Long): String? = runCatching {
        val own = recent(dir, 1).firstOrNull { it.lastModified() >= sinceMillis - 1_000 }?.readText()
        own ?: if (context != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) exitSince30(context, sinceMillis) else null
    }.getOrNull()

    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.R)
    private fun exitSince30(context: android.content.Context, sinceMillis: Long): String? {
        val am = context.getSystemService(android.app.ActivityManager::class.java) ?: return null
        val e = am.getHistoricalProcessExitReasons(null, 0, 5).firstOrNull { it.timestamp >= sinceMillis - 1_000 } ?: return null
        val kind = when (e.reason) {
            android.app.ApplicationExitInfo.REASON_CRASH -> "crash"
            android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
            android.app.ApplicationExitInfo.REASON_ANR -> "ANR"
            android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "initialization failure"
            android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive resource use"
            android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
            else -> return null
        }
        val trace = if (e.reason == android.app.ApplicationExitInfo.REASON_ANR) {
            runCatching { e.traceInputStream?.bufferedReader()?.use { r -> r.readText().take(4_000) } }.getOrNull()
        } else null
        return "Outlaw $kind ${utc(e.timestamp)} (system record)\n" + (e.description?.let { "$it\n" } ?: "") +
            "pss=${e.pss}kB rss=${e.rss}kB\n" + (trace ?: "")
    }

    /** API 30+: records ANRs of earlier processes not recorded yet (timestamp + reason only). Never throws. */
    fun recordPastAnrs(context: android.content.Context, dir: File) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) runCatching { recordPastAnrs30(context, dir) }
    }

    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.R)
    private fun recordPastAnrs30(context: android.content.Context, dir: File) {
        val am = context.getSystemService(android.app.ActivityManager::class.java) ?: return
        val prefs = context.getSharedPreferences("outlaw_crashlog", android.content.Context.MODE_PRIVATE)
        val last = prefs.getLong(ANR_PREF, 0L)
        var newest = last
        am.getHistoricalProcessExitReasons(null, 0, 10)
            .filter { it.reason == android.app.ApplicationExitInfo.REASON_ANR && it.timestamp > last }
            .forEach {
                write(dir, "Outlaw ANR ${utc(it.timestamp)} (the app stopped responding; no trace kept)\n", it.timestamp)
                if (it.timestamp > newest) newest = it.timestamp
            }
        if (newest > last) prefs.edit().putLong(ANR_PREF, newest).apply()
    }

    /** ISO-8601 UTC to the second, e.g. 2026-10-21T04:24:12Z (java.time: API 26, minSdk 28). */
    private fun utc(ms: Long): String = Instant.ofEpochMilli(ms).truncatedTo(ChronoUnit.SECONDS).toString()
}
