package com.jarves.mh.ui.glass

import com.jarves.mh.ui.theme.GlassTier
import com.jarves.mh.ui.theme.OutlawGlass.Verre
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassControllerTest {
    private val env = FakeGlassEnvironment()
    private val store = InMemoryGlassPrefsStore()
    private val log = RecordingGlassLog()
    private val c = GlassController(env, store, log)

    // DS-LEAD: the governor judges the jank budget (2 × 16.6 ms at 60 Hz); 45 ms frames are real jank, 30 ms are not.
    private fun slowWindows(n: Int, startMs: Long = 0) {
        var t = startMs
        while (t <= startMs + n * 3_000L) { c.onFrame(t, 45f, glassVisible = true); t += 16 }
    }

    @Test fun startsOnTheItelAsCompletAndLogsIt() {
        // beta2 « Auto »: battery unknown / ≥ 50 % = Complet (lens) on API 33.
        assertEquals(GlassTier.A_LENS, c.state.value.tier)
        assertEquals(Verre.EQUILIBRE, c.state.value.verre)
        assertEquals(Triple(null, GlassTier.A_LENS, GlassReason.AUTO_BATTERY_OK), log.changes.single())
    }

    @Test fun settingsPersistAndApply() {
        c.setVerre(Verre.TEINTE)
        assertEquals(GlassTier.TEINTE_SOLID, c.state.value.tier)
        assertEquals(Verre.TEINTE, store.load().verre)
        c.setVerre(Verre.CLAIR)
        assertEquals(GlassTier.A_LENS, c.state.value.tier)
        assertEquals(Verre.CLAIR, c.state.value.verre)
        c.setQuality(GlassQuality.ALLEGE)
        assertEquals(GlassTier.C_LOOK, c.state.value.tier)
        assertEquals(GlassQuality.ALLEGE, store.load().quality)
        c.setQuality(GlassQuality.COMPLET)
        assertEquals(GlassTier.A_LENS, c.state.value.tier)
        assertTrue(c.qualitySettings().completWarning)
    }

    @Test fun governorDropsOneTierForTheSessionAndNeverComesBack() {
        slowWindows(2)
        assertEquals(GlassTier.B_BLUR, c.state.value.tier) // A → B: exactly one tier
        assertEquals(GlassReason.GOVERNOR_DOWNGRADE, c.decisionNow.reason)
        // fast frames afterwards: no upgrade within the session
        var t = 7_000L
        while (t < 20_000L) { c.onFrame(t, 8f, true); t += 16 }
        assertEquals(GlassTier.B_BLUR, c.state.value.tier)
        // even a settings change keeps the floor
        c.setVerre(Verre.CLAIR)
        assertEquals(GlassTier.B_BLUR, c.state.value.tier)
        assertEquals(listOf(GlassTier.B_BLUR), c.sessionDowngrades)
        assertEquals(GlassTier.B_BLUR, log.changes.last().second)
        // more sustained jank drops the next tier
        slowWindows(2, startMs = 20_000L)
        assertEquals(GlassTier.C_LOOK, c.state.value.tier)
        assertEquals(listOf(GlassTier.B_BLUR, GlassTier.C_LOOK), c.sessionDowngrades)
    }

    @Test fun storedProbeIsUsedAndPowerSaveRefreshes() {
        env.env = GlassEnvironment(sdk = 34, totalRamMb = 8192)
        c.onProbeFinished(ProbeResult(10f))
        assertEquals(GlassTier.A_LENS, c.state.value.tier)
        env.env = env.env.copy(powerSave = true)
        c.refresh()
        assertEquals(GlassTier.C_LOOK, c.state.value.tier)
        env.env = env.env.copy(powerSave = false)
        c.refresh()
        assertEquals(GlassTier.A_LENS, c.state.value.tier) // power save is not the governor: it comes back
    }

    @Test fun highContrastShowsForcedTeinteInSettings() {
        env.env = env.env.copy(highContrastText = true)
        c.refresh()
        val s = c.verreSettings()
        assertTrue(s.forcedByHighContrast)
        assertEquals(GlassTier.TEINTE_SOLID, s.tier)
    }

    @Test fun lensFreezeOnlyOnTierA() {
        c.setLensFrozen(true)
        assertTrue(c.state.value.lensFrozen)
        c.setVerre(Verre.TEINTE)
        assertFalse(c.state.value.lensFrozen)
    }

    private class ManualFrames : FrameTimeSource {
        var emit: ((Long, Float) -> Unit)? = null
        var closed = false
        override fun start(onFrame: (Long, Float) -> Unit): AutoCloseable { emit = onFrame; return AutoCloseable { closed = true } }
    }

    @Test fun attachFeedsTheGovernorOnlyWhileGlassIsVisible() {
        // DS-LEAD jank budget = 2 frame budgets (33.2 ms at 60 Hz): 30 ms frames are healthy now, 45 ms are jank.
        val frames = ManualFrames()
        var visible = false
        c.attach(frames) { visible }
        var t = 0L
        while (t <= 6_000L) { frames.emit!!(t, 45f); t += 16 }
        assertEquals(GlassTier.A_LENS, c.state.value.tier) // not visible: ignored
        visible = true
        while (t <= 12_100L) { frames.emit!!(t, 45f); t += 16 }
        assertEquals(GlassTier.B_BLUR, c.state.value.tier)
    }

    @Test fun probeRunnerReportsP90After2sAndStops() {
        val frames = ManualFrames()
        val runner = GlassProbeRunner(frames)
        var got: ProbeResult? = null
        runner.start { got = it }
        var t = 0L
        var i = 0
        while (t < 1_990L) { frames.emit!!(t, if (i++ % 5 == 4) 20f else 8f); t += 16 }
        assertEquals(null, got)
        frames.emit!!(2_000L, 8f)
        assertEquals(20f, got!!.p90Ms, 0f) // 20 % of frames at 20 ms: p90 is slow
        assertTrue(frames.closed)
        frames.emit?.invoke(2_100L, 99f)
        assertEquals(20f, runner.result!!.p90Ms, 0f)
    }

    @Test fun cancelThenStartMeasuresAFresh2s() {
        val frames = ManualFrames()
        val runner = GlassProbeRunner(frames)
        var got: ProbeResult? = null
        runner.start { got = it }
        var t = 0L
        while (t < 1_500L) { frames.emit!!(t, 40f); t += 16 } // slow frames, then the probe is aborted
        runner.cancel()
        assertTrue(frames.closed)
        assertEquals(null, got)
        frames.closed = false
        t = 10_000L
        runner.start { got = it }
        frames.emit!!(t, 8f) // first frame after restart: must not complete on the old firstTs
        assertEquals(null, got)
        t += 16
        while (t < 11_990L) { frames.emit!!(t, 8f); t += 16 }
        assertEquals(null, got) // still under 2 s of new frames
        frames.emit!!(12_000L, 8f)
        assertEquals(8f, got!!.p90Ms, 0f) // only the new, fast frames count
        assertTrue(frames.closed)
    }

    @Test fun aStaleFrameAfterCancelIsIgnored() {
        val frames = ManualFrames()
        val runner = GlassProbeRunner(frames)
        var got: ProbeResult? = null
        runner.start { got = it }
        val stale = frames.emit!!
        stale(0L, 40f)
        runner.cancel()
        stale(5_000L, 40f) // queued before close(), delivered after cancel: must not re-seed firstTs
        runner.start { got = it }
        val fresh = frames.emit!!
        stale(9_000L, 40f) // still stale after the restart
        fresh(10_000L, 8f)
        fresh(11_000L, 8f)
        assertEquals(null, got) // a stale firstTs (5 000) would have completed here
        stale(12_500L, 40f)
        fresh(12_000L, 8f)
        assertEquals(8f, got!!.p90Ms, 0f) // a full fresh 2 s window, fresh frames only
    }
}
