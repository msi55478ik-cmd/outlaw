package com.jarves.mh.runtime

import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock as locked
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * F4 (critic R8b SHOULD 1, the Godot start-up race): a short window in which nothing but one chosen start can change
 * the files Outlaw just checked. Under one PRoot uid no file check can make bytes immutable, so the window stops the
 * writers instead:
 * - the processes this app started that can write into the checked project are paused for the window (steer: an engine
 *   mid-turn in another project, or an MCP bridge there, keeps running). A PRoot instance is paused when its command
 *   line binds the project (or a folder holding it), or when one of its processes has its working folder or an open file
 *   inside it; a host process (not under PRoot) is always paused, it can reach any app file. Untraced processes, the
 *   PRoot tracers among them, get SIGSTOP. A process PRoot traces is held by its paused tracer
 *   at its next system call: every guest system call goes through PRoot (PROOT_NO_SECCOMP=1 in
 *   [RuntimeInstaller.process]), so it can neither write, rename nor fork until the window ends. Each pause is read
 *   back from /proc (state T) before the window counts as quiet;
 * - a new PRoot start ([NativeSpawnProcess.start]) waits for the end of the window, except the one start the holder
 *   allows;
 * - Outlaw's own file writes ([com.jarves.mh.outlaw.tool.fs.writeAtomically], the file server's move) wait too, and the
 *   window opens only once the writes already under way have finished.
 * Known limits, stated: a guest process that already holds a writable shared memory map of a file could still change it
 *   through memory while its tracer is paused (no system call is involved); a guest in ANOTHER project (not paused) that
 *   deliberately reaches the project through another process's /proc/<pid>/cwd link after the window opened is not
 *   stopped (the pin re-read after the start still catches a change left in place). No tool Outlaw ships does either.
 * Every pause is recorded ([recordFile]) until it is resumed, so a pause left by an app killed inside the window is
 *   resumed at the next start ([resumeLeftovers]).
 * The window always ends: when its holder finishes, or at its deadline (a watchdog resumes everything and marks the
 * window broken, so the holder does not trust it).
 */
object GuestQuiet {
    class Window internal constructor(val deadline: Long, internal val scope: File? = null) {
        /** Set when the holder ends; the watchdog then stands down. */
        @Volatile internal var done = false

        internal val openedAt = System.currentTimeMillis()
        @Volatile internal var brokenBy: String? = null
        internal val paused = mutableListOf<Int>()
        /** Null while the window held from start to now; otherwise why it cannot be trusted. */
        val broken: String? get() = brokenBy ?: if (System.currentTimeMillis() > deadline) "the window ran past its deadline" else null
        val intact: Boolean get() = broken == null
    }

    private class Held(val window: Window, val allowSpawn: (List<String>) -> Boolean)

    private val gate = ReentrantLock()
    private val changed = gate.newCondition()
    @Volatile private var held: Held? = null
    /** Outlaw's own writes under way, each with the files it changes (empty = not said, so it concerns every window). */
    private class Write(val targets: List<File>)
    private val writes = ArrayList<Write>()
    private val holders = Mutex()

    // Seams for tests on the build box: the real /proc and the real `kill`.
    @Volatile internal var procRoot: File = File("/proc")
    @Volatile internal var signal: (String, List<Int>) -> Unit = { sig, pids -> if (!sendInApp(sig, pids)) killCommand(sig, pids) }

    /**
     * Critic F4 R2 S-2 / R3 NS-2: the signal sent from the app's own process with [android.system.Os.kill] (no `kill`
     * fork that can fail under memory pressure), which reports each failure: a pid already gone is fine, any other
     * failure goes to `kill` for that pid. False when this runtime has no such call (a JVM test): `kill` is used then.
     */
    private fun sendInApp(sig: String, pids: List<Int>): Boolean {
        val n = try {
            when (sig) {
                "STOP" -> android.system.OsConstants.SIGSTOP
                "CONT" -> android.system.OsConstants.SIGCONT
                "TERM" -> android.system.OsConstants.SIGTERM
                "KILL" -> android.system.OsConstants.SIGKILL
                else -> return false
            }
        } catch (_: RuntimeException) {
            return false
        }
        val failed = ArrayList<Int>()
        for ((i, pid) in pids.withIndex()) {
            try {
                android.system.Os.kill(pid, n)
            } catch (e: android.system.ErrnoException) {
                if (e.errno != android.system.OsConstants.ESRCH) failed += pid
            } catch (_: RuntimeException) {
                if (i == 0) return false   // no Os here (JVM stub): everything goes through `kill`
                failed += pid
            }
        }
        if (failed.isNotEmpty()) runCatching { killCommand(sig, failed) }
        return true
    }

