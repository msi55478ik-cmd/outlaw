package com.jarves.mh.harness

import com.jarves.mh.harness.ReviewWatchdog.Kind
import com.jarves.mh.runtime.ProcessActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** N-M1: a long command that works is never called stalled. */
class ReviewWatchdogFL1Test {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun knownLongCommandsAreWatchedAfter180s() {
        listOf("npm install", "cd app && ./gradlew assembleDebug", "pip install -r requirements.txt", "cargo build --release",
            "go build ./...", "apt-get install -y curl", "pnpm i", "yarn", "python3 -m pytest", "git clone https://x/y").forEach {
            assertEquals(it, Kind.LONG_COMMAND, ReviewWatchdog.classify("Bash", it))
            assertEquals(180_000L, ReviewWatchdog.thresholdMs(ReviewWatchdog.classify("Bash", it)))
        }
    }

    @Test fun otherCommandsWait120sAndUnknownToolsWait45s() {
        assertEquals(Kind.COMMAND, ReviewWatchdog.classify("Bash", "rm -rf dist && ls"))
        assertEquals(120_000L, ReviewWatchdog.thresholdMs(Kind.COMMAND))
        assertEquals(Kind.WAIT, ReviewWatchdog.classify("Browser", "open page"))
        assertEquals(45_000L, ReviewWatchdog.thresholdMs(Kind.WAIT))
        assertEquals(Kind.SAFE, ReviewWatchdog.classify("Write", "src/a.kt"))
        // "npmrc" or "my-go-tool" are not npm or go.
        assertEquals(Kind.COMMAND, ReviewWatchdog.classify("Bash", "cat .npmrc && my-go-tool"))
    }

    @Test fun cpuActivityOrALongProcessKeepsTheWatchQuiet() {
        val t = ReviewWatchdog.Tracker(120_000L, startMs = 0)
        var now = 0L
        var ticks = 1_000L
        // Two minutes of a busy tree: never stalled.
        repeat(12) { now += 15_000; ticks += 300; assertFalse(t.observe(now, ticks, longProcessAlive = false)) }
        // A long process alive but idle (npm waiting on slow 4G): never stalled.
        repeat(12) { now += 15_000; assertFalse(t.observe(now, ticks, longProcessAlive = true)) }
        // True silence: flagged only after 120 s with an idle tree.
        var flaggedAt = -1L
        repeat(10) { now += 15_000; if (t.observe(now, ticks + 2, longProcessAlive = false) && flaggedAt < 0) flaggedAt = now }
        assertTrue(flaggedAt > 0)
        assertEquals(360_000L + 120_000L, flaggedAt)
    }

    @Test fun longCommandWithAnIdleTree_isStalledAfter180s() {
        // R2-M1: `git commit` held for consent never spawns git: the tree stays idle.
        listOf("npm test", "git commit -m x", "python3 x.py", "curl https://x").forEach { cmd ->
            val threshold = ReviewWatchdog.thresholdMs(ReviewWatchdog.classify("Bash", cmd))!!
            val t = ReviewWatchdog.Tracker(threshold, startMs = 0)
            var now = 0L
            var flaggedAt = -1L
            repeat(20) { now += 15_000; if (t.observe(now, 500L, longProcessAlive = false) && flaggedAt < 0) flaggedAt = now }
            assertEquals(cmd, 180_000L, flaggedAt)
        }
    }

    @Test fun anIdleLongProcess_isGivenGrace_butNeverSpinsForever() {
        val t = ReviewWatchdog.Tracker(180_000L, startMs = 0)
        var now = 0L
        var flaggedAt = -1L
        while (now < 30 * 60_000L) { now += 15_000; if (t.observe(now, 500L, longProcessAlive = true) && flaggedAt < 0) flaggedAt = now }
        assertTrue("$flaggedAt", flaggedAt > ReviewWatchdog.LONG_ALIVE_GRACE_MS && flaggedAt <= ReviewWatchdog.LONG_ALIVE_GRACE_MS + 180_000L)
        // A real build keeps using CPU: never flagged before the R3-M2 hard cap.
        val b = ReviewWatchdog.Tracker(180_000L, startMs = 0)
        var ticks = 0L
        now = 0L
        while (now < ReviewWatchdog.BUSY_CAP_MS - 15_000) { now += 15_000; ticks += 200; assertFalse(b.observe(now, ticks, longProcessAlive = true)) }
    }

    @Test fun unreadableProcFallsBackToSilenceAlone() {
        val t = ReviewWatchdog.Tracker(45_000L, startMs = 0)
        assertFalse(t.observe(30_000, null, false))
        assertTrue(t.observe(45_000, null, false))
    }

    @Test fun longProcessNames() {
        assertTrue(ReviewWatchdog.runsLongProcess(setOf("proot", "antigravity", "bash", "node")))
        assertTrue(ReviewWatchdog.runsLongProcess(setOf("java")))
        assertFalse(ReviewWatchdog.runsLongProcess(setOf("proot", "antigravity", "bash", "sleep")))
    }

    @Test fun procTreeSumsDescendantsOnly() {
        val proc = tmp.newFolder("proc")
        fun stat(pid: Int, name: String, ppid: Int, u: Long, s: Long) {
            File(proc, "$pid").mkdirs()
            File(proc, "$pid/stat").writeText("$pid ($name) S $ppid 1 1 0 -1 4194560 0 0 0 0 $u $s 0 0 20 0 1 0 100 0 0")
        }
        stat(10, "proot", 1, 5, 5)
        stat(11, "antigravity", 10, 100, 20)
        stat(12, "bash", 11, 1, 1)
        stat(13, "node (npm)", 12, 400, 50) // a name with spaces and parentheses
        stat(20, "other", 1, 9_999, 9_999)
        val sample = ProcessActivity.sample(10, proc)!!
        assertEquals(10L + 120 + 2 + 450, sample.cpuTicks)
        assertEquals(4, sample.processCount)
        assertTrue("node (npm)" in sample.names)
        assertNull(ProcessActivity.sample(99, proc))
    }
}
