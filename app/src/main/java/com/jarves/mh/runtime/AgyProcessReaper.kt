package com.jarves.mh.runtime

import java.io.File

/**
 * beta2 (Guest's log 2026-10-24 18:59–19:08: every failure on the SAME local socket `[2c0f:…]:56710 -> [2001:4860:…]:443`).
 * agy kept one HTTP/2 connection to Google alive across the 4G / IPv6 path change, and every retry or « Reprendre » went
 * back through that dead socket. The connection lives inside agy's own process tree: the warm agy parked between
 * messages ([AgyWarmPool], PERF127 #3), and the background processes agy 1.3.x can leave behind (its changelog: "Fixed
 * headless (`-p`) runs leaving daemon background processes running after exit"; the 1.3.4 binary carries a remote-control
 * daemon and an in-process language server — one Go binary, no separate language-server executable). A process that
 * called setsid() is outside the turn's process group, so the group kill alone can miss it.
 *
 * So before a network retry, on « Reprendre », and when Android reports a network change while no turn runs, Outlaw ends
 * EVERY agy process of this app (PRoot tracees are ordinary processes of the app's uid), SIGTERM first and SIGKILL 1.5 s
 * later for the same processes only (start time checked, so a fresh agy started in between is never hit). The next turn
 * dials a fresh connection; agy's conversation is on disk, so it resumes the same one.
 * v2j (Guest 2026-10-25: « processes=0 » then the same socket three times): found by argv, by the env marker every agy
 * launch carries, as their children, and — when a socket outlived a restart — as the exact owner of that socket; only
 * processes born before the restart was asked for ([AgyRestart]); never the app, a sign-in run or another engine's tree.
 * UNVERIFIED on a real phone (agy is arm64; this box is x86_64).
 */
