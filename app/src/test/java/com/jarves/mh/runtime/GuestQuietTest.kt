package com.jarves.mh.runtime

import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** F4: the quiet window a Godot start runs in (real processes, real /proc, real `kill` on the build box). */
class GuestQuietTest {
    private val procs = mutableListOf<Process>()
    @After fun tearDown() = procs.forEach { it.destroyForcibly(); it.waitFor(2, TimeUnit.SECONDS) }

    private val pids = HashMap<Process, Int>()
    private fun state(p: Process): String =
        File("/proc/${pids.getValue(p)}/stat").readText().let { it.substring(it.lastIndexOf(')') + 2).substringBefore(' ') }

    private fun child(): Process = ProcessBuilder("sh", "-c", "echo \$\$; while :; do sleep 0.05; done").start().also {
        procs += it
        pids[it] = it.inputStream.bufferedReader().readLine().trim().toInt()
    }

    @Test fun childrenArePausedForTheWindowAndResumedAfter() = runBlocking<Unit> {
        val p = child()
        delay(100)
        var inside = ""
        GuestQuiet.hold(5_000, allowSpawn = { false }) { w ->
            assertTrue(w.broken.toString(), w.intact)
            inside = state(p)
        }
        assertEquals("T", inside)
        var after = "T"
        repeat(50) { after = state(p); if (after == "T") delay(20) }
        assertTrue(after, after != "T")
    }

    @Test fun outlawsOwnWritesWaitForTheWindow() = runBlocking<Unit> {
        val wrote = AtomicBoolean(false)
        var t: Thread? = null
        GuestQuiet.hold(5_000, allowSpawn = { false }) {
            t = Thread { GuestQuiet.writing { wrote.set(true) } }.apply { start() }
            delay(300)
            assertFalse("a write inside the window waits", wrote.get())
        }
        t!!.join(2_000)
        assertTrue("and runs once the window ends", wrote.get())
    }

    @Test fun onlyTheAllowedStartPassesTheSpawnGate() = runBlocking<Unit> {
        val other = AtomicBoolean(false)
        var t: Thread? = null
        GuestQuiet.hold(5_000, allowSpawn = { it.lastOrNull() == "godot" }) {
            GuestQuiet.beforeSpawn(listOf("proot", "-r", "/x", "godot"))   // returns at once
            t = Thread { GuestQuiet.beforeSpawn(listOf("proot", "-r", "/x", "claude")); other.set(true) }.apply { start() }
            delay(300)
            assertFalse(other.get())
        }
        t!!.join(2_000)
        assertTrue(other.get())
    }

    @Test fun aWindowPastItsDeadlineResumesEverythingAndIsNotTrusted() = runBlocking<Unit> {
        val p = child()
        delay(100)
        var intact = true
        var during = ""
        GuestQuiet.hold(300, allowSpawn = { false }) { w ->
            delay(800)
            during = state(p)
            intact = w.intact
        }
        assertFalse("past its deadline the window is broken", intact)
        assertTrue("the watchdog resumed the paused process: $during", during != "T")
    }

    @Test fun aWriteUnderWayIsWaitedForBeforeTheWindowOpens() = runBlocking<Unit> {
        val inWrite = java.util.concurrent.CountDownLatch(1)
        val finished = AtomicBoolean(false)
        val t = Thread { GuestQuiet.writing { inWrite.countDown(); Thread.sleep(300); finished.set(true) } }.apply { start() }
        inWrite.await()
        GuestQuiet.hold(5_000, allowSpawn = { false }) { w ->
            assertTrue("the write finished before the window opened", finished.get())
            assertTrue(w.intact)
        }
        t.join()
    }

    private fun fakeProc(): File = java.nio.file.Files.createTempDirectory("f4proc").toFile()
    private fun fakeRow(proc: File, pid: Int, ppid: Int, tracer: Int, state: String = "S", cwd: String? = null, cmdline: List<String> = emptyList()) {
        val d = File(proc, "$pid").apply { mkdirs() }
        File(d, "stat").writeText("$pid (p) $state $ppid 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 4242 0")
        File(d, "status").writeText("Name:\tp\nTracerPid:\t$tracer\n")
        File(d, "cmdline").writeText(cmdline.joinToString("\u0000"))
        File(d, "fd").mkdirs()
        if (cwd != null) java.nio.file.Files.createSymbolicLink(File(d, "cwd").toPath(), File(cwd).toPath())
    }

