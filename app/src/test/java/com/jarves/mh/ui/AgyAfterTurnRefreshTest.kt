package com.jarves.mh.ui

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.ui.agy.AgyReportCache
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
 * Critic R3 S2: the after-turn /usage refresh, through the real path: the real view model, its real agy bridge and
 * VmRunHost's collector. Robolectric: agy is not installed, so each turn is announced and ends (SessionFailed) right
 * away, which is « a turn ended ». The report's process is a real child (`sh` printing one row), counted.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AgyAfterTurnRefreshTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val reports = Collections.synchronizedList(mutableListOf<Process>())
    @Volatile private var now = 5_000_000L
    private val settle0 = VmRunHost.afterTurnSettleMs
    private val poll0 = VmRunHost.afterTurnPollMs

    @Before fun setUp() {
        AgyReportCache.shared.clear()
        AgyReportCache.sharedClock = { now }
        VmRunHost.afterTurnSettleMs = 0
        VmRunHost.afterTurnPollMs = 20
    }

    @After fun tearDown() {
        reports.forEach { runCatching { it.destroyForcibly() } }
        AgyReportCache.shared.clear()
        AgyReportCache.sharedClock = System::currentTimeMillis
        VmRunHost.afterTurnSettleMs = settle0
        VmRunHost.afterTurnPollMs = poll0
    }

    /**
     * The refresh runs on the main dispatcher: its gate poll is a `delay`, which only resumes when Robolectric's main clock
     * moves, so virtual time moves with real time here (the side call's agy is a real process on a real clock).
     */
    private fun pump() {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20))
        Thread.sleep(20)
    }

    private fun pumpUntil(what: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 15_000
        while (!cond() && System.currentTimeMillis() < deadline) pump()
        assertTrue(what, cond())
    }

    /** A stretch with no turn (only « nothing before any turn » uses it; the turns' checks wait on the refresh's end). */
    private fun settle() = repeat(60) { pump() }

    private fun agyTurn(vm: MainViewModel) {
        runBlocking {
            vm.antigravityRuntime.startSession("p1", "proj", ProjectKind.entries.first(), "salut", emptyList(), ProviderProfile(ProviderKind.ANTHROPIC))
        }
        pump()
    }

    @Test fun usageIsRefreshedOnceAfterAnAgyTurnAndAtMostOnceAMinute() {
        val vm = MainViewModel(app)
        vm.antigravityRuntime.reportLauncher = { _, _, out ->
            ProcessBuilder("sh", "-c", "printf 'gemini-3-pro\\t42 %%\\n'").redirectOutput(out).start().also { reports += it }
        }
        val account = vm.preferences.antigravityAccountEmail
        val done = VmRunHost.afterTurnRefreshesDone
        val d0 = done.get()
        settle()
        assertEquals("no report before any turn", 0, reports.size)
        assertEquals("no refresh before any turn", d0, done.get())

        // Critic R4 N4: each check waits for that turn's refresh to have FINISHED (it reused the fresh answer or ran agy),
        // not for a stretch of real time; the minute is stepped with the cache's injectable clock.
        agyTurn(vm)
        pumpUntil("the refresh after the first turn finished") { done.get() >= d0 + 1 }
        assertEquals("exactly one agy for that turn", 1, reports.size)
        assertTrue(AgyReportCache.shared.shown("usage", account) is AgyReportCache.Answer.Rows)

        now += 10_000
        agyTurn(vm)
        pumpUntil("the refresh after the second turn finished") { done.get() >= d0 + 2 }
        assertEquals("a second turn within the minute starts no agy", 1, reports.size)

        now += AgyReportCache.TTL_MS
        agyTurn(vm)
        pumpUntil("the refresh after the third turn finished") { done.get() >= d0 + 3 }
        assertEquals("a turn a minute later refreshes again", 2, reports.size)
    }

    /** Critic R4 S1: the chat title / auto-review agy call still running after the turn: the refresh waits for it. */
    @Test fun theAfterTurnRefreshWaitsForTheChatsOwnSideCall() {
        val vm = MainViewModel(app)
        val sides = Collections.synchronizedList(mutableListOf<Process>())
        val sideEnded = java.util.concurrent.atomic.AtomicLong(0)
        val reportStarted = java.util.concurrent.atomic.AtomicLong(0)
        vm.antigravityRuntime.reportLauncher = { _, _, out ->
            reportStarted.compareAndSet(0, System.nanoTime())
            ProcessBuilder("sh", "-c", "printf 'gemini-3-pro\\t42 %%\\n'").redirectOutput(out).start().also { reports += it }
        }
        vm.antigravityRuntime.sideLauncher = { _, _, out ->
            ProcessBuilder("sh", "-c", "sleep 1; printf '%s\\n' '{\"event\":\"result\",\"result\":{\"status\":\"SUCCESS\",\"response\":\"Titre\"}}'")
                .redirectOutput(out).start().also { p -> sides += p; Thread { p.waitFor(); sideEnded.set(System.nanoTime()) }.apply { isDaemon = true }.start() }
        }
        val account = vm.preferences.antigravityAccountEmail
        val done0 = VmRunHost.afterTurnRefreshesDone.get()
        val title = Thread { runBlocking { runCatching { vm.antigravityRuntime.sideQuery("p1", "proj", "Un titre ?", null) } } }.apply { start() }
        pumpUntil("the title's agy started") { sides.size == 1 }
        agyTurn(vm)
        pumpUntil("the after-turn refresh finished") { VmRunHost.afterTurnRefreshesDone.get() > done0 }
        title.join(10_000)
        assertEquals("one report agy", 1, reports.size)
        assertTrue("it started only after the title's agy had exited", reportStarted.get() >= sideEnded.get() && sideEnded.get() > 0)
        assertTrue(AgyReportCache.shared.shown("usage", account) is AgyReportCache.Answer.Rows)
    }
}
