package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** beta2: agy's process tree is restarted (fresh connection) before a network retry, on « Reprendre » and on a path change. */
class AgyFreshConnectionTest {
    private companion object {
        const val UID = 10123
    }

    private fun proc(root: File, pid: Int, argv: List<String>, start: Long, ppid: Int = 1, env: List<String>? = null, uid: Int = UID) {
        File(root, "$pid").mkdirs()
        File(root, "$pid/cmdline").writeBytes(argv.joinToString("\u0000", postfix = "\u0000").toByteArray())
        File(root, "$pid/stat").writeText("$pid (agy worker) S $ppid $pid $pid 0 -1 4194560 0 0 0 0 0 0 0 0 20 0 9 0 $start 1000 10 0")
        env?.let { File(root, "$pid/environ").writeBytes(it.joinToString("\u0000", postfix = "\u0000").toByteArray()) }
        File(root, "$pid/status").writeText("Name:\tagy\nUid:\t$uid\t$uid\t$uid\t$uid\n")
    }

    /**
     * v2j (Guest 2026-10-25 10:31:25 « processes=0 », then the SAME socket :60060): the processes the beta2 reaper did not see —
     * agy started through `env bash -lc "/root/.local/bin/agy …"`, a daemon that renamed itself and only carries the env
     * marker, a child of those. Never the app, another engine's tree, or an unrelated orphaned guest (the R1 critic's M1:
     * the beta2-era orphan sweep would have ended pid 400 — it is gone), nor a sign-in run, nor an agy born after the request.
     */
    @Test fun findsTheProcessesBeta2Missed_andNeverTheAppOrOtherEngines() {
        val root = Files.createTempDirectory("proc").toFile()
        try {
            val guestEnv = listOf("HOME=/root", "PROOT_TMP_DIR=/data/user/0/com.jarves.mh/cache/proot-tmp")
            val agyEnv = guestEnv + AgyProcessReaper.MARKER
            proc(root, 7, listOf("com.jarves.mh"), 5) // the app: never
            proc(root, 200, listOf("/data/app/lib/libproot.so", "-r", "/rootfs", "/usr/bin/env", "bash", "-lc", "/root/.local/bin/agy models"), 20, ppid = 7, env = agyEnv)
            proc(root, 201, listOf("bash", "-lc", "/root/.local/bin/agy models"), 21, ppid = 200, env = agyEnv)
            proc(root, 202, listOf("[remote-control-x]", "--app_data_dir=/root/.gemini"), 22, ppid = 1, env = agyEnv) // renamed daemon
            proc(root, 203, listOf("git", "status"), 23, ppid = 202, env = guestEnv) // a child of the daemon, no marker
            proc(root, 300, listOf("/data/app/lib/libproot.so", "-r", "/rootfs", "/usr/local/bin/opencode", "serve"), 30, ppid = 7, env = guestEnv)
            proc(root, 301, listOf("/usr/local/bin/opencode", "serve"), 31, ppid = 300, env = guestEnv) // another engine: never
            proc(root, 400, listOf("/usr/bin/node", "leftover.js"), 40, ppid = 1, env = guestEnv) // orphaned guest
            proc(root, 500, listOf("/system/bin/sh"), 50, ppid = 1) // not ours (no guest env)
            val reaper = AgyProcessReaper(root, selfPid = 7, selfUid = UID) { _, _ -> }
            val normal = reaper.snapshot()
            assertEquals(listOf(200, 201, 202, 203), normal.map { it.pid })
            assertEquals(
                listOf(AgyProcessReaper.Why.ARGV, AgyProcessReaper.Why.ARGV, AgyProcessReaper.Why.MARKER, AgyProcessReaper.Why.CHILD),
                normal.map { it.why },
            )
            assertFalse("an unrelated orphaned guest is never a victim", 400 in normal.map { it.pid })
            // A sign-in run (its own marker value) is never ended by a network change, even though its argv is agy.
            proc(root, 600, listOf("/root/.local/bin/agy"), 60, ppid = 7, env = guestEnv + AgyProcessReaper.AUTH_MARKER)
            proc(root, 601, listOf("xdg-open", "https://accounts.google.com"), 61, ppid = 600, env = guestEnv + AgyProcessReaper.AUTH_MARKER)
            assertEquals(listOf(200, 201, 202, 203), reaper.snapshot().map { it.pid })
            // A fresh agy born after the restart was asked for (start time ≥ the cut-off) is not touched.
            proc(root, 700, listOf("/root/.local/bin/agy", "-p"), 70, ppid = 7, env = agyEnv)
            assertEquals(listOf(200, 201, 202, 203), reaper.snapshot(bornBefore = 70).map { it.pid })
            assertEquals(listOf(200, 201, 202, 203, 700), reaper.snapshot(bornBefore = 71).map { it.pid })
            File(root, "700").deleteRecursively()
            // After SIGKILL: what is still the same process is reported, so « processes=0 » is never claimed for a survivor.
            File(root, "202").deleteRecursively()
            assertEquals(listOf(200, 201, 203), reaper.survivors(normal).map { it.pid })
        } finally { root.deleteRecursively() }
    }