    @Test fun onlyProcessesThatCanWriteIntoTheProjectArePaused() {
        val proc = fakeProc()
        val project = File(proc, "files/workspaces/p1/game").apply { mkdirs() }.canonicalFile
        val other = File(proc, "files/workspaces/p2").apply { mkdirs() }.canonicalFile
        try {
            GuestQuiet.procRoot = proc
            // 10: PRoot binding p1's workspace (holds the project); 11 its tracee (an engine mid-turn in p1).
            fakeRow(proc, 10, 1, 0, cmdline = listOf("proot", "-r", "/rootfs", "-b", "/proc", "-b", "${project.parentFile}:/workspace", "claude"))
            fakeRow(proc, 11, 10, 10, cwd = "/rootfs")
            // 20: PRoot of another project; 21 its engine streaming a reply: left running.
            fakeRow(proc, 20, 1, 0, cmdline = listOf("proot", "-r", "/rootfs", "-b", "/proc", "-b", "$other:/workspace", "gemini"))
            fakeRow(proc, 21, 20, 20, cwd = other.path)
            // 30: PRoot of another project whose process works inside the project anyway (through /proc): paused.
            fakeRow(proc, 30, 1, 0, cmdline = listOf("proot", "-b", "$other:/workspace", "sh"))
            fakeRow(proc, 31, 30, 30, cwd = File(project, "scenes").path)
            // 40: a host process (no tracee): always paused.
            fakeRow(proc, 40, 1, 0, cmdline = listOf("git", "status"))
            val rows = (listOf(10, 11, 20, 21, 30, 31, 40)).associateWith { GuestQuiet.readRow(it)!! }
            assertTrue(GuestQuiet.concerns(10, rows, project))
            assertFalse(GuestQuiet.concerns(20, rows, project))
            assertTrue(GuestQuiet.concerns(30, rows, project))
            assertTrue(GuestQuiet.concerns(40, rows, project))
            assertTrue("no scope = everything", GuestQuiet.concerns(20, rows, null))
        } finally {
            GuestQuiet.procRoot = File("/proc")
            proc.deleteRecursively()
        }
    }

    @Test fun aPauseLeftByAKilledAppIsResumedAtTheNextStart() {
        val proc = fakeProc()
        val record = File(proc, "record")
        val sent = mutableListOf<Pair<String, List<Int>>>()
        val prevSignal = GuestQuiet.signal
        try {
            GuestQuiet.procRoot = proc
            // A CONT resumes the fake process, as the kernel would (the sweep reads each resume back, critic F4 R3 N-1).
            GuestQuiet.signal = { sig, pids -> sent += sig to pids; if (sig == "CONT") pids.forEach { fakeRow(proc, it, 1, 0, state = "S") } }
            GuestQuiet.recordFile = record
            fakeRow(proc, 50, 1, 0, state = "T")        // still paused, same process: resumed
            fakeRow(proc, 51, 1, 0, state = "T")        // pid reused by another process (other start time): left alone
            fakeRow(proc, 52, 1, 0, state = "S")        // already running: nothing to do
            record.writeText("50 4242\n51 9999\n52 4242\n53 4242\n")
            GuestQuiet.resumeLeftovers()
            assertEquals(listOf("CONT" to listOf(50)), sent)
            assertFalse(record.exists())
        } finally {
            GuestQuiet.procRoot = File("/proc")
            GuestQuiet.signal = prevSignal
            GuestQuiet.recordFile = null
            proc.deleteRecursively()
        }
    }

    @Test fun theWindowIsRecordedWhileHeldAndItsLengthMeasured() = runBlocking<Unit> {
        val record = java.nio.file.Files.createTempFile("f4rec", ".txt").toFile().apply { delete() }
        val p = child()
        delay(100)
        try {
            GuestQuiet.recordFile = record
            GuestQuiet.hold(5_000, allowSpawn = { false }) {
                assertTrue("the pause is on disk while held", record.readText().contains("${pids.getValue(p)} "))
                delay(200)
            }
            assertFalse("and cleared once resumed", record.exists())
            assertTrue("measured: ${GuestQuiet.lastWindowMs}", GuestQuiet.lastWindowMs in 200..2_000)
        } finally {
            GuestQuiet.recordFile = null
        }
    }

