package com.jarves.mh.runtime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.agy.AgyReportCache
import com.jarves.mh.v2arch.coordinator.TelemetryHub
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Critic R4 S1: one agy at a time in the bridge. The app's own agy side calls (chat title, auto-review, summary) and the
 * key/sign-in hello count as « agy busy » like a turn: a /usage report does not start beside them, starting one stops a
 * running report (not kept as a failure), and the after-turn refresh runs once they have ended. Real bridge; each agy is
 * a real counted child process (`sleep` for a report that would hang, `sh` printing agy's stream-json for a side call).
 * A watcher samples every few ms that a report child and a side child are never alive together.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AgyOneAtATimeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val bridge = AntigravityRuntimeBridge(context, { "gemini-3-pro" }, { "high" }, { null }, { _, _ -> })
    private val reports = Collections.synchronizedList(mutableListOf<Process>())
    private val sides = Collections.synchronizedList(mutableListOf<Process>())
    private val reportStartedAt = Collections.synchronizedList(mutableListOf<Long>())
    private val sideEndedAt = AtomicLong(0)
    private val overlap = AtomicBoolean(false)
    @Volatile private var watching = true
    private val watcher = Thread {
        while (watching) {
            if (synchronized(reports) { reports.any { it.isAlive } } && synchronized(sides) { sides.any { it.isAlive } }) overlap.set(true)
            Thread.sleep(2)
        }
    }.apply { isDaemon = true }

    /** The first report hangs (as agy can), later ones answer one row at once. */
    private val reportRuns = AtomicInteger()

    /** The side call's agy (default: answers a title after 1 s); F2 tests swap in a failing or silent one. */
    @Volatile private var sideScript = "sleep 1; printf '%s\\n' '{\"event\":\"result\",\"result\":{\"status\":\"SUCCESS\",\"response\":\"Titre\"}}'"

    /** F2: whether the side agy had finished its own clean-up (its SIGTERM handler) when each report agy launched. */
    private val sideCleanedAtReportStart = Collections.synchronizedList(mutableListOf<Boolean>())
    private val sideAliveAtReportStart = Collections.synchronizedList(mutableListOf<Boolean>())
    private val cleaned = java.io.File.createTempFile("agy-side-cleaned", ".mark").also { it.delete() }

    @Before fun setUp() {
        TelemetryHub.clear()
        bridge.reportLauncher = { _, _, out ->
            val script = if (reportRuns.incrementAndGet() == 1) "sleep 60" else "printf 'gemini-3-pro\\t42 %%\\n'"
            reportStartedAt += System.nanoTime()
            sideCleanedAtReportStart += cleaned.exists()
            sideAliveAtReportStart += synchronized(sides) { sides.any { it.isAlive } }
            ProcessBuilder("sh", "-c", script).redirectOutput(out).start().also { reports += it }
        }
        bridge.sideLauncher = { _, _, out ->
            ProcessBuilder("sh", "-c", sideScript)
                .redirectOutput(out).start().also { p ->
                    sides += p
                    // android.jar's Process has no onExit(): a daemon thread notes when the side call's agy exited.
                    Thread { p.waitFor(); sideEndedAt.set(System.nanoTime()) }.apply { isDaemon = true }.start()
                }
        }
        watcher.start()
    }

    @After fun tearDown() {
        watching = false
        reports.forEach { runCatching { it.destroyForcibly() } }
        sides.forEach { runCatching { it.destroyForcibly() } }
        cleaned.delete()
        TelemetryHub.clear()
    }

    private fun alive(list: List<Process>) = synchronized(list) { list.count { it.isAlive } }

    private fun waitFor(what: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!cond() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue(what, cond())
    }

    private suspend fun title() = bridge.sideQuery("p1", "proj", "Un titre ?", null)

    @Test fun aSideCallStopsTheRunningReportBeforeItsOwnAgyStarts() = runBlocking {
        val report = async(Dispatchers.IO) { runCatching { bridge.slashReport("usage") } }
        waitFor("the report's agy started") { alive(reports) == 1 }
        val side = async(Dispatchers.IO) { title() }
        waitFor("the side call's agy started") { sides.size == 1 }
        assertEquals("no report agy is alive once the side call's agy started", 0, alive(reports))
        assertTrue("the report says it was stopped, not failed", report.await().exceptionOrNull() is AgyReportPreempted)
        assertEquals("Titre", side.await().text)
        assertFalse("a report and a side call never ran together", overlap.get())
    }

    @Test fun noReportStartsWhileASideCallRunsAndTheRefreshRunsOnceItEnded() = runBlocking {
        reportRuns.set(1) // the report answers at once
        val cache = AgyReportCache { 1_000_000L }
        val side = async(Dispatchers.IO) { title() }
        waitFor("the side call's agy started") { alive(sides) == 1 }
        val refresh = async(Dispatchers.IO) {
            cache.whenIdle("usage", "a@x", bridge::agyBusy, pollMs = 20) { AgySlash.reportRows(bridge.slashReport("usage")) }
        }
        Thread.sleep(300)
        assertEquals("no report agy while the side call runs", 0, reports.size)
        assertNull("nothing shown yet, nothing kept", cache.shown("usage", "a@x"))
        side.await()
        assertTrue("the refresh answered once the side call ended", refresh.await() is AgyReportCache.Answer.Rows)
        assertEquals("one report agy", 1, reports.size)
        assertTrue("it started after the side call's agy had exited", sideEndedAt.get() > 0 && reportStartedAt.single() >= sideEndedAt.get())
        assertFalse("a report and a side call never ran together", overlap.get())
    }

    @Test fun aRefreshStoppedByASideCallIsNotCachedAsFailedAndRunsAgainAfterIt() = runBlocking {
        val cache = AgyReportCache { 1_000_000L }
        val refresh = async(Dispatchers.IO) {
            cache.whenIdle("usage", "a@x", bridge::agyBusy, pollMs = 20) { AgySlash.reportRows(bridge.slashReport("usage")) }
        }
        waitFor("the refresh's agy started") { alive(reports) == 1 }
        val side = async(Dispatchers.IO) { title() }
        waitFor("the side call's agy started") { sides.size == 1 }
        assertEquals(0, alive(reports))
        assertNull("the stopped report is not kept as « failed »", cache.shown("usage", "a@x"))
        side.await()
        assertTrue(refresh.await() is AgyReportCache.Answer.Rows)
        assertEquals("stopped once, then one run after the side call", 2, reports.size)
        assertTrue(sideEndedAt.get() > 0 && reportStartedAt.last() >= sideEndedAt.get())
        assertFalse("a report and a side call never ran together", overlap.get())
    }

    @Test fun theHelloCountsAsBusyAndStopsARunningReport() = runBlocking {
        val report = async(Dispatchers.IO) { runCatching { bridge.slashReport("usage") } }
        waitFor("the report's agy started") { alive(reports) == 1 }
        // Robolectric: agy is not installed, so the hello ends right away, but only after the report was stopped.
        runCatching { bridge.hello() }
        assertEquals("the hello stopped the report", 0, alive(reports))
        assertTrue(report.await().exceptionOrNull() is AgyReportPreempted)
        assertFalse("not busy once the hello ended", bridge.agyBusy())
    }

    /**
     * F2 (pill critic R5 S2): a side agy that takes a moment to go after SIGTERM (as PRoot does while it takes agy's
     * children down): its handler sleeps 0.3 s, then leaves a mark and exits. The side call must wait for it before it
     * gives the busy gate back; the waiting refresh's report then launches only once the mark is there and the side
     * agy is gone. Before F2 the failure and timeout paths sent SIGKILL at once (the handler never ran) and opened
     * the gate while that agy was still exiting.
     */
    private fun slowToGo(answer: String) =
        "trap 'sleep 0.3; : > ${cleaned.path}; exit 0' TERM; $answer while :; do sleep 0.05; done"

    private fun theReportWaitsForTheSideAgyToBeGone(sideCall: suspend () -> Unit) = runBlocking {
        reportRuns.set(1) // the report answers at once
        val cache = AgyReportCache { 1_000_000L }
        val side = async(Dispatchers.IO) { runCatching { sideCall() } }
        waitFor("the side call's agy started") { alive(sides) == 1 }
        val refresh = async(Dispatchers.IO) {
            cache.whenIdle("usage", "a@x", bridge::agyBusy, pollMs = 5) { AgySlash.reportRows(bridge.slashReport("usage")) }
        }
        assertTrue("the side call failed", side.await().isFailure)
        assertTrue(refresh.await() is AgyReportCache.Answer.Rows)
        assertEquals("one report agy", 1, reports.size)
        assertEquals("the side agy had finished going when the report launched", listOf(true), sideCleanedAtReportStart.toList())
        assertEquals("and was no longer alive", listOf(false), sideAliveAtReportStart.toList())
        assertFalse("a report and a side call never ran together", overlap.get())
    }

    @Test fun aFailedSideCallGivesTheGateBackOnlyOnceItsAgyIsGone() {
        sideScript = slowToGo("printf '%s\\n' '{\"event\":\"result\",\"result\":{\"status\":\"ERROR\",\"error\":\"quota\"}}';")
        theReportWaitsForTheSideAgyToBeGone { title() }
    }

    @Test fun aTimedOutSideCallGivesTheGateBackOnlyOnceItsAgyIsGone() {
        sideScript = slowToGo("")
        theReportWaitsForTheSideAgyToBeGone { bridge.sideQuery("p1", "proj", "Un titre ?", null, timeoutMillis = 400) }
    }

    /** Critic N2: the hello (account check after a sign-in) runs the same slow-to-go agy as the side calls above. */
    private fun helloRunsTheSideScript() {
        bridge.helloLauncher = { _, _, out ->
            ProcessBuilder("sh", "-c", sideScript)
                .redirectOutput(out).start().also { p ->
                    sides += p
                    Thread { p.waitFor(); sideEndedAt.set(System.nanoTime()) }.apply { isDaemon = true }.start()
                }
        }
    }

    @Test fun aFailedHelloGivesTheGateBackOnlyOnceItsAgyIsGone() {
        sideScript = slowToGo("printf '%s\\n' '{\"event\":\"result\",\"result\":{\"status\":\"ERROR\",\"error\":\"quota\"}}';")
        helloRunsTheSideScript()
        theReportWaitsForTheSideAgyToBeGone { bridge.hello() }
        assertTrue(sideEndedAt.get() > 0)
    }

    @Test fun aTimedOutHelloGivesTheGateBackOnlyOnceItsAgyIsGone() {
        sideScript = slowToGo("")
        helloRunsTheSideScript()
        theReportWaitsForTheSideAgyToBeGone { bridge.hello(timeoutMillis = 400) }
        assertTrue(sideEndedAt.get() > 0)
    }

    // ---- F2 (pill critic R5 S1): an idle warm agy parked after a turn is a second resident agy beside a report ----

    private fun parkWarm(): Process {
        val p = ProcessBuilder("sh", "-c", "sleep 60").start()
        val out = java.io.File.createTempFile("agy-warm", ".log")
        bridge.warmPool.park(com.jarves.mh.runtime.AgyWarmSession("k", p, out, 0L, "conv"))
        assertTrue("parked", bridge.warmParked())
        warms += p
        return p
    }
    private val warms = Collections.synchronizedList(mutableListOf<Process>())
    @After fun endWarms() { warms.forEach { runCatching { it.destroyForcibly() } } }

    @Test fun theAfterTurnRefreshStartsNoReportBesideAParkedWarmAgy() = runBlocking {
        reportRuns.set(1)
        val warm = parkWarm()
        val cache = AgyReportCache { 1_000_000L }
        val answer = cache.whenIdle("usage", "a@x", bridge::agyBusy, pollMs = 5) {
            AgySlash.reportRows(bridge.slashReport("usage", endsWarm = false))
        }
        assertEquals("no report agy beside the warm one", 0, reports.size)
        assertTrue("said as « skipped », not a failure of agy", (answer as? AgyReportCache.Answer.Failed)?.error is AgyReportSkipped)
        assertNull("nothing kept (the last rows, if any, stay as they were)", cache.shown("usage", "a@x"))
        assertTrue("the warm agy is kept for the next message", warm.isAlive && bridge.warmParked())
    }

    @Test fun aTapEndsTheParkedWarmAgyBeforeItsReportStarts() = runBlocking {
        reportRuns.set(1)
        val warm = parkWarm()
        val warmAliveAtLaunch = AtomicBoolean(true)
        val launcher = bridge.reportLauncher!!
        bridge.reportLauncher = { argv, dir, out -> warmAliveAtLaunch.set(warm.isAlive); launcher(argv, dir, out) }
        val rows = AgySlash.reportRows(bridge.slashReport("usage"))
        assertEquals(1, reports.size)
        assertFalse("the warm agy was gone when the report's agy launched", warmAliveAtLaunch.get())
        assertFalse(bridge.warmParked())
        assertTrue(rows.isNotEmpty())
    }

    /** Critic S1 (fix round): ending the parked agy (up to ~1.5 s here) no longer holds the gate the main thread reads. */
    @Test fun endingTheParkedAgyDoesNotHoldTheGate() = runBlocking {
        reportRuns.set(1)
        val p = ProcessBuilder("sh", "-c", "trap '' TERM; sleep 60").start()
        bridge.warmPool.park(com.jarves.mh.runtime.AgyWarmSession("k", p, java.io.File.createTempFile("agy-warm", ".log"), 0L, "conv"))
        warms += p
        val report = async(Dispatchers.IO) { bridge.slashReport("usage") }
        Thread.sleep(250) // the report is ending the warm agy now (stdin closed, then SIGTERM it ignores)
        val t0 = System.nanoTime()
        bridge.agyBusy()
        val ms = (System.nanoTime() - t0) / 1_000_000
        report.await()
        assertTrue("agyBusy waited $ms ms for the parked agy's shutdown", ms < 200)
        assertEquals("the report still ran once the warm agy was gone", 1, reports.size)
    }
}