    @Test fun everyAgyLaunchCarriesTheMarker_otherCommandsDoNot() {
        assertTrue(AgyProcessReaper.launchesAgy(listOf("/root/.local/bin/agy", "--input-format", "stream-json")))
        assertTrue(AgyProcessReaper.launchesAgy(listOf("/usr/bin/env", "bash", "-lc", "/root/.local/bin/agy models")))
        assertTrue(AgyProcessReaper.launchesAgy(listOf("/usr/bin/env", "bash", "-lc", "cd /w && /root/.local/bin/agy --version")))
        assertFalse(AgyProcessReaper.launchesAgy(listOf("/usr/bin/env", "bash", "-lc", "npm install")))
        assertFalse(AgyProcessReaper.launchesAgy(listOf("/usr/local/bin/opencode", "serve")))
        assertTrue(AgyProcessReaper.isAgy(listOf("bash", "-lc", "/root/.local/bin/agy models")))
        assertFalse(AgyProcessReaper.isAgy(listOf("nano", "/workspace/agy")))
        assertFalse("a user's own tool named agy is not agy", AgyProcessReaper.isAgy(listOf("/workspace/tool/agy", "run")))
        assertTrue(AgyProcessReaper.isAgy(listOf("agy", "remote-control")))
        val installer = listOf(File("src/main/java/com/jarves/mh/runtime/RuntimeInstaller.kt"), File("app/src/main/java/com/jarves/mh/runtime/RuntimeInstaller.kt"))
            .first { it.exists() }.readText()
        assertTrue(
            "the marker is set in the one guest launcher, unless the caller set its own (sign-in)",
            installer.contains("if (AgyProcessReaper.launchesAgy(guestCommand) && AgyProcessReaper.MARKER_KEY !in environment) {"),
        )
        val auth = listOf(File("src/main/java/com/jarves/mh/runtime/AntigravityAuthController.kt"), File("app/src/main/java/com/jarves/mh/runtime/AntigravityAuthController.kt"))
            .first { it.exists() }.readText()
        assertTrue("the sign-in run carries its own marker", auth.contains("AgyProcessReaper.MARKER_KEY to AgyProcessReaper.AUTH_MARKER_VALUE"))
    }

    /** v2j: Guest's exact line; the local port is logged per failure and a repeat after a restart names the port whose owner goes next. */
    @Test fun theSameSocketAfterARestartIsSaid_andTheNextRestartEndsItsOwner() {
        val guest = "agent executor error: generating and executing: request failed: Post \"https://daily-cloudcode-pa.googleapis.com/v1internal:streamGenerateContent?…\": " +
            "write tcp 10.137.241.64:60060->172.217.115.4:443: write: software caused connection abort"
        assertEquals(SocketEnds("10.137.241.64", 60060, "172.217.115.4:443"), SocketEnds.of(guest))
        assertEquals(SocketEnds("[2c0f:…]", 56710, "[2001:4860:…]:443"), SocketEnds.of("read tcp [2c0f:…]:56710->[2001:4860:…]:443: read: software caused connection abort"))
        assertEquals(null, SocketEnds.of("dial tcp: lookup cloudcode-pa.googleapis.com: no such host"))
        val watch = StaleSocketWatch()
        assertTrue(watch.onNetworkFailure(guest)!!.contains("local port 60060"))
        assertEquals(null, watch.takeStaleSocket())
        watch.onRestart()
        val again = watch.onNetworkFailure(guest)!!
        assertTrue(again, again.contains("SAME socket after 1 restart"))
        assertEquals(SocketEnds("10.137.241.64", 60060, "172.217.115.4:443"), watch.takeStaleSocket())
        assertEquals("consumed by the restart that used it", null, watch.takeStaleSocket())
        watch.onRestart()
        val fresh = watch.onNetworkFailure(guest.replace(":60060", ":41022"))!!
        assertFalse(fresh, fresh.contains("SAME"))
        assertTrue(fresh.contains("previous failure: port 60060"))
        assertEquals(null, watch.takeStaleSocket())
        watch.onSuccess()
        assertFalse(watch.onNetworkFailure(guest)!!.contains("previous"))
    }