    @Test fun aHolderCancelledWhilePausingLeavesNothingPausedAndKeepsOtherRecords() = runBlocking<Unit> {
        val rec = File.createTempFile("quiet", ".rec").apply { deleteOnExit() }
        // A pause left by an earlier app process, not yet swept: a stopped child with its record line.
        val old = child()
        delay(100)
        Runtime.getRuntime().exec(arrayOf("kill", "-STOP", pids.getValue(old).toString())).waitFor()
        val oldStart = File("/proc/${pids.getValue(old)}/stat").readText().let { it.substring(it.lastIndexOf(')') + 2).split(' ')[19] }
        rec.writeText("${pids.getValue(old)} $oldStart\n")
        GuestQuiet.recordFile = rec
        try {
            val p = child()
            delay(100)
            val inWrite = java.util.concurrent.CountDownLatch(1)
            val writer = Thread { GuestQuiet.writing { inWrite.countDown(); Thread.sleep(600) } }.apply { start() }
            inWrite.await()
            val job = launch(kotlinx.coroutines.Dispatchers.Default) { GuestQuiet.hold(5_000, allowSpawn = { false }) { delay(10_000) } }
            delay(150)   // the holder is inside open(), waiting for the write to drain; it pauses once the write ends
            job.cancel()
            job.join()
            writer.join()
            var s = "T"
            repeat(50) { s = state(p); if (s == "T") delay(20) }
            assertTrue("a cancelled holder resumed what it paused: $s", s != "T")
            assertFalse(GuestQuiet.isHeld())
            assertEquals("the earlier pause is not this window's to resume", "T", state(old))
            assertEquals("and its record line is kept for the next start", listOf("${pids.getValue(old)} $oldStart"), rec.readLines())
        } finally {
            GuestQuiet.recordFile = null
        }
    }

    @Test fun aResumeThatFailsKeepsTheRecord() = runBlocking<Unit> {
        val rec = File.createTempFile("quiet", ".rec").apply { deleteOnExit() }
        GuestQuiet.recordFile = rec
        val real = GuestQuiet.signal
        try {
            val p = child()
            delay(100)
            GuestQuiet.hold(5_000, allowSpawn = { false }) {
                GuestQuiet.signal = { sig, pids -> if (sig == "CONT") throw java.io.IOException("kill failed") else real(sig, pids) }
            }
            assertTrue("a pause not resumed stays recorded", rec.readText().contains("${pids.getValue(p)} "))
            GuestQuiet.signal = real
            GuestQuiet.resumeLeftovers()
            var s = "T"
            repeat(50) { s = state(p); if (s == "T") delay(20) }
            assertTrue("the next start resumes it: $s", s != "T")
            assertFalse(rec.exists())
        } finally {
            GuestQuiet.signal = real
            GuestQuiet.recordFile = null
        }
    }

    @Test fun aDaemonisedGuestIsFoundThroughItsTracer() {
        // 100 = the app, 101 = PRoot (its child), 102 = a guest that double-forked: parent 1, still traced by 101.
        val rows = mapOf(
            101 to GuestQuiet.Row(100, "S", 0),
            102 to GuestQuiet.Row(1, "S", 101),
            103 to GuestQuiet.Row(102, "S", 101),
            200 to GuestQuiet.Row(1, "S", 0),
        )
        assertEquals(setOf(101, 102, 103), GuestQuiet.descendants(100, rows).toSet())
    }

    @Test fun noStartWhileLinuxIsBeingReset() {
        var refused: String? = null
        GuestQuiet.refusingSpawns("Linux is being reset") {
            refused = runCatching { GuestQuiet.beforeSpawn(listOf("proot", "claude")) }.exceptionOrNull()?.message
        }
        assertEquals("Linux is being reset", refused)
        GuestQuiet.beforeSpawn(listOf("proot", "claude"))   // lifted after
    }

    /** Critic F4 S2/S3: inside a project's window, a write to that project waits; app-private state never does. */
    @Test fun onlyWritesIntoTheWindowsProjectWait() = runBlocking<Unit> {
        val proj = java.nio.file.Files.createTempDirectory("proj").toFile()
        val priv = java.nio.file.Files.createTempDirectory("priv").toFile()
        val wroteIn = AtomicBoolean(false)
        val wroteOut = AtomicBoolean(false)
        var t: Thread? = null
        GuestQuiet.hold(5_000, allowSpawn = { false }, scope = proj) {
            Thread { GuestQuiet.writing(File(priv, "keys.json")) { wroteOut.set(true) } }.apply { start() }.join(1_000)
            assertTrue("an app-private write does not wait", wroteOut.get())
            t = Thread { GuestQuiet.writing(File(proj, "scenes/a.gd")) { wroteIn.set(true) } }.apply { start() }
            delay(300)
            assertFalse("a write into the project waits", wroteIn.get())
        }
        t!!.join(2_000)
        assertTrue(wroteIn.get())
        proj.deleteRecursively(); priv.deleteRecursively()
    }

