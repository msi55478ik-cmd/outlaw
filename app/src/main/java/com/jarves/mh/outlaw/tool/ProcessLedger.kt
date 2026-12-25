package com.jarves.mh.outlaw.tool

import android.content.Context
import com.jarves.mh.runtime.RuntimeInstaller
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecOutput
import java.io.File
import java.util.concurrent.TimeUnit

/** Starts a long-lived process (a dev server, an MCP stdio server) whose merged output goes to [log]. */
fun interface ProcessLauncher {
    fun launch(argv: List<String>, cwd: ExecDir, env: Map<String, String>, log: File): Process
}

/** On the build box and in tests: a plain host process. */
class HostProcessLauncher(private val baseEnv: Map<String, String> = emptyMap()) : ProcessLauncher {
    override fun launch(argv: List<String>, cwd: ExecDir, env: Map<String, String>, log: File): Process {
        log.parentFile?.mkdirs()
        val pb = ProcessBuilder(argv).directory(cwd.host).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log))
        pb.environment().putAll(baseEnv + env)
        return pb.start()
    }
}

/** On the phone: the same PRoot spawn as every Linux command ([RuntimeInstaller.process]), output to its log file. */
class ProotProcessLauncher(private val context: Context, private val installer: RuntimeInstaller) : ProcessLauncher {
    override fun launch(argv: List<String>, cwd: ExecDir, env: Map<String, String>, log: File): Process {
        val rt = installer.installedRuntime()
        log.parentFile?.mkdirs()
        return installer.process(rt.proot, rt.rootfs, cwd.host, env, argv, guestWorkspacePath = cwd.guest, outputFile = log)
    }

    /** Where background logs live on the phone. */
    fun logDir(): File = File(context.cacheDir, "outlaw-processes").apply { mkdirs() }
}

/**
 * Background processes the agent started (HARNESS_ALL 57; scope 22 « Compte des compresses »): each is listed with its
 * command, age and state, its log is readable live by the agent (process_output), and it can be stopped one by one or
 * all at once (« Tout ranger », [stopAll]) when the run ends. Logs are capped files in [logDir].
 */