    @Test fun aRestartLineSaysHowTheProcessesWereFound() {
        assertEquals(
            "agy restarted for a fresh connection (network retry): warm=none, processes=3 (argv=1 marker=1 socket=1), socket owner searched",
            AgyRestartReport("network retry", false, 3, "argv=1 marker=1 socket=1", socketOwner = true).line(),
        )
        assertEquals("agy restarted for a fresh connection (manual resume): warm=ended, processes=0", AgyRestartReport("manual resume", true, 0).line())
    }

    /** v2j: dual SIM / Wi-Fi ↔ 4G on the same network handle is a new path. */
    @Test fun aTransportOrSimChangeIsANewPath() {
        val cell1 = PathChange.signatureOf(setOf(0), "TelephonyNetworkSpecifier [mSubId = 1]")
        val cell2 = PathChange.signatureOf(setOf(0), "TelephonyNetworkSpecifier [mSubId = 2]")
        val wifi = PathChange.signatureOf(setOf(1), null)
        assertFalse("first report", PathChange.signatureChanged(null, cell1))
        assertFalse(PathChange.signatureChanged(cell1, cell1))
        assertTrue("the data SIM changed", PathChange.signatureChanged(cell1, cell2))
        assertTrue("4G -> Wi-Fi", PathChange.signatureChanged(cell2, wifi))
    }

    @Test fun outlawsOwnPoolNeverOutlivesTheCarrierNat() {
        val props = mutableMapOf<String, String>()
        assertTrue(NetworkHygiene.apply({ props[it] }, { k, v -> props[k] = v }))
        assertEquals("20000", props["http.keepAliveDuration"])
        assertFalse("an explicit choice is kept", NetworkHygiene.apply({ "5000" }, { _, _ -> error("not set twice") }))
    }

    @Test fun findsEveryAgyProcessAndOnlyThose() {
        val root = Files.createTempDirectory("proc").toFile()
        try {
            proc(root, 100, listOf("/root/.local/bin/agy", "--input-format", "stream-json"), 11)
            proc(root, 101, listOf("agy", "remote-control"), 12) // a leftover daemon outside the turn's group
            proc(root, 102, listOf("/data/app/lib/libproot.so", "-r", "/rootfs", "/root/.local/bin/agy", "-p"), 13)
            proc(root, 103, listOf("nano", "/workspace/agy"), 14) // a file named agy is not agy
            proc(root, 104, listOf("/usr/bin/node", "server.js"), 15)
            proc(root, 7, listOf("/root/.local/bin/agy"), 16) // ourselves: never
            File(root, "self").mkdirs()
            val signals = mutableListOf<Pair<Int, Int>>()
            val reaper = AgyProcessReaper(root, selfPid = 7, selfUid = UID) { pid, sig -> signals += pid to sig }
            val victims = reaper.snapshot()
            assertEquals(listOf(100, 101, 102), victims.map { it.pid })
            reaper.terminate(victims)
            assertEquals(listOf(100 to 15, 101 to 15, 102 to 15), signals)
            // 101 exited and its pid was reused by a FRESH agy (new start time): the late SIGKILL never touches it.
            proc(root, 101, listOf("/root/.local/bin/agy", "--conversation", "c1"), 99)
            File(root, "100").deleteRecursively()
            signals.clear()
            assertEquals(1, reaper.finish(victims))
            assertEquals(listOf(102 to 9), signals)
        } finally { root.deleteRecursively() }
    }