    /** Critic F4 S2: « Restaurer ici », the delete tool and the edit tool's deletes go through the window too. */
    @Test fun theInAppWritersAreGated() {
        val src = (listOfNotNull(System.getenv("OUTLAW_SRC_MAIN")?.let(::File)) + listOf(File("src/main/java"), File("app/src/main/java")))
            .first { it.isDirectory }
        fun read(rel: String) = File(src, "com/jarves/mh/$rel").readText()
        assertTrue(Regex("""GuestQuiet\.writing\(workspace\)""").containsMatchIn(read("runtime/CheckpointStore.kt")))
        assertTrue("GuestQuiet.writing(file) { file.delete() }" in read("outlaw/tool/fs/FileTools.kt"))
        val edit = read("outlaw/tool/fs/EditTools.kt")
        assertTrue("GuestQuiet.writing(c.file) { c.file.delete() }" in edit)
        assertFalse("no bare delete left in the edit tool's write loop", Regex("""\?\.file\?\.delete\(\)""").containsMatchIn(edit))
        assertTrue("GuestQuiet.writing(file) {" in read("outlaw/tool/fs/Workspace.kt"))
    }

    /** Critic F4 R2 MUST-1: moving or restoring a folder that holds the window's project waits too. */
    @Test fun aWriteToAFolderHoldingTheProjectWaits() = runBlocking<Unit> {
        val games = java.nio.file.Files.createTempDirectory("games").toFile()
        val proj = File(games, "a").apply { mkdirs() }
        val moved = AtomicBoolean(false)
        var t: Thread? = null
        GuestQuiet.hold(5_000, allowSpawn = { false }, scope = proj) {
            t = Thread { GuestQuiet.writing(games, File(games.parentFile, "games-old")) { moved.set(true) } }.apply { start() }
            delay(300)
            assertFalse("a move of the project's parent waits for the window", moved.get())
        }
        t!!.join(2_000)
        assertTrue(moved.get())
        assertTrue(GuestQuiet.touches(proj.canonicalFile, listOf(games.canonicalFile)))
        assertFalse(GuestQuiet.touches(proj.canonicalFile, listOf(File(games, "b").canonicalFile)))
        games.deleteRecursively()
    }

    /** Critic F4 R2 S-1: a watchdog that is resuming finishes before hold() returns, so it cannot hit the next window. */
    @Test fun aLateWatchdogHasFinishedWhenHoldReturns() = runBlocking<Unit> {
        val real = GuestQuiet.signal
        val conts = java.util.concurrent.atomic.AtomicInteger()
        try {
            val p = child()
            delay(100)
            GuestQuiet.signal = { sig, pids -> if (sig == "CONT") { Thread.sleep(400); conts.incrementAndGet() }; real(sig, pids) }
            GuestQuiet.hold(200, allowSpawn = { false }) { delay(350) }
            val n = conts.get()
            assertTrue("the watchdog's resume ran and ended before hold() returned ($n)", n >= 1)
            assertFalse(Thread.getAllStackTraces().keys.any { it.name == "outlaw-guest-quiet" && it.isAlive })
            assertTrue(state(p) != "T")
        } finally {
            GuestQuiet.signal = real
        }
    }

    /** Critic F4 R2 S-2: a resume that did not take is sent again; the record line goes only once the pid runs. */
    @Test fun aResumeThatDidNotTakeIsRetried() = runBlocking<Unit> {
        val rec = File.createTempFile("quiet", ".rec").apply { deleteOnExit() }
        GuestQuiet.recordFile = rec
        val real = GuestQuiet.signal
        var dropped = 0
        try {
            val p = child()
            delay(100)
            GuestQuiet.hold(5_000, allowSpawn = { false }) {
                GuestQuiet.signal = { sig, pids -> if (sig == "CONT" && dropped++ == 0) Unit else real(sig, pids) }
            }
            assertTrue("the first CONT was lost, a retry resumed it", state(p) != "T")
            assertTrue(dropped >= 2)
            assertFalse(rec.exists())
        } finally {
            GuestQuiet.signal = real
            GuestQuiet.recordFile = null
        }
    }

    /** Critic F4 R2 S-3: a start already waiting on a window is refused when a reset begins meanwhile. */
    @Test fun aStartWaitingOnAWindowIsRefusedWhenAResetBegins() = runBlocking<Unit> {
        var outcome: Throwable? = null
        GuestQuiet.hold(5_000, allowSpawn = { false }) {
            val waiter = Thread { outcome = runCatching { GuestQuiet.beforeSpawn(listOf("proot", "claude")) }.exceptionOrNull() }.apply { start() }
            delay(200)
            GuestQuiet.refusingSpawns("Linux is being reset") { waiter.join(2_000) }
        }
        assertEquals("Linux is being reset", outcome?.message)
    }