internal class AgyProcessReaper(
    private val procRoot: File = File("/proc"),
    private val selfPid: Int = android.os.Process.myPid(),
    private val selfUid: Int = android.os.Process.myUid(),
    private val signal: (pid: Int, sig: Int) -> Unit = { pid, sig -> runCatching { android.os.Process.sendSignal(pid, sig) } },
) {
    /** One agy process seen in /proc: its pid and the kernel start time that makes it unique. [why] says how it was found. */
    data class Victim(val pid: Int, val startTime: Long, val argv0: String, val why: Why = Why.ARGV, val label: String = argv0.substringAfterLast('/'))

    /**
     * v2j (Guest 2026-10-25 10:30–10:34Z: three retries reporting the SAME socket `10.137.241.64:60060` right after
     * « processes=0 »): how a process was recognised. ARGV alone missed agy started as `env bash -lc "/root/.local/bin/agy …"`
     * (status, model list, pin check) and a background process that renamed its argv or was re-parented to init.
     * SOCKET: the process of our uid that holds the very socket a failure named (found through /proc/net/tcp{,6}).
     */
    enum class Why { ARGV, MARKER, CHILD, SOCKET }

    /** One row of /proc, read once per snapshot. [uid]: the real uid from /proc/<pid>/status (null when unreadable). */
    private data class Row(val pid: Int, val ppid: Int, val startTime: Long, val argv: List<String>, val environ: Set<String>?, val uid: Int?)

    /**
     * Every live agy process (the warm one, a leftover daemon, a stray background task): argv names agy, OR it carries
     * [MARKER] in its environment (every guest process started for agy does, and children inherit it), OR it descends
     * from one of those. Never this app's own process, never a sign-in run ([AUTH_MARKER]: a network change must not
     * end a login in progress), and never a process started at or after [bornBefore] (kernel clock ticks, [cutoffNow]):
     * a fresh agy launched after the restart was asked for is not touched. Only processes whose real uid is this app's
     * (read from /proc/<pid>/status; unreadable = not ours). With [staleSocket], also the process that still holds that
     * exact connection (local address:port AND remote address:port, not a listener) — the owner of the socket a failure named.
     */
    fun snapshot(bornBefore: Long? = null, staleSocket: SocketEnds? = null): List<Victim> = scan(bornBefore, staleSocket).victims

    /** One [snapshot] with what it found about the stale socket's owner (one journal line, null without a stale socket). */
    data class Scan(val victims: List<Victim>, val socketVerdict: String?)

    /** [snapshot] plus its socket verdict, returned (never shared between two restarts running at once). */
    fun scan(bornBefore: Long? = null, staleSocket: SocketEnds? = null): Scan {
        val rows = readRows()
        val excluded = rows.values.filter { it.environ?.contains(AUTH_MARKER) == true }.mapTo(HashSet()) { it.pid }
        fun eligible(r: Row) = r.pid != selfPid && r.uid == selfUid && r.pid !in excluded && (bornBefore == null || r.startTime < bornBefore)
        val picked = LinkedHashMap<Int, Why>()
        rows.values.forEach { r ->
            if (!eligible(r)) return@forEach
            when {
                isAgy(r.argv) -> picked[r.pid] = Why.ARGV
                r.environ?.contains(MARKER) == true -> picked[r.pid] = Why.MARKER
            }
        }
        val socketVerdict = staleSocket?.let { ends ->
            val owners = ownersOfSocket(ends, rows.keys)
            owners.forEach { pid -> rows[pid]?.takeIf(::eligible)?.let { if (it.pid !in picked) picked[it.pid] = Why.SOCKET } }
            val verdicts = owners.joinToString { pid ->
                val r = rows.getValue(pid)
                "pid $pid " + when {
                    pid == selfPid -> "(the app itself, spared)"
                    r.uid != selfUid -> "(another uid, spared)"
                    pid in excluded -> "(sign-in, spared)"
                    bornBefore != null && r.startTime >= bornBefore -> "(born after the request, spared)"
                    else -> "(${labelOf(r.argv)}, to be ended)"
                }
            }
            "stale socket ${ends.local}:${ends.localPort} -> ${ends.remote}: " + when {
                owners.isNotEmpty() -> "owner $verdicts"
                tcpTable().isEmpty() -> "owner not observable (no /proc/net/tcp on this Android)"
                else -> "no process holds it any more"
            }
        }
        // Children of a picked process (a tool agy runs, a daemon it forked before re-parenting).
        val children = rows.values.groupBy { it.ppid }
        val queue = ArrayDeque(picked.keys)
        while (queue.isNotEmpty()) {
            val pid = queue.removeFirst()
            children[pid].orEmpty().forEach { c ->
                if (c.pid !in picked && eligible(c)) { picked[c.pid] = Why.CHILD; queue.addLast(c.pid) }
            }
        }
        // Sorted by pid: the restart line's counts and names read the same on every run.
        val victims = picked.map { (pid, why) -> rows.getValue(pid).let { Victim(pid, it.startTime, it.argv.firstOrNull().orEmpty(), why, labelOf(it.argv)) } }
            .sortedBy { it.pid }
        return Scan(victims, socketVerdict)
    }

    /**
     * v2j: a cut-off for [snapshot] bornBefore on the same clock as the processes' own start times (critic R3 S2: the
     * kernel's process clock and /proc/uptime may differ by the time spent suspended): one tick after the newest process
     * /proc shows now (on Android only this app's own: /proc is mounted hidepid=2). Reads /proc: call it off the main thread.
     */
    fun cutoffNow(): Long? = procRoot.listFiles().orEmpty().mapNotNull { dir ->
        dir.name.toIntOrNull()?.let { pid -> statFields(pid)?.getOrNull(19)?.toLongOrNull() }
    }.maxOrNull()?.plus(1)

    /**
     * SIGTERM now, to each victim that is still the very same process (pid AND start time re-read just before); the caller
     * schedules [finish]. What is left is the microseconds between that read and the signal (a pidfd, API 31+, would close it).
     */
    fun terminate(victims: List<Victim>) = victims.forEach { if (isAlive(it)) signal(it.pid, SIGTERM) }

    /** SIGKILL for each victim that is still the very same process (same pid AND same start time). */
    fun finish(victims: List<Victim>): Int = victims.count { v ->
        val same = isAlive(v)
        if (same) signal(v.pid, SIGKILL)
        same
    }

    /**
     * v2j: the victims still alive (same pid, same start time, not a zombie waiting to be reaped) — what « processes=0 »
     * must really mean afterwards.
     */
    fun survivors(victims: List<Victim>): List<Victim> = victims.filter(::isAlive)

    private fun isAlive(v: Victim): Boolean = statFields(v.pid)?.let { f -> f.getOrNull(19)?.toLongOrNull() == v.startTime && f[0] != "Z" && f[0] != "X" } == true

    /** The fields of /proc/<pid>/stat after the parenthesised comm (which may hold spaces): [0] state, [1] ppid, [19] start time. */
    private fun statFields(pid: Int): List<String>? = runCatching {
        val stat = File(procRoot, "$pid/stat").readText()
        stat.substring(stat.lastIndexOf(')') + 2).trim().split(' ')
    }.getOrNull()

    /** Field 22 of /proc/<pid>/stat (after the parenthesised comm, which may hold spaces). */
    fun startTime(pid: Int): Long? = statFields(pid)?.getOrNull(19)?.toLongOrNull()

    /**
     * v2j: the TCP connections the given processes hold (local port → remote address:port), read from /proc/net/tcp{,6}
     * and /proc/<pid>/fd. Empty when the kernel hides them (an app targeting Android 10+ cannot read /proc/net/tcp).
     */
    fun connectionsOf(pids: Collection<Int>): List<TcpEntry> {
        val table = tcpTable().filter { it.uid == selfUid }.associateBy { it.inode }
        if (table.isEmpty()) return emptyList()
        return pids.flatMap { pid -> socketInodes(pid).mapNotNull(table::get) }.distinct()
    }

    /**
     * The pids holding exactly this connection: a socket of our uid with the same local address:port and remote
     * address:port, not a listener (another process that reused the port number for another destination is not it).
     */
    fun ownersOfSocket(ends: SocketEnds, pids: Collection<Int>): List<Int> {
        val inodes = tcpTable().filter { it.uid == selfUid && it.inode != 0L && it.state != TCP_LISTEN && it.matches(ends) }.mapTo(HashSet()) { it.inode }
        if (inodes.isEmpty()) return emptyList()
        return pids.filter { pid -> socketInodes(pid).any { it in inodes } }
    }

    /** One line of /proc/net/tcp{,6}, addresses decoded (IPv4 dotted; IPv6 as 8 groups; v4-mapped IPv6 as IPv4). */
    data class TcpEntry(val local: String, val localPort: Int, val remote: String, val remotePort: Int, val state: Int, val uid: Int, val inode: Long) {
        fun matches(ends: SocketEnds): Boolean {
            val remoteHost = ends.remote.substringBeforeLast(':')
            val remotePortOf = ends.remote.substringAfterLast(':').toIntOrNull()
            return localPort == ends.localPort && remotePort == remotePortOf && sameAddress(local, ends.local) && sameAddress(remote, remoteHost)
        }
    }

    fun tcpTable(): List<TcpEntry> = listOf("net/tcp", "net/tcp6").flatMap { name ->
        runCatching { File(procRoot, name).readLines().drop(1) }.getOrDefault(emptyList()).mapNotNull(::parseTcpLine)
    }

    private fun socketInodes(pid: Int): List<Long> = File(procRoot, "$pid/fd").listFiles().orEmpty().mapNotNull { fd ->
        val target = runCatching { java.nio.file.Files.readSymbolicLink(fd.toPath()).toString() }.getOrNull() ?: return@mapNotNull null
        target.removePrefix("socket:[").removeSuffix("]").takeIf { target.startsWith("socket:[") }?.toLongOrNull()
    }

    private fun readRows(): Map<Int, Row> = procRoot.listFiles().orEmpty().mapNotNull { dir ->
        val pid = dir.name.toIntOrNull() ?: return@mapNotNull null
        val fields = statFields(pid) ?: return@mapNotNull null
        val ppid = fields.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
        val start = fields.getOrNull(19)?.toLongOrNull() ?: return@mapNotNull null
        val argv = runCatching { File(dir, "cmdline").readBytes() }.getOrNull()?.let(::argvOf).orEmpty()
        // environ is readable for our own uid's processes; null when the kernel or SELinux says no (argv still works).
        val environ = runCatching { File(dir, "environ").readBytes() }.getOrNull()?.let(::argvOf)?.toSet()
        val uid = runCatching { File(dir, "status").readLines() }.getOrNull()
            ?.firstOrNull { it.startsWith("Uid:") }?.removePrefix("Uid:")?.trim()?.split(WHITESPACE)?.firstOrNull()?.toIntOrNull()
        Row(pid, ppid, start, argv, environ, uid)
    }.associateBy { it.pid }

    companion object {
        const val SIGTERM = 15
        const val SIGKILL = 9
        const val KILL_GRACE_MILLIS = 1_500L
        /** How long the next agy launch waits for a restart's processes to be gone (then it goes anyway). */
        const val REAP_WAIT_MILLIS = 4_000L
        /** /proc/net/tcp state 0A. */
        private const val TCP_LISTEN = 0x0A
        /** v2j: set in the environment of every guest process started for agy ([RuntimeInstaller.process]). */
        const val MARKER_KEY = "OUTLAW_ENGINE"
        const val MARKER_VALUE = "antigravity"
        const val MARKER = "$MARKER_KEY=$MARKER_VALUE"
        /** v2j: the sign-in run's own value ([AntigravityAuthController]): never ended by a restart for a fresh connection. */
        const val AUTH_MARKER_VALUE = "antigravity-auth"
        const val AUTH_MARKER = "$MARKER_KEY=$AUTH_MARKER_VALUE"
        private val SHELLS = setOf("bash", "sh", "dash")
        private val KNOWN_SUBCOMMANDS = setOf("models", "status", "--version", "-p", "remote-control", "-lc", "-c")
        private const val LABEL_MAX = 24
        private val PROOT_OPTIONS_WITH_VALUE = setOf("-r", "-b", "-w", "-k", "-q", "-p", "-m", "--rootfs", "--bind", "--cwd", "--kernel-release", "--qemu")
        private val ENV_ASSIGNMENT = Regex("[A-Za-z_][A-Za-z0-9_]*=.*")
        private val SCRIPT_SEPARATORS = Regex("&&|\\|\\||[;&|\n()]")
        private val WHITESPACE = Regex("\\s+")

        fun argvOf(bytes: ByteArray): List<String> = String(bytes, Charsets.UTF_8).split('\u0000').filter(String::isNotEmpty)

        /** Whether a guest command line starts agy, so its launch carries [MARKER] ([RuntimeInstaller.process]). */
        fun launchesAgy(command: List<String>): Boolean = commandRunsAgy(command)

        private fun isAgyBinary(word: String) = word == RuntimeInstaller.AGY_GUEST_PATH || (word.startsWith("/") && word.substringAfterLast('/') == "antigravity")

        /**
         * An agy process: argv[0] is agy (`/root/.local/bin/agy`, a bare `agy`, the tarball's `…/antigravity`), or a launcher whose
         * OWN command starts the agy binary: PRoot's guest command (the words after its options — never the `-b`/`-w`
         * workspace paths, so a project named `agy` is not agy), or `bash`/`sh`/`env` whose script runs agy as a command
         * (`bash -lc "cd /w && /root/.local/bin/agy models"`), never one that only names the path (`ls /root/.local/bin/agy`).
         * A shell another engine started to run agy itself counts: it is running agy.
         */
        fun isAgy(argv: List<String>): Boolean {
            if (argv.isEmpty()) return false
            val launcher = argv[0].substringAfterLast('/')
            // argv[0] is agy itself: the installed path, a bare `agy` (re-exec through PATH) or the tarball's `…/antigravity`
            // — never any other file that happens to be named agy (`/workspace/tool/agy`).
            if (isAgyBinary(argv[0]) || argv[0] == "agy") return true
            return when {
                isProotLauncher(launcher) -> commandRunsAgy(prootGuestCommand(argv))
                launcher in SHELLS || launcher == "env" -> commandRunsAgy(argv)
                else -> false
            }
        }

        /** A short, fixed label for the journal: the program's name plus agy's subcommand when it is a known one. */
        fun labelOf(argv: List<String>): String {
            val command = if (isProotLauncher(argv.firstOrNull()?.substringAfterLast('/').orEmpty())) prootGuestCommand(argv) else argv
            val name = command.firstOrNull()?.substringAfterLast('/')?.take(LABEL_MAX).orEmpty()
            val sub = command.getOrNull(1)?.takeIf { it in KNOWN_SUBCOMMANDS }
            return if (sub != null) "$name $sub" else name
        }

        private fun isProotLauncher(name: String) = name == "proot" || name.startsWith("libproot") || name.endsWith("loader")

        /** The guest command in a PRoot argv: what follows PRoot's own options (`-r X`, `-b X`, `-w X`, flags). */
        fun prootGuestCommand(argv: List<String>): List<String> {
            var i = 1
            while (i < argv.size) {
                val w = argv[i]
                i += when {
                    w in PROOT_OPTIONS_WITH_VALUE -> 2
                    w.startsWith("-") -> 1
                    else -> return argv.drop(i)
                }
            }
            return emptyList()
        }

        /** Whether this command (env / shell wrappers included) runs the agy binary as a command. */
        private fun commandRunsAgy(command: List<String>): Boolean {
            val viaEnv = command.firstOrNull()?.substringAfterLast('/') == "env"
            // `env [-flags] [VAR=value]… cmd`: the command is the first word after env's own words.
            val words = if (viaEnv) command.drop(1).dropWhile { w -> w.startsWith("-") || ENV_ASSIGNMENT.matches(w) } else command
            val head = words.firstOrNull() ?: return false
            if (isAgyBinary(head)) return true
            if (head.substringAfterLast('/') !in SHELLS) return false
            val flag = words.indexOfFirst { it.startsWith("-") && !it.startsWith("--") && 'c' in it }
            val script = words.getOrNull(flag + 1)?.takeIf { flag >= 0 } ?: return false
            return script.split(SCRIPT_SEPARATORS).any { part ->
                val cmd = part.trim().split(WHITESPACE).filter(String::isNotEmpty).dropWhile { it == "exec" || it == "env" || ENV_ASSIGNMENT.matches(it) }
                cmd.firstOrNull()?.trim('"', '\'')?.let(::isAgyBinary) == true
            }
        }

        /** The kernel's hex address: 8 chars = IPv4 (little-endian), 32 chars = IPv6 (four little-endian words). */
        fun decodeAddress(hex: String): String? {
            fun word(h: String): List<Int>? = h.chunked(2).map { it.toIntOrNull(16) ?: return null }.reversed()
            return when (hex.length) {
                8 -> word(hex)?.joinToString(".")
                32 -> {
                    val bytes = hex.chunked(8).map { word(it) ?: return null }.flatten()
                    if (bytes.take(10).all { it == 0 } && bytes[10] == 0xFF && bytes[11] == 0xFF) bytes.drop(12).joinToString(".")
                    else bytes.chunked(2).joinToString(":") { "%x".format((it[0] shl 8) or it[1]) }
                }
                else -> null
            }
        }

        /** Two printed addresses are the same host (IPv4 as written; IPv6 compared as 16 bytes, `::` and case allowed). */
        fun sameAddress(a: String, b: String): Boolean {
            val x = a.removePrefix("[").removeSuffix("]")
            val y = b.removePrefix("[").removeSuffix("]")
            if (x == y) return true
            val bx = ipv6Bytes(x) ?: return false
            return bx == ipv6Bytes(y)
        }

        private fun ipv6Bytes(s: String): List<Int>? {
            if (':' !in s || s.any { !(it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':') }) return null
            val halves = s.split("::")
            if (halves.size > 2) return null
            fun groups(h: String): List<Int>? = if (h.isEmpty()) emptyList() else h.split(':').map { g -> g.toIntOrNull(16)?.takeIf { it <= 0xFFFF } ?: return null }
            val head = groups(halves[0]) ?: return null
            val tail = if (halves.size == 2) groups(halves[1]) ?: return null else emptyList()
            val missing = 8 - head.size - tail.size
            if (missing < 0 || (halves.size == 1 && missing != 0)) return null
            return head + List(missing) { 0 } + tail
        }

        /** `  12: 0100007F:EA60 04F1D9AC:01BB 01 00000000:00000000 00:00000000 00000000 10123 0 45678 …` */
        fun parseTcpLine(line: String): TcpEntry? {
            val f = line.trim().split(WHITESPACE)
            if (f.size < 10) return null
            val local = f[1].split(':')
            val remote = f[2].split(':')
            if (local.size != 2 || remote.size != 2) return null
            return TcpEntry(
                local = decodeAddress(local[0]) ?: return null,
                localPort = local[1].toIntOrNull(16) ?: return null,
                remote = decodeAddress(remote[0]) ?: return null,
                remotePort = remote[1].toIntOrNull(16) ?: return null,
                state = f[3].toIntOrNull(16) ?: return null,
                uid = f[7].toIntOrNull() ?: return null,
                inode = f[9].toLongOrNull() ?: return null,
            )
        }
    }
}

