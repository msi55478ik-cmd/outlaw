package com.jarves.mh.ui.glass

import com.jarves.mh.ui.theme.GlassRole
import com.jarves.mh.ui.theme.GlassTier
import com.jarves.mh.ui.theme.OutlawGlass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class GlassActiveSdk33Test {
    private fun controller(store: InMemoryGlassPrefsStore = InMemoryGlassPrefsStore()) =
        GlassController(AndroidGlassEnvironmentSource(RuntimeEnvironment.getApplication()), store)

    private fun feed(c: GlassController, fromMs: Long, toMs: Long, duration: (Int) -> Float) {
        var t = fromMs
        var i = 0
        while (t < toMs) { c.onFrame(t, duration(i++), glassVisible = true); t += 16 }
    }

    private val pipelined = floatArrayOf(12f, 14f, 16f, 18f, 20f, 22f, 24f, 26f, 28f, 30f)

    @Test fun glassIsActiveAtStartOnAndroid13() {
        val s = controller().state.value
        assertEquals(GlassTier.A_LENS, s.tier) // beta2 « Auto »: Complet (lens + blur) without waiting for a probe
        assertTrue(OutlawGlass.usesBlur(s.tier, GlassRole.COMPOSER))
        assertEquals(GlassEffects.ACTIFS, GlassStatus.effects(s.tier))
    }

    @Test fun sustainedRealJankStillDegradesAndSaysWhy() {
        val c = controller()
        feed(c, 0, 7_000) { 48f } // three frame budgets, sustained over two 3 s windows
        assertEquals(GlassTier.B_BLUR, c.state.value.tier) // A → B first, still real blur
        assertEquals(GlassEffects.ACTIFS, GlassStatus.effects(c.state.value.tier))
        feed(c, 7_000, 14_000) { 48f }
        val s = c.state.value
        assertEquals(GlassTier.C_LOOK, s.tier)
        assertEquals(GlassReason.GOVERNOR_DOWNGRADE, s.reason)
        assertEquals(GlassEffects.REDUITS, GlassStatus.effects(s.tier))
        assertEquals(GlassReasonGroup.JANK, GlassStatus.reasonGroup(s.reason))
    }

    @Test fun completOverrideBeatsTheGovernorCap() {
        val c = controller()
        feed(c, 0, 14_000) { 48f }
        assertEquals(GlassTier.C_LOOK, c.state.value.tier)
        c.setQuality(GlassQuality.COMPLET)
        assertEquals(GlassTier.A_LENS, c.state.value.tier)
        assertEquals(GlassEffects.ACTIFS, GlassStatus.effects(c.state.value.tier))
    }

    @Test fun batteryFactsFromTheStickyBroadcast() {
        fun intent(level: Int, scale: Int, plugged: Int, status: Int) = android.content.Intent(android.content.Intent.ACTION_BATTERY_CHANGED)
            .putExtra(android.os.BatteryManager.EXTRA_LEVEL, level).putExtra(android.os.BatteryManager.EXTRA_SCALE, scale)
            .putExtra(android.os.BatteryManager.EXTRA_PLUGGED, plugged).putExtra(android.os.BatteryManager.EXTRA_STATUS, status)
        val discharging = android.os.BatteryManager.BATTERY_STATUS_DISCHARGING
        assertEquals(BatteryFacts(49, false), AndroidGlassEnvironmentSource.batteryFromIntent(intent(49, 100, 0, discharging)))
        assertEquals(BatteryFacts(50, false), AndroidGlassEnvironmentSource.batteryFromIntent(intent(100, 200, 0, discharging)))
        assertEquals(true, AndroidGlassEnvironmentSource.batteryFromIntent(intent(10, 100, android.os.BatteryManager.BATTERY_PLUGGED_AC, discharging))?.charging)
        assertEquals(true, AndroidGlassEnvironmentSource.batteryFromIntent(intent(10, 100, 0, android.os.BatteryManager.BATTERY_STATUS_CHARGING))?.charging)
        assertNull(AndroidGlassEnvironmentSource.batteryFromIntent(android.content.Intent(android.content.Intent.ACTION_BATTERY_CHANGED)))
        assertTrue(BatteryFacts(49, false).low)
        assertFalse(BatteryFacts(49, true).low)
    }

    @Test fun jankBudgetScalesWithRefreshRate() {
        assertEquals(33.2f, GlassPolicy.jankBudgetMs(60f), 0.01f)
        assertEquals(16.6f, GlassPolicy.jankBudgetMs(120f), 0.01f)
        assertEquals(33.2f, controller().governor.budgetMs, 0.01f)
    }

    @Test fun reasonsPeopleNeedToSeeAreGrouped() {
        assertNull(GlassStatus.reasonGroup(GlassReason.PROBE_MISSING))
        assertEquals(GlassReasonGroup.POWER_SAVE, GlassStatus.reasonGroup(GlassReason.POWER_SAVE))
        assertEquals(GlassReasonGroup.THERMAL, GlassStatus.reasonGroup(GlassReason.THERMAL_WARNING))
    }
}
