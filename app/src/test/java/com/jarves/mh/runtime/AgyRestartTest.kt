package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v2j (critic R1 S1/S4/S8): one restart for a fresh connection, end to end on a fake /proc — off the caller's thread,
 * SIGTERM then SIGKILL for what is still there, the survivor line, the next launch's wait, and never a process born after
 * the request (a turn starting meanwhile keeps its fresh agy).
 */
class AgyRestartTest {
    private fun proc(root: File, pid: Int, argv: List<String>, start: Long, env: List<String> = listOf(AgyProcessReaper.MARKER)) {
        File(root, "$pid").mkdirs()
        File(root, "$pid/cmdline").writeBytes(argv.joinToString("\u0000", postfix = "\u0000").toByteArray())
        File(root, "$pid/stat").writeText("$pid (agy) S 1 $pid $pid 0 -1 0 0 0 0 0 0 0 0 0 20 0 1 0 $start 0 0")
        File(root, "$pid/environ").writeBytes(env.joinToString("\u0000", postfix = "\u0000").toByteArray())
        File(root, "$pid/status").writeText("Uid:\t10123\t10123\t10123\t10123\n")
    }

    @Test fun termThenKill_survivorsSaid_newbornsSpared_nextLaunchWaits() {
        val root = Files.createTempDirectory("proc").toFile()
        try {
            // The cut-off is one tick after the newest process alive at the request (901 → 902), on the processes' own clock.
            proc(root, 100, listOf("/root/.local/bin/agy", "-p"), 900) // ends on SIGTERM
            proc(root, 101, listOf("[daemon]"), 901) // ignores SIGTERM, ends on SIGKILL
            val signals = mutableListOf<Pair<Int, Int>>()
            val reaper = AgyProcessReaper(root, selfPid = 7, selfUid = 10123) { pid, sig ->
                signals += pid to sig
                if (sig == AgyProcessReaper.SIGKILL || pid == 100) File(root, "$pid").deleteRecursively()
            }
            val lines = mutableListOf<String>()
            var now = 0L
            var queued: Runnable? = null
            var dns = 0
            val restart = AgyRestart(
                reaper,
                log = { lines += it },
                beforeSnapshot = { dns++ },
                startThread = { queued = it },
                sleep = { now += it },
                clock = { now },
            )
            restart.request("network retry", warmDiscarded = true)
            assertEquals("the caller's thread did nothing yet", 0, signals.size)
            assertEquals(false, restart.awaitPending(timeoutMillis = 10))
            // A turn starts meanwhile: its fresh agy is born after the request and must survive it.
            proc(root, 102, listOf("/root/.local/bin/agy", "-p"), 902)
            queued!!.run()
            assertEquals(1, dns)
            assertEquals(listOf(100 to 15, 101 to 15, 101 to 9), signals)
            assertTrue(File(root, "102").exists())
            assertEquals("agy restarted for a fresh connection (network retry): warm=ended, processes=2 (argv=1 marker=1: agy -p, [daemon])", lines[0])
            assertEquals("agy restart check: all 2 process(es) gone", lines[1])
            assertTrue("the next launch no longer waits", restart.awaitPending(timeoutMillis = 10))
        } finally { root.deleteRecursively() }
    }

    /** Critic R3 N4: a second restart request never hides the first one from the next launch's wait. */
    @Test fun theNextLaunchWaitsForEveryPendingRestart() {
        val root = Files.createTempDirectory("proc").toFile()
        try {
            val reaper = AgyProcessReaper(root, selfPid = 7, selfUid = 10123) { _, _ -> }
            val queued = mutableListOf<Runnable>()
            val restart = AgyRestart(reaper, log = {}, startThread = { queued += it }, sleep = {}, clock = System::currentTimeMillis)
            restart.request("network change", warmDiscarded = false)
            restart.request("network retry", warmDiscarded = false)
            queued[1].run()
            assertEquals("the first is still running", false, restart.awaitPending(timeoutMillis = 20))
            queued[0].run()
            assertTrue(restart.awaitPending(timeoutMillis = 20))
        } finally { root.deleteRecursively() }
    }

    /** Critic R3 S1: when the stale socket's owner is spared or gone, the journal says which. */
    @Test fun theStaleSocketsOwnerVerdictIsLogged() {
        val root = Files.createTempDirectory("proc").toFile()
        try {
            proc(root, 300, listOf("/root/.local/bin/agy"), 900, env = listOf(AgyProcessReaper.AUTH_MARKER)) // a sign-in run
            File(root, "net").mkdirs()
            File(root, "net/tcp").writeText(
                "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode\n" +
                    "   0: 40F1890A:EA9C 0473D9AC:01BB 01 00000000:00000000 00:00000000 00000000 10123 0 4242 1\n",
            )
            File(root, "300/fd").mkdirs()
            Files.createSymbolicLink(File(root, "300/fd/3").toPath(), File("socket:[4242]").toPath())
            val lines = mutableListOf<String>()
            AgyRestart(AgyProcessReaper(root, selfPid = 7, selfUid = 10123) { _, _ -> }, log = { lines += it }, startThread = { it.run() }, sleep = {}, clock = { 0L })
                .request("network retry", warmDiscarded = false, staleSocket = SocketEnds("10.137.241.64", 60060, "172.217.115.4:443"))
            assertTrue(lines.toString(), lines.contains("stale socket 10.137.241.64:60060 -> 172.217.115.4:443: owner pid 300 (sign-in, spared)"))
        } finally { root.deleteRecursively() }
    }

    @Test fun aProcessThatOutlivesSigkillIsNamed() {
        val root = Files.createTempDirectory("proc").toFile()
        try {
            proc(root, 200, listOf("/root/.local/bin/agy"), 900)
            val reaper = AgyProcessReaper(root, selfPid = 7, selfUid = 10123) { _, _ -> } // nothing ever dies (zombie / D state)
            val lines = mutableListOf<String>()
            var now = 0L
            AgyRestart(reaper, log = { lines += it }, startThread = { it.run() }, sleep = { now += it }, clock = { now })
                .request("network change", warmDiscarded = false)
            assertEquals("agy restart check: 1 process(es) still alive after SIGKILL: agy(argv)", lines.last())
        } finally { root.deleteRecursively() }
    }
}