/** What the restart did, for the diagnostics journal (no paths, no prompt text). */
internal data class AgyRestartReport(
    val reason: String,
    val warmDiscarded: Boolean,
    val processes: Int,
    /** v2j: how the processes were found (argv / env marker / child / socket owner), e.g. "argv=2 child=1". */
    val found: String = "",
    /** v2j: whether this restart also looked for the exact owner of a socket that outlived the previous restart. */
    val socketOwner: Boolean = false,
) {
    fun line(): String = "agy restarted for a fresh connection ($reason): warm=${if (warmDiscarded) "ended" else "none"}, processes=$processes" +
        (if (found.isNotBlank()) " ($found)" else "") + (if (socketOwner) ", socket owner searched" else "")
}

/**
 * v2j: the local end of the socket a Go network error names (`write tcp 10.137.241.64:60060->172.217.115.4:443: …`).
 * Guest's 10:30–10:34Z log showed one local port across three retries; logging it per failure, and saying when it repeats
 * after a restart, tells a stale socket from a fresh one on the next log he sends.
 */
internal data class SocketEnds(val local: String, val localPort: Int, val remote: String) {
    companion object {
        private val GO_SOCKET = Regex("""(?:read|write|dial) (?:tcp|udp)[46]? (\[[^\]]+]|[^\s\[\]]+?):(\d+)->(\S+?):?\s""")

        fun of(text: String): SocketEnds? {
            val m = GO_SOCKET.find("$text ") ?: return null
            val port = m.groupValues[2].toIntOrNull() ?: return null
            return SocketEnds(m.groupValues[1], port, m.groupValues[3].trimEnd(':'))
        }
    }
}