    @Volatile internal var writeDrainMs: Long = 5_000

    /** Where pauses are recorded until resumed (the app sets it at start; null = not recorded). */
    @Volatile var recordFile: File? = null

    /** How long the last window held its processes paused, in ms (logs and the measurement test). */
    @Volatile var lastWindowMs: Long = -1
        private set

    /** True while a window is held (for tests and logs). */
    fun isHeld(): Boolean = held != null

    /**
     * Runs [block] inside a quiet window of at most [maxMs]. [allowSpawn] names the one PRoot start the holder makes inside
     * it. [scope] is the folder being checked: only the processes that can write into it are paused (null = all). [block] reads [Window.intact] after its last check: false means some writer may have run.
     */
    suspend fun <T> hold(maxMs: Long, allowSpawn: (List<String>) -> Boolean, scope: File? = null, block: suspend (Window) -> T): T = holders.withLock {
        val window = Window(System.currentTimeMillis() + maxMs, scope?.let { runCatching { it.canonicalFile }.getOrDefault(it.absoluteFile) })
        // Critic F4 M2: the watchdog runs before anything is paused, and the pause happens inside the try under
        // NonCancellable, so a holder cancelled (or failing) while pausing still resumes everything in the finally.
        val watchdog = Thread({
            // Never interrupted (critic F4 R2 S-1): an interrupt landing while it resumes could cut the resume short.
            var fired = false
            while (!window.done && !fired) {
                val left = window.deadline - System.currentTimeMillis()
                if (left <= 0) fired = true else java.util.concurrent.locks.LockSupport.parkNanos(left * 1_000_000)
            }
            if (fired && !window.done) {
                window.brokenBy = window.brokenBy ?: "the window ran past its deadline"
                close(window)
            }
        }, "outlaw-guest-quiet").apply { isDaemon = true; start() }
        try {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { open(window, allowSpawn) }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            block(window)
        } finally {
            window.done = true
            java.util.concurrent.locks.LockSupport.unpark(watchdog)
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                // Critic F4 R2 S-1: a watchdog already resuming finishes before the next window can open, so its late
                // CONT never lands inside that window.
                watchdog.join()
                close(window)
            }
        }
    }

    private fun open(window: Window, allowSpawn: (List<String>) -> Boolean) {
        // Critic F4 R2 N-3: a window whose deadline passed before it opened pauses nothing and is not trusted.
        if (System.currentTimeMillis() >= window.deadline) { window.brokenBy = window.brokenBy ?: "the window ran past its deadline"; return }
        gate.locked {
            held = Held(window, allowSpawn)
            val until = System.currentTimeMillis() + writeDrainMs
            while (writes.any { touches(window.scope, it.targets) }) {
                val left = until - System.currentTimeMillis()
                if (left <= 0) { window.brokenBy = "an Outlaw file write did not finish"; break }
                changed.await(left, TimeUnit.MILLISECONDS)
            }
        }
        pauseDescendants(window)
    }

    private fun close(window: Window) {
        val toResume: List<Int>
        gate.locked {
            if (held?.window !== window) return
            toResume = window.paused.toList()
            window.paused.clear()
            held = null
            lastWindowMs = System.currentTimeMillis() - window.openedAt
            changed.signalAll()
        }
        // Critic F4 M2: only this window's lines leave the record, and only once they are resumed; a leftover from an
        // app killed earlier (not yet swept by resumeLeftovers) stays for the next start.
        resumeConfirmed(toResume)
    }

    /**
     * Critic F4 R2 S-2: CONT, then read each pid back; a pid still stopped is sent CONT again (a few tries). Only the
     * pids seen running (or gone) leave the record; one that stays stopped keeps its line for the next start's sweep.
     */
    private fun resumeConfirmed(pids: List<Int>) {
        if (pids.isEmpty()) return
        val starts = pids.associateWith { readRow(it)?.start }
        var pending = pids
        for (i in 1..RESUME_TRIES) {
            runCatching { signal("CONT", pending) }
            pending = pending.filter { readRow(it)?.state in STOPPED }
            if (pending.isEmpty() || i == RESUME_TRIES) break
            runCatching { Thread.sleep(RESUME_RETRY_MS) }
        }
        forget(pids.filter { it !in pending }.associateWith { starts[it] })
        if (pending.isNotEmpty()) runCatching { android.util.Log.w("GuestQuiet", "still stopped after $RESUME_TRIES resumes: $pending (kept for the next start)") }
    }

    private val recordLock = Any()

    /** Removes the record lines of these (pid, start) pairs; a reused pid with another start time keeps its line. */
    private fun forget(pids: Map<Int, String?>) = synchronized(recordLock) {
        val f = recordFile ?: return@synchronized
        if (!f.isFile || pids.isEmpty()) return@synchronized
        runCatching {
            val left = f.readLines().filter { line ->
                val parts = line.trim().split(' ')
                val pid = parts.getOrNull(0)?.toIntOrNull()
                line.isNotBlank() && !(pid != null && pid in pids && (pids[pid] == null || pids[pid] == parts.getOrNull(1)))
            }
            if (left.isEmpty()) f.delete() else f.writeText(left.joinToString("") { "$it\n" })
        }.let { }
    }

    /**
     * At app start: resumes processes a window paused and never resumed (the app was killed inside it). A pid is resumed
     * only when it is still the same process (same start time) and still paused.
     */
    fun resumeLeftovers(): Unit = gate.locked {
        // Under the gate: a window opening meanwhile waits, so its own fresh pauses are never resumed or forgotten here
        // (critic F4 N10).
        if (held != null) return@locked
        val f = recordFile ?: return@locked
        if (!f.isFile) return@locked
        val entries = synchronized(recordLock) { runCatching { f.readLines() }.getOrDefault(emptyList()) }.mapNotNull { line ->
            line.trim().split(' ').takeIf { it.size == 2 }?.let { p -> p[0].toIntOrNull()?.let { it to p[1] } }
        }
        // Critic F4 R3 N-1: lines whose process is gone or no longer paused leave; the still-paused ones go through the
        // same confirmed resume as a window's (read back, retried), and only those seen running leave the record.
        val (paused, stale) = entries.partition { (pid, start) -> readRow(pid)?.let { r -> r.start == start && r.state in STOPPED } == true }
        forget(stale.toMap())
        resumeConfirmed(paused.map { it.first })
    }

    /** Appends the pause record; false when it could not be written (critic F4 R2 N-1: then nothing is stopped). */
    private fun record(pids: List<Int>): Boolean = synchronized(recordLock) {
        val f = recordFile ?: return@synchronized true
        runCatching {
            f.parentFile?.mkdirs()
            f.appendText(pids.joinToString("") { pid -> "$pid ${readRow(pid)?.start ?: "?"}\n" })
        }.isSuccess
    }

    /**
     * Whether pausing untraced process [pid] is needed for [scope]: a host process always (it can reach every app file);
     * a PRoot tracer when it binds the scope or a folder holding it, or one of its processes works or has a file open
     * inside the scope.
     */
    internal fun concerns(pid: Int, rows: Map<Int, Row>, scope: File?): Boolean {
        if (scope == null) return true
        val tracees = rows.filterValues { it.tracer == pid }.keys
        if (tracees.isEmpty()) return true
        return bindsScope(pid, scope) || (tracees + pid).any { touches(it, scope) }
    }

    private fun inside(path: String, scope: File): Boolean {
        val p = path.removeSuffix(" (deleted)").trimEnd('/')
        val s = scope.path.trimEnd('/')
        return p == s || p.startsWith("$s/")
    }

    private fun holds(host: String, scope: File): Boolean {
        val h = runCatching { File(host).canonicalPath }.getOrDefault(host).trimEnd('/')
        val s = scope.path.trimEnd('/')
        return h.isNotEmpty() && (s == h || s.startsWith("$h/"))
    }

    private fun bindsScope(pid: Int, scope: File): Boolean {
        val argv = runCatching { File(procRoot, "$pid/cmdline").readText().split('\u0000') }.getOrDefault(emptyList())
        return argv.indices.any { i ->
            val a = argv[i]
            val host = when {
                (a == "-b" || a == "--bind" || a == "-m" || a == "--mount" || a == "-r" || a == "--rootfs") && i + 1 < argv.size -> argv[i + 1]
                a.startsWith("--bind=") || a.startsWith("--mount=") || a.startsWith("--rootfs=") -> a.substringAfter('=')
                else -> return@any false
            }
            holds(host.substringBefore(':'), scope)
        }
    }

    private fun touches(pid: Int, scope: File): Boolean {
        fun link(f: File): String? = runCatching { java.nio.file.Files.readSymbolicLink(f.toPath()).toString() }.getOrNull()
        if (link(File(procRoot, "$pid/cwd"))?.let { inside(it, scope) } == true) return true
        return File(procRoot, "$pid/fd").listFiles().orEmpty().any { fd -> link(fd)?.let { inside(it, scope) } == true }
    }

    /** Pauses this app's descendants, in rounds, until a round finds none left running that it has not paused. */
    private fun pauseDescendants(window: Window) {
        val self = selfPid() ?: run { window.brokenBy = "this process's id is unreadable"; return }
        repeat(PAUSE_ROUNDS) {
            val rows = readRows()
            val mine = descendants(self, rows)
            val todo = mine.filter { pid ->
                val row = rows[pid]
                // Not traced; not already stopped before the window (it is not ours to resume, critic N9); not a fresh
                // fork whose parent is traced (PRoot will trace it, a direct STOP could outlive the window, N11).
                pid !in window.paused && row != null && row.tracer == 0 && row.state !in GONE && row.state !in STOPPED &&
                    (rows[row.ppid]?.tracer ?: 0) == 0 && concerns(pid, rows, window.scope)
            }
            if (todo.isEmpty()) return
            if (!record(todo)) { window.brokenBy = window.brokenBy ?: "the pause could not be recorded"; return }
            runCatching { signal("STOP", todo) }
            // The watchdog may have closed the window while this round paused: resume this round at once (and drop
            // its record lines once it runs again, critic F4 R2 N-2).
            val stillHeld = gate.locked { (held?.window === window).also { if (it) window.paused += todo } }
            if (!stillHeld) { resumeConfirmed(todo); return }
            val deadline = System.currentTimeMillis() + PAUSE_CONFIRM_MS
            var running = todo
            while (true) {
                running = running.filter { pid -> readRow(pid)?.state.let { it != null && it !in STOPPED && it !in GONE } }
                if (running.isEmpty() || System.currentTimeMillis() > deadline) break
                Thread.sleep(10)
            }
            if (running.isNotEmpty()) { window.brokenBy = "process ${running.first()} did not pause"; return }
        }
        window.brokenBy = "processes kept appearing while pausing"
    }

    /** Called before every PRoot start: waits while a window is held, unless the holder allows this very start. */
    fun beforeSpawn(argv: List<String>) {
        spawnsRefused?.let { throw java.io.IOException(it) }
        gate.locked {
            while (true) {
                // Critic F4 R2 S-3: a start that waited on a window is refused if a reset began meanwhile.
                spawnsRefused?.let { throw java.io.IOException(it) }
                val h = held ?: return
                if (h.allowSpawn(argv)) return
                val left = h.window.deadline - System.currentTimeMillis()
                if (left <= 0) { h.window.brokenBy = h.window.brokenBy ?: "a start could not wait"; return }
                changed.await(left, TimeUnit.MILLISECONDS)
            }
        }
    }

    /**
     * Outlaw's own file writes: waits while a window is held whose project holds one of [targets], and counts as under
     * way so such a window waits for it. Critic F4 S2/S3: a write that names its files and lands outside the window's
     * project (app-private state: keys, sign-ins, the memory server, checkpoints) never waits; a write that names none
     * waits for every window, as before.
     */
    fun <T> writing(vararg targets: File, block: () -> T): T {
        val write = Write(targets.map { canon(it) })
        gate.locked {
            while (true) {
                val h = held ?: break
                if (!touches(h.window.scope, write.targets)) break
                val left = h.window.deadline - System.currentTimeMillis()
                if (left <= 0) { h.window.brokenBy = h.window.brokenBy ?: "a write could not wait"; break }
                changed.await(left, TimeUnit.MILLISECONDS)
            }
            writes += write
        }
        try {
            return block()
        } finally {
            gate.locked { writes.remove(write); changed.signalAll() }
        }
    }

    private fun canon(f: File): File = runCatching { f.canonicalFile }.getOrDefault(f.absoluteFile)

    /** Whether a write to [targets] can change what a window on [scope] checks (no scope or no targets: always). */
    internal fun touches(scope: File?, targets: List<File>): Boolean =
        scope == null || targets.isEmpty() || targets.any { t ->
            // Inside the project, or (critic F4 R2 MUST-1) a folder that holds it: moving or restoring a parent changes it.
            t.path == scope.path || t.path.startsWith(scope.path + File.separator) || scope.path.startsWith(t.path + File.separator)
        }

    /**
     * F4 « Réinitialiser Linux »: stops every process this app started (TERM, then KILL after [graceMs]) and returns how
     * many were still alive at the end (0 = all stopped).
     */
    fun stopDescendants(graceMs: Long = 2_000): Int {
        // Critic F4 R2 S-3: rounds until a fresh scan finds nothing (a TERM handler or a build tool may fork meanwhile).
        var alive = 0
        repeat(STOP_ROUNDS) {
            alive = stopRound(graceMs)
            if (alive <= 0) return alive
        }
        return alive
    }

    private fun stopRound(graceMs: Long): Int {
        val self = selfPid() ?: return -1
        val first = descendants(self, readRows())
        if (first.isEmpty()) return 0
        runCatching { signal("CONT", first) }   // a paused one must be able to act on its TERM
        runCatching { signal("TERM", first) }
        val until = System.currentTimeMillis() + graceMs
        var left = first
        while (left.isNotEmpty() && System.currentTimeMillis() < until) {
            Thread.sleep(50)
            left = left.filter { readRow(it)?.state.let { s -> s != null && s !in GONE } }
        }
        if (left.isNotEmpty()) {
            // Critic F4 R3 N-5: freeze the tree as it stands now (nothing forks while stopped), rescan the frozen tree,
            // then KILL all of it, so a child forked during the grace is not orphaned by its parent's KILL and missed.
            val alive = { pid: Int -> readRow(pid)?.state.let { s -> s != null && s !in GONE } }
            val tree = LinkedHashSet(left + descendants(self, readRows()).filter(alive))
            for (i in 1..FREEZE_ROUNDS) {
                runCatching { signal("STOP", tree.toList()) }
                if (!tree.addAll(descendants(self, readRows()).filter(alive))) break
            }
            runCatching { signal("KILL", tree.toList()) }
        }
        Thread.sleep(100)
        // Anything still here, or forked since the first scan, is counted by a fresh scan.
        return descendants(self, readRows()).count { readRow(it)?.state.let { s -> s != null && s !in GONE } }
    }

    internal data class Row(val ppid: Int, val state: String, val tracer: Int, val start: String = "")

    private fun selfPid(): Int? = runCatching { File(procRoot, "self").canonicalFile.name.toInt() }.getOrNull()

    private fun readRows(): Map<Int, Row> = procRoot.listFiles().orEmpty().mapNotNull { d ->
        val pid = d.name.toIntOrNull() ?: return@mapNotNull null
        readRow(pid)?.let { pid to it }
    }.toMap()

    /** /proc/<pid>/stat after the parenthesised comm (which may hold spaces): [0] state, [1] ppid; TracerPid from status. */
    internal fun readRow(pid: Int): Row? = runCatching {
        val stat = File(procRoot, "$pid/stat").readText()
        val f = stat.substring(stat.lastIndexOf(')') + 2).split(' ')
        val tracer = File(procRoot, "$pid/status").readLines().firstOrNull { it.startsWith("TracerPid:") }
            ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
        Row(f[1].toInt(), f[0], tracer, f.getOrNull(19).orEmpty())
    }.getOrNull()

    /**
     * This app's processes: children by parent id, and (critic F4 S1) every process one of them traces, so a guest that
     * daemonised (setsid, double fork: re-parented to init) is still found through its PRoot tracer.
     */
    internal fun descendants(root: Int, rows: Map<Int, Row>): List<Int> {
        val kids = rows.entries.groupBy({ it.value.ppid }, { it.key })
        val traced = rows.entries.filter { it.value.tracer != 0 }.groupBy({ it.value.tracer }, { it.key })
        val out = LinkedHashSet<Int>()
        val queue = ArrayDeque(kids[root].orEmpty())
        while (queue.isNotEmpty()) {
            val p = queue.removeFirst()
            if (p == root || !out.add(p)) continue
            queue.addAll(kids[p].orEmpty())
            queue.addAll(traced[p].orEmpty())
        }
        return out.toList()
    }

    /** Critic F4 S1: while set, every PRoot start is refused (« Réinitialiser Linux » is deleting the root). */
    @Volatile private var spawnsRefused: String? = null

    /** Runs [block] with every new PRoot start refused (an IOException naming [why]); always lifted after. */
    fun <T> refusingSpawns(why: String, block: () -> T): T {
        gate.locked { spawnsRefused = why; changed.signalAll() }
        try {
            return block()
        } finally {
            spawnsRefused = null
        }
    }

    private fun killCommand(sig: String, pids: List<Int>) {
        val k = ProcessBuilder(listOf("kill", "-$sig") + pids.map(Int::toString)).redirectErrorStream(true).start()
        k.inputStream.readBytes()
        k.waitFor(2, TimeUnit.SECONDS)
    }

    private const val PAUSE_ROUNDS = 6
    private const val PAUSE_CONFIRM_MS = 1_500L
    private const val RESUME_TRIES = 3
    private const val RESUME_RETRY_MS = 50L
    private const val STOP_ROUNDS = 3
    private const val FREEZE_ROUNDS = 3
    private val STOPPED = setOf("T", "t")
    private val GONE = setOf("Z", "X", "x")
}