    /**
     * v2j (critic R1 M1, R2 M2 / SECURITY): the exact owner of a socket that outlived a restart, found through
     * /proc/net/tcp{,6} and /proc/<pid>/fd — the same local address:port AND remote address:port, our own uid, not a
     * listener. Another process that reused the port number for another destination, a listener on it, or another uid's
     * socket is never a victim.
     */
    @Test fun theOwnerOfTheStaleSocketIsFound_andOnlyIt() {
        val root = Files.createTempDirectory("proc").toFile()
        try {
            val guestEnv = listOf("HOME=/root")
            proc(root, 7, listOf("com.jarves.mh"), 5)
            proc(root, 400, listOf("[go-daemon]"), 40, env = guestEnv) // renamed, no marker: only the socket names it
            proc(root, 401, listOf("/usr/bin/node", "leftover.js"), 41, env = guestEnv) // other port: never
            proc(root, 402, listOf("[other]"), 42, env = guestEnv) // same 4-tuple but ANOTHER uid's socket
            proc(root, 403, listOf("/usr/local/bin/opencode", "serve"), 43, env = guestEnv) // same port, another remote
            proc(root, 404, listOf("/usr/bin/python3", "-m", "http.server"), 44, env = guestEnv) // LISTEN on the port
            File(root, "net").mkdirs()
            val header = "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode"
            fun row(n: Int, local: String, remote: String, st: String, uid: Int, inode: Int) =
                "   $n: $local $remote $st 00000000:00000000 00:00000000 00000000 $uid 0 $inode 1 0 20 4 30 10 -1"
            File(root, "net/tcp").writeText(
                listOf(
                    header,
                    row(0, "40F1890A:EA9C", "0473D9AC:01BB", "01", UID, 4242),
                    row(1, "40F1890A:EA9C", "0473D9AC:01BB", "01", 10999, 5353),
                    row(2, "40F1890A:A046", "0473D9AC:01BB", "01", UID, 6464),
                    row(3, "40F1890A:EA9C", "0A00000A:01BB", "01", UID, 7575),
                    row(4, "00000000:EA9C", "00000000:0000", "0A", UID, 8686),
                ).joinToString("\n", postfix = "\n"),
            )
            // The same connection seen through IPv6 (v4-mapped) is the same connection.
            File(root, "net/tcp6").writeText(header + "\n" + "   0: 0000000000000000FFFF000040F1890A:EA9C 0000000000000000FFFF00000473D9AC:01BB 01 00000000:00000000 00:00000000 00000000 $UID 0 9797 1\n")
            fun fd(pid: Int, n: Int, target: String) {
                File(root, "$pid/fd").mkdirs()
                Files.createSymbolicLink(File(root, "$pid/fd/$n").toPath(), File(target).toPath())
            }
            fd(400, 3, "socket:[4242]")
            fd(401, 3, "socket:[6464]")
            fd(402, 3, "socket:[5353]")
            fd(403, 3, "socket:[7575]")
            fd(404, 3, "socket:[8686]")
            fd(401, 4, "/dev/null")
            val reaper = AgyProcessReaper(root, selfPid = 7, selfUid = UID) { _, _ -> }
            val ends = SocketEnds("10.137.241.64", 60060, "172.217.115.4:443")
            assertEquals(listOf(400), reaper.ownersOfSocket(ends, listOf(7, 400, 401, 402, 403, 404)))
            val victims = reaper.snapshot(staleSocket = ends)
            assertEquals(listOf(400), victims.map { it.pid })
            assertEquals(AgyProcessReaper.Why.SOCKET, victims.single().why)
            assertEquals(listOf(41030), reaper.connectionsOf(listOf(401)).map { it.localPort })
            assertEquals("10.137.241.64", reaper.tcpTable().last().local)
            assertTrue("no /proc/net/tcp (Android 10+): nothing, no crash", AgyProcessReaper(File(root, "none"), selfPid = 7, selfUid = UID) { _, _ -> }.tcpTable().isEmpty())
        } finally { root.deleteRecursively() }
    }

