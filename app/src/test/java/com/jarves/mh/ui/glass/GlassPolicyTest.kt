package com.jarves.mh.ui.glass

import com.jarves.mh.ui.theme.GlassTier
import com.jarves.mh.ui.theme.GlassTier.A_LENS
import com.jarves.mh.ui.theme.GlassTier.B_BLUR
import com.jarves.mh.ui.theme.GlassTier.C_LOOK
import com.jarves.mh.ui.theme.GlassTier.TEINTE_SOLID
import com.jarves.mh.ui.theme.OutlawGlass.Verre
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WORK_BREAKDOWN §3 M GlassPolicy decision table (ADR 0005 / 0005a / 0005b). */
class GlassPolicyTest {
    private val itel = FakeGlassEnvironment.ITEL_P55_PLUS
    private val goodPhone = GlassEnvironment(sdk = 34, totalRamMb = 8192, probe = ProbeResult(9f))
    private fun d(env: GlassEnvironment, prefs: GlassPrefs = GlassPrefs(), cap: GlassTier? = null) = GlassPolicy.decide(env, prefs, cap)

    @Test fun itelAutoIsCompletUntilAProbeMeasuresJank() {
        // beta2 (Guest 2026-10-24): « Auto » on the charger / ≥ 50 % = Complet; no probe needed any more.
        assertEquals(GlassDecision(A_LENS, GlassReason.AUTO_BATTERY_OK), d(itel))
        assertEquals(B_BLUR, d(itel.copy(probe = ProbeResult(14f))).tier) // the probe ran and failed
        assertEquals(GlassReason.PROBE_FAILED, d(itel.copy(probe = ProbeResult(14f))).reason)
    }

    @Test fun autoFollowsTheBattery() {
        val atFifty = goodPhone.copy(battery = BatteryFacts(percent = 50, charging = false))
        assertEquals(A_LENS, d(atFifty).tier)
        assertEquals(A_LENS, d(goodPhone.copy(battery = BatteryFacts(80, charging = false))).tier)
        val low = goodPhone.copy(battery = BatteryFacts(percent = 49, charging = false))
        assertEquals(GlassDecision(C_LOOK, GlassReason.BATTERY_LOW), d(low))
        assertEquals("on the charger the level does not matter", A_LENS, d(low.copy(battery = BatteryFacts(5, charging = true))).tier)
        assertEquals(GlassDecision(C_LOOK, GlassReason.POWER_SAVE), d(goodPhone.copy(battery = BatteryFacts(90, true), powerSave = true)))
        assertEquals("unknown battery = not low", A_LENS, d(goodPhone.copy(battery = null)).tier)
        // The person's explicit choice wins over the battery.
        assertEquals(A_LENS, d(low, GlassPrefs(quality = GlassQuality.COMPLET)).tier)
        assertEquals(C_LOOK, d(atFifty, GlassPrefs(quality = GlassQuality.ALLEGE)).tier)
        assertEquals(GlassReasonGroup.BATTERY, GlassStatus.reasonGroup(GlassReason.BATTERY_LOW))
        assertEquals(GlassEffects.REDUITS, GlassStatus.effects(d(low).tier))
        assertEquals(50, GlassPolicy.AUTO_BATTERY_MIN_PERCENT)
    }

    @Test fun allegeReadsNoBackdropAndRunsNoShader() {
        // Allégé = the static translucent look (no blur, no lens): tier C on every phone that is not Teinté / contrast.
        for (env in listOf(itel, goodPhone, goodPhone.copy(sdk = 31))) {
            val t = d(env, GlassPrefs(quality = GlassQuality.ALLEGE)).tier
            assertEquals(C_LOOK, t)
            assertFalse(com.jarves.mh.ui.theme.OutlawGlass.usesBlur(t, com.jarves.mh.ui.theme.GlassRole.COMPOSER))
        }
    }