class ProcessLedger(
    private val launcher: ProcessLauncher,
    private val logDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
    val maxPerRun: Int = 6,
    private val logCapBytes: Long = ExecOutput.DISK_CAP_BYTES,
    private val capPollMs: Long = 500,
) {
    data class Entry(
        val id: Int,
        val runId: String,
        val command: String,
        val startedAt: Long,
        val log: File,
        internal val process: Process,
    ) {
        val alive: Boolean get() = process.isAlive
        val exitCode: Int? get() = if (process.isAlive) null else runCatching { process.exitValue() }.getOrNull()

        /** C1: stopped by the ledger because its log passed the cap (« sortie trop longue »). */
        @Volatile
        var outputTooLong: Boolean = false
            internal set

        /** C1: the watcher has stopped the tree and brought the log back to the cap (tests wait on it). */
        @Volatile
        var capEnforced: Boolean = false
            internal set
    }

    private val entries = LinkedHashMap<Int, Entry>()
    private var nextId = 1

    @Synchronized
    fun start(runId: String, command: String, cwd: ExecDir, env: Map<String, String>): Result<Entry> = runCatching {
        val live = entries.values.count { it.runId == runId && it.alive }
        if (live >= maxPerRun) throw IllegalStateException("already $live background processes in this run; stop one first (process_stop)")
        logDir.mkdirs()
        val id = nextId++
        val log = File(logDir, "proc-$id-${clock()}.log")
        val process = launcher.launch(listOf("sh", "-c", command), cwd, env, log)
        Entry(id, runId, command, clock(), log, process).also { entries[id] = it; watchCap(it) }
    }

    /**
     * C1: a background process writes its log itself (PRoot opens it O_TRUNC, so it cannot be rotated): past
     * [logCapBytes] the process tree is stopped and the entry says « output too long ». One daemon thread per entry,
     * ending with the process.
     */
    private fun watchCap(e: Entry) {
        Thread({
            while (e.process.isAlive) {
                if (ExecOutput.overCap(e.log, logCapBytes)) {
                    e.outputTooLong = true // first, so a dead entry always reads « output too long » (code critic r2 N-S4)
                    // Code critic r3 N2: killed again until it is gone, so the log is only cut (and capEnforced set) once
                    // the process no longer writes. Its descendants are killed with it but not awaited (stated, r3 N2).
                    while (e.process.isAlive) {
                        runCatching { ProcessTree.kill(e.process) }
                        runCatching { e.process.waitFor(capPollMs, TimeUnit.MILLISECONDS) }
                    }
                    // Code critic r1 S6: the cap is polled, so a fast writer overshoots by write rate × (poll + kill).
                    // Once the tree is gone the log goes back to the cap (its head: how the output began).
                    if (!e.process.isAlive && e.log.isFile) {
                        runCatching { java.io.RandomAccessFile(e.log, "rw").use { if (it.length() > logCapBytes) it.setLength(logCapBytes) } }
                    }
                    e.capEnforced = true
                    break
                }
                runCatching { e.process.waitFor(capPollMs, TimeUnit.MILLISECONDS) }
            }
        }, "outlaw-proc-cap-${e.id}").apply { isDaemon = true }.start()
    }

    private var nextForeground = 0

    /** IDEAS-1b (2): a log file for a foreground command that may later move to the background. */
    @Synchronized
    fun newLog(): File {
        logDir.mkdirs()
        // Created at once (IDEAS-1c): a command moved before its first output must still have a readable log for process_output.
        return File(logDir, "fg-${clock()}-${nextForeground++}.log").apply { runCatching { createNewFile() } }
    }

    /**
     * IDEAS-1b (2) « Passer en arrière-plan »: adopts a foreground command that is still running (its output already goes
     * to [log]). Not counted against [maxPerRun]: the person moved it, it was not a new start.
     */
    @Synchronized
    fun adopt(runId: String, command: String, log: File, process: Process): Entry {
        val id = nextId++
        return Entry(id, runId, command, clock(), log, process).also { entries[id] = it }
    }

    @Synchronized
    fun list(runId: String? = null): List<Entry> = entries.values.filter { runId == null || it.runId == runId }

    @Synchronized
    fun get(id: Int): Entry? = entries[id]

    /** The last [lines] lines of the process's output (clipped), plus its state. */
    fun output(id: Int, lines: Int = 80): String? {
        val e = get(id) ?: return null
        val text = readTail(e.log, 256 * 1024)
        return OutputClip.clip(OutputClip.tailLines(text, lines.coerceIn(1, 400)), 16_000)
    }

    /** Stops one process (TERM, then KILL after 2 s). True when it is no longer running. */
    fun stop(id: Int): Boolean {
        val e = get(id) ?: return false
        if (!e.process.isAlive) return true
        if (e.process is DetachedCommandProcess) e.process.destroy() else ProcessTree.kill(e.process)
        return !e.process.isAlive
    }

    /** « Tout ranger »: stops every live process of [runId] (null = all), returns how many were stopped. */
    fun stopAll(runId: String? = null): Int = list(runId).filter { it.alive }.count { stop(it.id) }

    /** Forgets finished entries and deletes their logs. */
    @Synchronized
    fun prune() {
        val dead = entries.values.filter { !it.alive }
        dead.forEach { it.log.delete(); entries.remove(it.id) }
    }

    fun describe(e: Entry): String {
        val age = ((clock() - e.startedAt) / 1000).coerceAtLeast(0)
        val state = when {
            e.outputTooLong -> "stopped: output too long (log over ${logCapBytes / (1024 * 1024)} MB)"
            else -> e.exitCode?.let { "exited $it" } ?: "running"
        }
        return "#${e.id} [$state, ${age}s] ${e.command.take(160)}"
    }

    companion object {
        /**
         * v23-int: the cap watcher may cut the log (setLength) while it is read, and a pruned log may vanish: the length is
         * read on the open file and a short read ends the tail (what is there), never an EOFException.
         */
        fun readTail(file: File, maxBytes: Int): String {
            if (!file.isFile) return ""
            val opened = try { java.io.RandomAccessFile(file, "r") } catch (_: java.io.IOException) { return "" }
            opened.use { raf ->
                val len = raf.length()
                val from = (len - maxBytes).coerceAtLeast(0)
                raf.seek(from)
                val bytes = ByteArray((len - from).toInt())
                var n = 0
                while (n < bytes.size) {
                    val r = raf.read(bytes, n, bytes.size - n)
                    if (r < 0) break
                    n += r
                }
                return String(bytes, 0, n)
            }
        }
    }
}