    /** v2j (critic R2 M1): a project named agy, or a command that only names agy's path, is not agy. */
    @Test fun aProjectOrAPathNamedAgyIsNotAgy() {
        val proot = listOf("/data/app/lib/libproot.so", "-r", "/rootfs", "-b", "/h/agy:/workspace/agy", "-w", "/workspace/agy")
        assertFalse(AgyProcessReaper.isAgy(proot + listOf("/usr/local/bin/claude")))
        assertFalse(AgyProcessReaper.isAgy(proot + listOf("/usr/local/bin/opencode", "serve")))
        assertTrue(AgyProcessReaper.isAgy(proot + listOf("/root/.local/bin/agy", "-p")))
        assertTrue(AgyProcessReaper.isAgy(proot + listOf("/usr/bin/env", "bash", "-lc", "/root/.local/bin/agy models")))
        assertFalse(AgyProcessReaper.isAgy(listOf("bash", "-c", "ls /root/.local/bin/agy")))
        assertFalse(AgyProcessReaper.isAgy(listOf("bash", "-c", "cat /workspace/agy/README.md")))
        assertTrue(AgyProcessReaper.isAgy(listOf("bash", "-lc", "cd /workspace/agy && exec /root/.local/bin/agy --version")))
        assertFalse(AgyProcessReaper.launchesAgy(listOf("/usr/bin/env", "bash", "-lc", "grep -r agy /root/.local/bin")))
    }

    /** v2j (critic R2 S2): a process of another uid is never a victim, even when it is agy with the marker. */
    @Test fun anotherUidIsNeverAVictim() {
        val root = Files.createTempDirectory("proc").toFile()
        try {
            proc(root, 100, listOf("/root/.local/bin/agy"), 10, env = listOf(AgyProcessReaper.MARKER))
            proc(root, 101, listOf("/root/.local/bin/agy"), 11, env = listOf(AgyProcessReaper.MARKER), uid = 10999)
            File(root, "102").mkdirs() // no status file: uid unknown, not ours
            File(root, "102/stat").writeText("102 (agy) S 1 102 102 0 -1 0 0 0 0 0 0 0 0 0 20 0 1 0 12 0 0")
            File(root, "102/cmdline").writeBytes("/root/.local/bin/agy\u0000".toByteArray())
            assertEquals(listOf(100), AgyProcessReaper(root, selfPid = 7, selfUid = UID) { _, _ -> }.snapshot().map { it.pid })
        } finally { root.deleteRecursively() }
    }

    /** v2j (critic R2 S5): a zombie (killed, not yet reaped) is gone, not a « survivor ». */
    @Test fun aZombieIsNotASurvivor() {
        val root = Files.createTempDirectory("proc").toFile()
        try {
            proc(root, 100, listOf("/root/.local/bin/agy"), 10)
            val reaper = AgyProcessReaper(root, selfPid = 7, selfUid = UID) { _, _ -> }
            val victims = reaper.snapshot()
            File(root, "100/stat").writeText("100 (agy) Z 1 100 100 0 -1 0 0 0 0 0 0 0 0 0 20 0 1 0 10 0 0")
            assertTrue(reaper.survivors(victims).isEmpty())
        } finally { root.deleteRecursively() }
    }

