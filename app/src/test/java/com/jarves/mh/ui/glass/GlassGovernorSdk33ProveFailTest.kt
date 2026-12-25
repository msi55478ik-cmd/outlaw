package com.jarves.mh.ui.glass

import com.jarves.mh.ui.theme.GlassRole
import com.jarves.mh.ui.theme.GlassTier
import com.jarves.mh.ui.theme.OutlawGlass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * DS-LEAD root cause B, at Android 13 (Guest's phone, API 33): with the real device-facts source and default settings,
 * a healthy 60 Hz phone must KEEP real glass. FrameMetrics TOTAL_DURATION of a frame shown on time routinely spans
 * 1–2 vsyncs on a pipelined renderer (12–30 ms here, p90 28 ms, nothing dropped). On outlaw-1.0 @598fbf4 the governor
 * judged that against one vsync (16.6 ms) and flattened the glass within 12 s — this test fails there (prove-fail).
 * Base-API only (compiles on @598fbf4): copy this file alone onto the base to prove the failure.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class GlassGovernorSdk33ProveFailTest {
    private fun controller(store: InMemoryGlassPrefsStore = InMemoryGlassPrefsStore()) =
        GlassController(AndroidGlassEnvironmentSource(RuntimeEnvironment.getApplication()), store)

    private fun feed(c: GlassController, fromMs: Long, toMs: Long, duration: (Int) -> Float) {
        var t = fromMs
        var i = 0
        while (t < toMs) { c.onFrame(t, duration(i++), glassVisible = true); t += 16 }
    }

    private val pipelined = floatArrayOf(12f, 14f, 16f, 18f, 20f, 22f, 24f, 26f, 28f, 30f)

    @Test fun glassStaysActiveOnAHealthy60HzFrameBudget() {
        val c = controller()
        feed(c, 0, 30_000) { pipelined[it % pipelined.size] }
        val s = c.state.value
        assertNotEquals(GlassReason.GOVERNOR_DOWNGRADE, s.reason)
        assertEquals(GlassTier.A_LENS, s.tier) // beta2 « Auto » starts Complet; healthy frames keep it
        assertTrue(OutlawGlass.usesBlur(s.tier, GlassRole.COMPOSER))
    }

    @Test fun tierAStaysWhenTheProbePassedAndFramesAreHealthy() {
        val c = controller(InMemoryGlassPrefsStore(probe = ProbeResult(p90Ms = 9f)))
        assertEquals(GlassTier.A_LENS, c.state.value.tier)
        feed(c, 0, 30_000) { pipelined[it % pipelined.size] }
        assertEquals(GlassTier.A_LENS, c.state.value.tier)
    }

    @Test fun oneSpikeNeverDegrades() {
        val c = controller()
        val start = c.state.value.tier
        assertEquals(GlassTier.A_LENS, start) // beta2 « Auto » starts Complet
        feed(c, 0, 30_000) { if (it == 40) 400f else 14f } // a cold-start frame
        assertEquals(start, c.state.value.tier)
    }

}