/**
 * Kills a process AND its descendants (a `sh -c` wrapper's children, PRoot's tracees): TERM to the tree, 2 s grace,
 * then KILL. Descendants are found in /proc (same uid on the phone and on the build box); the pid comes from the
 * JDK/Android process object by reflection, since Android's Process has no public pid().
 */
object ProcessTree {
    fun pidOf(p: Process): Long? {
        // JDK 9+: the PUBLIC java.lang.Process.pid(). Looked up on Process itself, never on p.javaClass: the JDK's
        // ProcessImpl is package-private, so invoking its override throws IllegalAccessException, and its private `pid`
        // field is closed by the module system — the old lookup returned null on the JVM, the tree was never found and
        // a `sh -c "…; sleep 30"` child outlived its stopped parent (H1b2, IH's ShellGitTest orphan).
        runCatching { return (Process::class.java.getMethod("pid").invoke(p) as Number).toLong() }
        // Android: no Process.pid(); its UNIXProcess/ProcessImpl keeps an accessible `pid` field.
        return runCatching {
            val f = p.javaClass.getDeclaredField("pid")
            f.isAccessible = true
            (f.get(p) as Number).toLong()
        }.getOrNull()
    }

    fun descendants(pid: Long): List<Long> {
        val parentOf = HashMap<Long, Long>()
        File("/proc").listFiles()?.forEach { d ->
            val child = d.name.toLongOrNull() ?: return@forEach
            val stat = runCatching { File(d, "stat").readText() }.getOrNull() ?: return@forEach
            // Field 4 (ppid) comes after the ")" that closes the command name.
            val ppid = stat.substringAfterLast(')').trim().split(' ').getOrNull(1)?.toLongOrNull() ?: return@forEach
            parentOf[child] = ppid
        }
        val out = ArrayList<Long>()
        var frontier = listOf(pid)
        while (frontier.isNotEmpty()) {
            val next = parentOf.filter { it.value in frontier }.keys.toList()
            out += next
            frontier = next
        }
        return out
    }

    fun kill(p: Process, graceMs: Long = 2_000) {
        val pid = pidOf(p)
        val tree = pid?.let { descendants(it) }.orEmpty()
        // IDEAS-1d: the parent FIRST and in the same signal call as its tree. Children first let a `sh -c "a; sleep 30; b"`
        // see its child die and run `b` before its own TERM arrived (ShellDetachTest: « fin » printed after a stop).
        signal("TERM", listOfNotNull(pid) + tree)
        p.destroy()
        if (!p.waitFor(graceMs, TimeUnit.MILLISECONDS)) p.destroyForcibly()
        val left = tree.filter { File("/proc/$it").exists() }
        if (left.isNotEmpty()) signal("KILL", left)
        p.waitFor(graceMs, TimeUnit.MILLISECONDS)
    }

    private fun signal(sig: String, pids: List<Long>) {
        if (pids.isEmpty()) return
        runCatching {
            val k = Runtime.getRuntime().exec((listOf("kill", "-$sig") + pids.map { it.toString() }).toTypedArray())
            k.waitFor(2, TimeUnit.SECONDS)
        }
    }
}
