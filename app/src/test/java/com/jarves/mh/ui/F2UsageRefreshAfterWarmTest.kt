package com.jarves.mh.ui

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.runtime.AgyWarmSession
import com.jarves.mh.ui.agy.AgyReportCache
import java.io.File
import java.util.Collections
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * F2 (critic S8): warm reuse parks agy after every successful turn, so the after-turn /usage refresh was skipped every
 * time (no second agy beside the idle one) and the header gauge only moved on a tap. The refresh it owes now runs once
 * the parked agy has ended idle. The real view model, bridge and VmRunHost; the report is a real child process, counted.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class F2UsageRefreshAfterWarmTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val reports = Collections.synchronizedList(mutableListOf<Process>())
    private val warms = mutableListOf<Process>()
    @Volatile private var now = 9_000_000L
    private val settle0 = VmRunHost.afterTurnSettleMs
    private val poll0 = VmRunHost.afterTurnPollMs

    @Before fun setUp() {
        AgyReportCache.shared.clear()
        AgyReportCache.sharedClock = { now }
        VmRunHost.afterTurnSettleMs = 0
        VmRunHost.afterTurnPollMs = 20
    }

    @After fun tearDown() {
        (reports + warms).forEach { runCatching { it.destroyForcibly() } }
        AgyReportCache.shared.clear()
        AgyReportCache.sharedClock = System::currentTimeMillis
        VmRunHost.afterTurnSettleMs = settle0
        VmRunHost.afterTurnPollMs = poll0
    }

    private fun pump() {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20))
        Thread.sleep(20)
    }

    private fun pumpUntil(what: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 15_000
        while (!cond() && System.currentTimeMillis() < deadline) pump()
        assertTrue(what, cond())
    }

    private fun parkWarm(vm: MainViewModel): AgyWarmSession {
        val p = ProcessBuilder("sh", "-c", "sleep 30").start().also { warms += it }
        val out = File.createTempFile("agy-warm", ".out").apply { deleteOnExit() }
        return AgyWarmSession("k".repeat(64), p, out, 0L, "conv-1").also { vm.antigravityRuntime.warmPool.park(it) }
    }

    private fun agyTurn(vm: MainViewModel) {
        runBlocking {
            vm.antigravityRuntime.startSession("p1", "proj", ProjectKind.entries.first(), "salut", emptyList(), ProviderProfile(ProviderKind.ANTHROPIC))
        }
        pump()
    }

    @Test fun theSkippedRefreshRunsOnceTheWarmAgyHasEndedIdle() {
        val vm = MainViewModel(app)
        vm.antigravityRuntime.reportLauncher = { _, _, out ->
            ProcessBuilder("sh", "-c", "printf 'gemini-3-pro\\t42 %%\\n'").redirectOutput(out).start().also { reports += it }
        }
        val account = vm.preferences.antigravityAccountEmail
        val done = VmRunHost.afterTurnRefreshesDone
        val d0 = done.get()
        val warm = parkWarm(vm)

        agyTurn(vm)
        pumpUntil("the after-turn refresh finished") { done.get() >= d0 + 1 }
        assertEquals("no report beside the parked agy", 0, reports.size)
        assertTrue("the warm agy is still parked", vm.antigravityRuntime.warmParked())

        warm.lastUsedAtMillis = 0
        vm.antigravityRuntime.warmPool.expireIfIdle(warm) // its idle timer fires
        pumpUntil("the owed refresh finished") { done.get() >= d0 + 2 }
        assertEquals("one report, once the warm agy is gone", 1, reports.size)
        assertTrue("the warm agy had ended before the report", !warm.process.isAlive)
        assertTrue(AgyReportCache.shared.shown("usage", account) is AgyReportCache.Answer.Rows)

        // Nothing owed any more: another idle end starts no report.
        now += AgyReportCache.TTL_MS * 2
        val again = parkWarm(vm)
        again.lastUsedAtMillis = 0
        vm.antigravityRuntime.warmPool.expireIfIdle(again)
        repeat(30) { pump() }
        assertEquals("no refresh without a skipped one", d0 + 2, done.get())
        assertEquals(1, reports.size)
    }
}