/**
 * v2j: remembers the last network failure's socket so a repeat after a restart is said, and acted on, plainly. Fed only
 * with agy's words for THIS failure: its result text, plus at most what agy logged during this same turn (the log is read
 * from the turn's start offset, [AgyLogTail]) — never an older turn's line.
 */
internal class StaleSocketWatch {
    private var lastEnds: SocketEnds? = null
    private var restartsSince = 0
    private var staleForNextRestart: SocketEnds? = null

    /** A restart happened (processes ended for a fresh connection). */
    @Synchronized fun onRestart() { restartsSince++ }

    /**
     * The socket that came back after a restart, for the NEXT restart only to end its exact owner
     * ([AgyProcessReaper.snapshot] staleSocket); consumed by this call, so a restart hours later never acts on it.
     */
    @Synchronized fun takeStaleSocket(): SocketEnds? = staleForNextRestart.also { staleForNextRestart = null }

    /** One line for the journal; [takeStaleSocket] gets the socket when the same one came back after a restart. */
    @Synchronized fun onNetworkFailure(raw: String): String? {
        val ends = SocketEnds.of(raw) ?: return null
        val previous = lastEnds
        val same = previous != null && previous.local == ends.local && previous.localPort == ends.localPort && previous.remote == ends.remote
        val line = buildString {
            append("network failure on local port ${ends.localPort} (to ${ends.remote})")
            if (previous != null) append("; previous failure: port ${previous.localPort}")
            if (same && restartsSince > 0) append(" — SAME socket after $restartsSince restart(s); next restart ends the process holding it")
        }
        staleForNextRestart = if (same && restartsSince > 0) ends else null
        lastEnds = ends
        restartsSince = 0
        return line
    }