    @Test fun tierANeedsApi33ProbeRamNotTeinteAndB0() {
        assertEquals(GlassDecision(A_LENS, GlassReason.PROBE_PASSED), d(goodPhone))
        assertEquals(A_LENS, d(goodPhone.copy(probe = ProbeResult(12f))).tier) // ≤ 12 ms passes
        assertEquals(B_BLUR, d(goodPhone.copy(probe = ProbeResult(12.1f))).tier)
        assertEquals(GlassReason.NO_LENS_API, d(goodPhone.copy(sdk = 32)).reason)
        assertEquals(GlassReason.LOW_RAM, d(goodPhone.copy(isLowRamDevice = true)).reason)
        assertEquals(TEINTE_SOLID, d(goodPhone, GlassPrefs(verre = Verre.TEINTE)).tier)
    }

    @Test fun tierARefusedWhenB0FellBack() {
        val fallback = goodPhone.copy(b0Landed = false)
        assertEquals(GlassDecision(B_BLUR, GlassReason.B0_FALLBACK), d(fallback))
        assertEquals(GlassDecision(B_BLUR, GlassReason.B0_FALLBACK), d(fallback, GlassPrefs(quality = GlassQuality.COMPLET)).copy(completWarning = false))
        assertTrue("0.5 base has B0", GlassBuild.B0_LANDED)
    }

    @Test fun probeThresholdScalesWithRefreshRate() {
        assertEquals(12f, GlassPolicy.probeThresholdMs(60f), 0.001f)
        assertEquals(8f, GlassPolicy.probeThresholdMs(90f), 0.001f)
        assertEquals(B_BLUR, d(goodPhone.copy(probe = ProbeResult(9f, refreshHz = 90f))).tier)
        assertEquals(A_LENS, d(goodPhone.copy(probe = ProbeResult(7.5f, refreshHz = 90f))).tier)
        assertEquals(16.6f, GlassPolicy.frameBudgetMs(60f), 0.001f)
    }

    @Test fun powerSaveIsC() {
        assertEquals(GlassDecision(C_LOOK, GlassReason.POWER_SAVE), d(itel.copy(powerSave = true)))
        assertEquals(C_LOOK, d(goodPhone.copy(powerSave = true), GlassPrefs(quality = GlassQuality.COMPLET)).tier)
    }

    @Test fun thermal() {
        assertEquals(GlassReason.THERMAL_WARNING, d(goodPhone.copy(thermal = ThermalLevel.MODERATE)).reason)
        assertEquals(B_BLUR, d(goodPhone.copy(thermal = ThermalLevel.MODERATE)).tier)
        assertEquals(GlassDecision(C_LOOK, GlassReason.THERMAL_SEVERE), d(goodPhone.copy(thermal = ThermalLevel.SEVERE)))
        assertEquals(C_LOOK, d(itel.copy(thermal = ThermalLevel.CRITICAL)).tier)
        assertEquals(ThermalLevel.SEVERE, ThermalLevel.fromPlatform(3))
    }

    @Test fun oldAndroidIsC() {
        assertEquals(GlassDecision(C_LOOK, GlassReason.OLD_ANDROID), d(itel.copy(sdk = 30)))
        // beta2 (Guest 2026-10-24): « Auto » below API 33 is Allégé (C, no blur); an explicit « Complet » there is the blur (B).
        assertEquals(GlassDecision(C_LOOK, GlassReason.NO_LENS_API), d(itel.copy(sdk = 31)))
        assertEquals(GlassDecision(C_LOOK, GlassReason.NO_LENS_API), d(itel.copy(sdk = 32)))
        assertEquals(B_BLUR, d(itel.copy(sdk = 31), GlassPrefs(quality = GlassQuality.COMPLET)).copy(completWarning = false).tier)
    }

    @Test fun verreTeinteIsTheCLookWithoutGlass() {
        // ADR 0005 "Teinté = tier C look"; tokens (0005a) name it TEINTE_SOLID: opaque tint, no rim/highlight/shadow.
        for (env in listOf(itel, goodPhone, itel.copy(powerSave = true))) {
            assertEquals(GlassDecision(TEINTE_SOLID, GlassReason.VERRE_TEINTE), d(env, GlassPrefs(verre = Verre.TEINTE)))
        }
    }

    @Test fun highContrastTextForcesTeinte() {
        assertEquals(GlassDecision(TEINTE_SOLID, GlassReason.HIGH_CONTRAST_TEXT), d(goodPhone.copy(highContrastText = true)))
        assertEquals(TEINTE_SOLID, d(itel.copy(highContrastText = true), GlassPrefs(verre = Verre.CLAIR)).tier)
    }