    private fun alive(pid: Int): Boolean =
        runCatching { File("/proc/$pid/stat").readText() }.getOrNull()?.let { it.substring(it.lastIndexOf(')') + 2).substringBefore(' ') !in setOf("Z", "X") } == true

    /** Critic F4 R3 NS-3 / N-5: the reset's stop leaves nothing alive, a child forked by a TERM handler included. */
    @Test fun theResetStopLeavesNothingAliveEvenAChildForkedOnTerm() {
        val p = ProcessBuilder("sh", "-c", "echo \$\$; trap 'sleep 30 & echo \$!; wait' TERM; while :; do sleep 0.05; done").start().also { procs += it }
        val out = p.inputStream.bufferedReader()
        out.readLine()
        Thread.sleep(200)
        var forked: Int? = null
        try {
            assertEquals(0, GuestQuiet.stopDescendants(graceMs = 600))
            forked = out.readLine()?.trim()?.toIntOrNull()
            assertTrue("the TERM handler forked a child", forked != null)
            var gone = false
            repeat(40) { if (!gone) { gone = !alive(forked!!); if (!gone) Thread.sleep(25) } }
            assertTrue("the child forked during the grace was killed, not orphaned", gone)
            assertFalse(p.isAlive)
        } finally {
            forked?.let { pid -> runCatching { ProcessBuilder("kill", "-9", "$pid").start().waitFor() } }
        }
    }

    /** Critic F4 R3 NS-3 / R2 N-1: a pause that cannot be recorded is not sent, and the window says it is not trusted. */
    @Test fun aPauseThatCannotBeRecordedStopsNothing() = runBlocking<Unit> {
        val dir = java.nio.file.Files.createTempDirectory("quiet-ro").toFile()
        dir.setWritable(false, false)
        GuestQuiet.recordFile = File(dir, "sub/quiet.rec")
        try {
            val p = child()
            delay(100)
            var inside = ""
            var broken: String? = null
            GuestQuiet.hold(5_000, allowSpawn = { false }) { w -> inside = state(p); broken = w.broken }
            assertTrue("not paused without a record ($inside)", inside != "T")
            assertTrue(broken != null)
        } finally {
            GuestQuiet.recordFile = null
            dir.setWritable(true, true)
            dir.deleteRecursively()
        }
    }

    /** Critic F4 R3 NS-3: the record forgets by pid and start time; an older line of a reused pid stays. */
    @Test fun aReusedPidKeepsItsOlderLine() = runBlocking<Unit> {
        val rec = File.createTempFile("quiet", ".rec").apply { deleteOnExit() }
        GuestQuiet.recordFile = rec
        try {
            val p = child()
            delay(100)
            val pid = pids.getValue(p)
            rec.writeText("$pid 1\n")
            GuestQuiet.hold(5_000, allowSpawn = { false }) { }
            assertTrue(state(p) != "T")
            assertEquals(listOf("$pid 1"), rec.readLines().filter { it.isNotBlank() })
        } finally {
            GuestQuiet.recordFile = null
            rec.delete()
        }
    }

    /** Critic F4 R3 N-1: the start-up sweep confirms its resumes; a line whose resume did not take stays. */
    @Test fun theLeftoverSweepKeepsALineWhoseResumeDidNotTake() {
        val rec = File.createTempFile("quiet", ".rec").apply { deleteOnExit() }
        GuestQuiet.recordFile = rec
        val real = GuestQuiet.signal
        try {
            val p = child()
            Thread.sleep(100)
            val pid = pids.getValue(p)
            real("STOP", listOf(pid))
            repeat(40) { if (state(p) != "T") Thread.sleep(25) }
            rec.writeText("$pid ${GuestQuiet.readRow(pid)!!.start}\n424242 1\n")
            GuestQuiet.signal = { sig, list -> if (sig != "CONT") real(sig, list) }
            GuestQuiet.resumeLeftovers()
            assertEquals("T", state(p))
            assertEquals("the stale line left, the still-paused one stayed", listOf("$pid ${GuestQuiet.readRow(pid)!!.start}"),
                rec.readLines().filter { it.isNotBlank() })
            GuestQuiet.signal = real
            GuestQuiet.resumeLeftovers()
            assertTrue(state(p) != "T")
            assertFalse(rec.exists() && rec.readLines().any { it.isNotBlank() })
        } finally {
            GuestQuiet.signal = real
            GuestQuiet.recordFile = null
        }
    }
}
