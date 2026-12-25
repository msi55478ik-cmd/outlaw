package com.jarves.mh.ui.glass

import com.jarves.mh.ui.theme.GlassTier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** 2.0.0-beta2 (Guest 10:30Z / 10:33Z: « Complet » closes the app the moment it is switched on). */
class GlassCrashFallbackTest {
    private val phone = FakeGlassEnvironment.ITEL_P55_PLUS
    private val complet = GlassPrefs(quality = GlassQuality.COMPLET)

    @After fun reset() = GlassCrashFlag.resetForTest()

    @Test fun aCrashedSessionGetsTheStaticLookEvenOnComplet() {
        val d = GlassPolicy.decide(phone.copy(previousSessionCrashed = true), complet)
        assertEquals(GlassTier.C_LOOK, d.tier)
        assertEquals(GlassReason.CRASH_FALLBACK, d.reason)
        assertEquals(GlassTier.A_LENS, GlassPolicy.decide(phone, complet).tier)
    }

    @Test fun lowRamOrASmallHeapNeverRunsTheShader() {
        assertEquals(GlassTier.C_LOOK, GlassPolicy.decide(phone.copy(isLowRamDevice = true), complet).tier)
        assertEquals(GlassTier.C_LOOK, GlassPolicy.decide(phone.copy(memoryClassMb = 192), complet).tier)
        assertEquals(GlassTier.C_LOOK, GlassPolicy.decide(phone.copy(memoryClassMb = 192), GlassPrefs()).tier)
        assertEquals(GlassTier.A_LENS, GlassPolicy.decide(phone.copy(memoryClassMb = 256), complet).tier)
    }

    @Test fun afterACrashTheSettingStaysAllegeAndTheNoteShowsOnce() {
        val store = InMemoryGlassPrefsStore(complet)
        val c = GlassController(FakeGlassEnvironment(phone.copy(previousSessionCrashed = true)), store)
        assertTrue(c.autoLightened)
        assertEquals(GlassQuality.ALLEGE, store.load().quality)
        assertEquals(GlassQuality.ALLEGE, c.prefsNow.quality)
        assertEquals(GlassTier.C_LOOK, c.decisionNow.tier)
        // The next clean start keeps Allégé without a second note; the person can pick Complet again.
        val next = GlassController(FakeGlassEnvironment(phone), store)
        assertFalse(next.autoLightened)
        assertEquals(GlassTier.C_LOOK, next.decisionNow.tier)
        next.setQuality(GlassQuality.COMPLET)
        assertEquals(GlassTier.A_LENS, next.decisionNow.tier)
    }

    @Test fun theFlagSurvivesOnlyAnUncleanEnable() {
        val dir = Files.createTempDirectory("glassflag").toFile()
        assertFalse(GlassCrashFlag.onProcessStart(dir))
        GlassCrashFlag.resetForTest()
        GlassCrashFlag.arm(dir) // the effect came up, then the process died before STABLE_MS
        assertTrue(GlassCrashFlag.onProcessStart(dir))
        GlassCrashFlag.resetForTest()
        GlassCrashFlag.clear(dir) // 5 s of frames: cleared
        assertFalse(GlassCrashFlag.onProcessStart(dir))
        assertTrue(GlassCrashFlag.guards(GlassTier.A_LENS))
        assertTrue(GlassCrashFlag.guards(GlassTier.B_BLUR))
        assertFalse(GlassCrashFlag.guards(GlassTier.C_LOOK))
        dir.deleteRecursively()
    }
}
