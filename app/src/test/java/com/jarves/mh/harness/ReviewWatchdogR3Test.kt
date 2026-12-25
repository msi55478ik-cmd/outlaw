package com.jarves.mh.harness

import com.jarves.mh.runtime.ProcessActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** R3-M2: only the commands' CPU counts as work, and a hard cap ends any silent spin. */
class ReviewWatchdogR3Test {
    @get:Rule val tmp = TemporaryFolder()

    private fun stat(name: String, ppid: Int, ticks: Long, argv0: String? = null) =
        ProcessActivity.Stat(name, ppid, ticks, argv0)

    @Test fun busyTreeIsFlaggedAtTheHardCap() {
        val t = ReviewWatchdog.Tracker(ReviewWatchdog.LONG_COMMAND_SILENCE_MS, startMs = 0)
        var now = 0L
        var ticks = 0L
        var flaggedAt = -1L
        while (now < 30 * 60_000L) {
            now += ReviewWatchdog.CHECK_EVERY_MS
            ticks += 500
            if (t.observe(now, ticks, longProcessAlive = true) && flaggedAt < 0) flaggedAt = now
        }
        assertEquals(ReviewWatchdog.BUSY_CAP_MS, flaggedAt)
    }

    @Test fun capAlsoHoldsWhenProcIsUnreadable() {
        val t = ReviewWatchdog.Tracker(Long.MAX_VALUE, startMs = 1_000, capMs = 60_000)
        assertFalse(t.observe(30_000, null, longProcessAlive = true))
        assertTrue(t.observe(61_000, null, longProcessAlive = true))
    }

    @Test fun agyAndProotTicksAreNotWork() {
        // PRoot (10) → sh wrapper (11) → agy (12, named by the loader, argv0 "antigravity") → bash (13) → git (14, blocked: no CPU).
        val table = mapOf(
            10 to stat("proot", 1, 1_000),
            11 to stat("sh", 10, 3),
            12 to stat("libproot-loader", 11, 5_000, argv0 = "antigravity"),
            13 to stat("bash", 12, 2),
            14 to stat("git", 13, 1),
            20 to stat("other", 1, 9_999),
        )
        val sample = ProcessActivity.commands(table, 10)!!
        assertEquals(3L, sample.cpuTicks)
        assertEquals(2, sample.processCount)
        assertEquals(setOf("bash", "git"), sample.names)
        assertNull(ProcessActivity.commands(table, 99))
    }

    @Test fun rootTicksRisingWhileTheCommandIsIdle_isStalled() {
        val t = ReviewWatchdog.Tracker(ReviewWatchdog.COMMAND_SILENCE_MS, startMs = 0)
        var now = 0L
        var proot = 0L
        var agy = 0L
        var flaggedAt = -1L
        repeat(20) {
            now += ReviewWatchdog.CHECK_EVERY_MS
            proot += 40 // ptrace overhead
            agy += 60 // Go timers + the open HTTP/2 stream
            val table = mapOf(
                10 to stat("proot", 1, proot),
                12 to stat("antigravity", 10, agy),
                13 to stat("bash", 12, 2),
            )
            val sample = ProcessActivity.commands(table, 10)
            assertNotNull(sample)
            if (t.observe(now, sample!!.cpuTicks, ReviewWatchdog.runsLongProcess(sample.names)) && flaggedAt < 0) flaggedAt = now
        }
        assertEquals(ReviewWatchdog.COMMAND_SILENCE_MS, flaggedAt)
    }

    @Test fun aWorkingCommandUnderAgyKeepsTheWatchQuiet() {
        val table = mapOf(
            10 to stat("proot", 1, 10),
            12 to stat("antigravity", 10, 10),
            13 to stat("bash", 12, 1),
            14 to stat("node", 13, 4_000, argv0 = "npm"),
        )
        val sample = ProcessActivity.commands(table, 10)!!
        assertEquals(4_001L, sample.cpuTicks)
        assertTrue(ReviewWatchdog.runsLongProcess(sample.names))
    }

    @Test fun readsTheFakeProcTableFromDisk() {
        val proc = tmp.newFolder("proc")
        fun write(pid: Int, name: String, ppid: Int, u: Long, argv0: String? = null) {
            File(proc, "$pid").mkdirs()
            File(proc, "$pid/stat").writeText("$pid ($name) S $ppid 1 1 0 -1 4194560 0 0 0 0 $u 0 0 0 20 0 1 0 100 0 0")
            argv0?.let { File(proc, "$pid/cmdline").writeText("/opt/agy/$it\u0000-p\u0000hi\u0000") }
        }
        write(10, "proot", 1, 500)
        write(12, "loader", 10, 900, argv0 = "antigravity")
        write(13, "bash", 12, 7)
        val sample = ProcessActivity.sampleCommands(10, proc)!!
        assertEquals(7L, sample.cpuTicks)
        assertEquals(1407L, ProcessActivity.sample(10, proc)!!.cpuTicks)
    }
}