    /** v2j (SECURITY): what the agy journal lines can carry is redacted on the way in (a bearer token, an OAuth token). */
    @Test fun aTokenInAFailureNeverReachesTheJournal() {
        val line = "turn failed: AntigravitySessionException: NETWORK · request failed: Authorization: Bearer ya29.a0AfB_secretSECRET123 " +
            "Post \"https://cloudcode-pa.googleapis.com/v1internal:streamGenerateContent?alt=sse&key=AIzaSyA1234567890abcdefghijklmnop\": " +
            "write tcp 10.137.241.64:60060->172.217.115.4:443: write: software caused connection abort"
        val out = redactDiagnostic(line)
        assertFalse(out, out.contains("ya29.a0AfB_secret"))
        assertFalse(out, out.contains("AIzaSyA1234567890"))
        assertTrue("the socket stays readable", out.contains("10.137.241.64:60060->172.217.115.4:443"))
        val headers = redactDiagnostic("Authorization: Basic dXNlcjpwYXNzd29yZA== then Cookie: SID=abc123secret; HSID=xyz\nSet-Cookie: NID=zzz999")
        assertFalse(headers, headers.contains("dXNlcjpwYXNzd29yZA"))
        assertFalse(headers, headers.contains("abc123secret"))
        assertFalse(headers, headers.contains("zzz999"))
        val url = redactDiagnostic("fatal: unable to access 'https://x-access-token:ghp_abcdef1234567890@github.com/o/r.git/'")
        assertFalse(url, url.contains("ghp_abcdef1234567890"))
        assertTrue(url, url.contains("github.com/o/r.git"))
        assertFalse(redactDiagnostic("{\"Authorization\": \"Basic dXNlcjpwYXNz\"}").contains("dXNlcjpwYXNz"))
    }

    @Test fun startTimeSurvivesSpacesInTheProcessName() {
        val root = Files.createTempDirectory("proc").toFile()
        try {
            File(root, "5").mkdirs()
            File(root, "5/stat").writeText("5 (a b) c) S 1 5 5 0 -1 0 0 0 0 0 0 0 0 0 20 0 1 0 4242 0 0")
            assertEquals(4242L, AgyProcessReaper(root, selfPid = 1, selfUid = UID) { _, _ -> }.startTime(5))
        } finally { root.deleteRecursively() }
    }

    @Test fun whenToRestart() {
        assertTrue(AgyFreshConnection.beforeResume(manual = true, networkDrop = false))
        assertTrue(AgyFreshConnection.beforeResume(manual = false, networkDrop = true))
        assertFalse(AgyFreshConnection.beforeResume(manual = false, networkDrop = false))
        assertTrue("idle: restart on a path change", AgyFreshConnection.onPathChange(turnRunning = false))
        assertFalse("a running turn is not killed mid-way", AgyFreshConnection.onPathChange(turnRunning = true))
        assertFalse("first LinkProperties report", PathChange.addressesChanged(emptySet(), setOf("2c0f::1")))
        assertTrue("new IPv6 prefix", PathChange.addressesChanged(setOf("2c0f::1", "10.0.0.2"), setOf("2c0f:9::1", "10.0.0.2")))
        assertFalse(PathChange.addressesChanged(setOf("10.0.0.2"), setOf("10.0.0.2")))
    }

    /** v2j (critic R1 M2): a log file older than the turn is never read back as this turn's failure. */
    @Test fun aLogTailNeverReachesBeforeTheTurn() {
        val f = Files.createTempFile("cli-", ".log").toFile()
        try {
            val old = "E1025 10:30:00 1 x.go:1] write tcp 10.137.241.64:60060->172.217.115.4:443: write: software caused connection abort\n"
            f.writeText(old)
            val mark = f.length()
            assertEquals("", AgyLogTail.since(f, mark, 12_000))
            f.appendText("I1025 10:31:53 2 y.go:2] new turn\n")
            assertEquals("I1025 10:31:53 2 y.go:2] new turn\n", AgyLogTail.since(f, mark, 12_000))
            assertTrue("no mark: the tail as before", AgyLogTail.since(f, 0L, 12_000).startsWith("E1025"))
            assertEquals("bounded, and cut at a whole line", "I1025 10:31:53 2 y.go:2] new turn\n", AgyLogTail.since(f, 0L, 40))
            assertEquals("a window starting on a line start keeps that line", "I1025 10:31:53 2 y.go:2] new turn\n", AgyLogTail.since(f, 0L, 34))
            f.writeText("é".repeat(10))
            assertEquals("no line break: cut at a character boundary", "é".repeat(4), AgyLogTail.since(f, 0L, 9))
            f.writeText("rotated\n")
            assertEquals("a file shorter than the mark was rotated: read from 0", "rotated\n", AgyLogTail.since(f, mark, 12_000))
        } finally { f.delete() }
    }

    @Test fun warmPoolDiscardDoesNotWait() {
        val pool = AgyWarmPool()
        assertFalse(pool.discard())
    }
}