    /** The port of the last failure, to compare with the next connection agy opens (null after a success). */
    val lastPort: Int?
        @Synchronized get() = lastEnds?.localPort

    /** A turn finished well: forget the old socket. */
    @Synchronized fun onSuccess() {
        lastEnds = null
        restartsSince = 0
        staleForNextRestart = null
    }
}

internal class AgyRestart(
    private val reaper: AgyProcessReaper,
    private val log: (String) -> Unit,
    private val beforeSnapshot: () -> Unit = {},
    private val startThread: (Runnable) -> Unit = { r -> Thread(r, "agy-fresh-connection").apply { isDaemon = true }.start() },
    private val sleep: (Long) -> Unit = { ms -> Thread.sleep(ms) },
    /** Monotonic (critic R4 S2: the wall clock can jump when the phone resyncs its time on a network change). */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    /** Restarts run one at a time (two requests close together never signal the same processes twice). */
    private val runLock = Any()

    /** Every restart not finished yet (a second request never hides the first one from [awaitPending]). */
    @Volatile private var pending: List<java.util.concurrent.CountDownLatch> = emptyList()

    /** Returns at once; the work runs on its own thread. Reads /proc for the cut-off: call it off the main thread. */
    fun request(reason: String, warmDiscarded: Boolean, staleSocket: SocketEnds? = null) {
        val cutoff = reaper.cutoffNow()
        val latch = java.util.concurrent.CountDownLatch(1)
        synchronized(this) { pending = pending.filter { it.count > 0 } + latch }
        startThread(Runnable {
            try {
                synchronized(runLock) { run(reason, warmDiscarded, staleSocket, cutoff) }
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
            } finally {
                latch.countDown()
            }
        })
    }

    private fun run(reason: String, warmDiscarded: Boolean, staleSocket: SocketEnds?, cutoff: Long?) {
        runCatching(beforeSnapshot)
        val scan = runCatching { reaper.scan(bornBefore = cutoff, staleSocket = staleSocket) }.getOrDefault(AgyProcessReaper.Scan(emptyList(), null))
        val victims = scan.victims
        // Which runs are ended, by name (critic R2 S6: a status / model-list run caught by a path change is said, not silent).
        val found = victims.groupingBy { it.why.name.lowercase() }.eachCount().entries.joinToString(" ") { "${it.key}=${it.value}" } +
            victims.map { it.label }.distinct().takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = ": ").orEmpty()
        log(AgyRestartReport(reason, warmDiscarded, victims.size, found, socketOwner = staleSocket != null).line())
        scan.socketVerdict?.let(log)
        if (victims.isEmpty()) return
        reaper.terminate(victims)
        val until = clock() + AgyProcessReaper.KILL_GRACE_MILLIS
        var alive = reaper.survivors(victims)
        while (alive.isNotEmpty() && clock() < until) {
            sleep(POLL_MILLIS)
            alive = reaper.survivors(alive)
        }
        if (alive.isNotEmpty()) {
            reaper.finish(alive)
            sleep(POLL_MILLIS * 2)
            alive = reaper.survivors(alive)
        }
        log(
            if (alive.isEmpty()) "agy restart check: all ${victims.size} process(es) gone"
            else "agy restart check: ${alive.size} process(es) still alive after SIGKILL: ${alive.joinToString { "${it.argv0.substringAfterLast('/')}(${it.why.name.lowercase()})" }}",
        )
    }

    /** Blocks until every pending restart is done, at most [timeoutMillis] in all. True when nothing is pending any more. */
    fun awaitPending(timeoutMillis: Long = AgyProcessReaper.REAP_WAIT_MILLIS): Boolean {
        val deadline = clock() + timeoutMillis
        val latches = pending
        val done = latches.all { latch ->
            runCatching { latch.await((deadline - clock()).coerceAtLeast(0L), java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrDefault(false)
        }
        if (done) synchronized(this) { pending = pending.filter { it.count > 0 } }
        return done
    }

    private companion object {
        const val POLL_MILLIS = 100L
    }
}

/** When the agy process tree must be restarted (pure, AgyFreshConnectionTest). */
internal object AgyFreshConnection {
    /** Before a resume: always on « Reprendre » (the person asked), and before every automatic retry of a network drop. */
    fun beforeResume(manual: Boolean, networkDrop: Boolean): Boolean = manual || networkDrop

    /** A network change while a turn runs is not acted on mid-turn (that turn fails on the dead socket and is retried, restart first). */
    fun onPathChange(turnRunning: Boolean): Boolean = !turnRunning

    /** v2j: path reports closer together than this are one change (4G flapping must not end the warm agy each time). */
    const val PATH_CHANGE_SETTLE_MS = 1_500L
}