    @Test fun reducedMotionKeepsTheTier() {
        for (env in listOf(itel, goodPhone, itel.copy(powerSave = true))) {
            for (v in Verre.entries) {
                assertEquals(d(env, GlassPrefs(v)), d(env.copy(reducedMotion = true), GlassPrefs(v)))
            }
        }
    }

    @Test fun advancedQualityOverride() {
        assertEquals(GlassDecision(A_LENS, GlassReason.FORCED_COMPLET, completWarning = true), d(itel, GlassPrefs(quality = GlassQuality.COMPLET)))
        assertFalse(d(goodPhone, GlassPrefs(quality = GlassQuality.COMPLET)).completWarning) // 8 GB
        assertEquals(GlassDecision(C_LOOK, GlassReason.FORCED_ALLEGE), d(goodPhone, GlassPrefs(quality = GlassQuality.ALLEGE)))
        assertFalse(d(itel).completWarning)
    }

    @Test fun governorCapOnlyEverMakesItCheaper() {
        assertEquals(GlassDecision(C_LOOK, GlassReason.GOVERNOR_DOWNGRADE), d(itel, cap = C_LOOK))
        assertEquals(B_BLUR, d(goodPhone, cap = B_BLUR).tier)
        // a cap richer than the decision changes nothing
        assertEquals(GlassDecision(C_LOOK, GlassReason.POWER_SAVE), d(itel.copy(powerSave = true), cap = B_BLUR))
    }

    @Test fun downgradeChain() {
        assertEquals(B_BLUR, A_LENS.downgraded())
        assertEquals(C_LOOK, B_BLUR.downgraded())
        assertEquals(TEINTE_SOLID, C_LOOK.downgraded())
        assertEquals(TEINTE_SOLID, TEINTE_SOLID.downgraded())
    }

    @Test fun probeNeverRunsBeforeOnboardingEnds() {
        val ok = ProbeConditions(onboardingDone = true, appIdle = true, charging = true, linuxInstalling = false, missionRunning = false, alreadyRan = false, sdk = 33)
        assertTrue(GlassProbe.mayRun(ok))
        assertFalse(GlassProbe.mayRun(ok.copy(onboardingDone = false)))
        assertFalse(GlassProbe.mayRun(ok.copy(appIdle = false)))
        assertFalse(GlassProbe.mayRun(ok.copy(charging = false)))
        assertFalse(GlassProbe.mayRun(ok.copy(linuxInstalling = true)))
        assertFalse(GlassProbe.mayRun(ok.copy(missionRunning = true)))
        assertFalse(GlassProbe.mayRun(ok.copy(alreadyRan = true)))
        assertFalse(GlassProbe.mayRun(ok.copy(sdk = 32)))
        assertFalse(GlassProbe.mayRun(ok.copy(b0Landed = false)))
        // exhaustive: with onboarding not done, no combination of the other flags lets it run
        for (bits in 0 until 32) {
            val c = ok.copy(onboardingDone = false, appIdle = bits and 1 != 0, charging = bits and 2 != 0,
                linuxInstalling = bits and 4 != 0, missionRunning = bits and 8 != 0, alreadyRan = bits and 16 != 0)
            assertFalse(GlassProbe.mayRun(c))
        }
        assertEquals(2_000L, GlassProbe.DURATION_MS)
    }

    @Test fun lensFreeze() {
        assertTrue(LensFreeze.frozen(1501f, null))
        assertTrue(LensFreeze.frozen(-1600f, null))
        assertFalse(LensFreeze.frozen(1500f, null))
        assertTrue(LensFreeze.frozen(0f, 149))
        assertFalse(LensFreeze.frozen(0f, 150))
    }

    @Test fun percentileNearestRank() {
        assertEquals(9f, percentile((1..10).map { it.toFloat() }, 90), 0f)
        assertEquals(5f, percentile((1..10).map { it.toFloat() }, 50), 0f)
        assertTrue(percentile(emptyList(), 90).isNaN())
    }
}
