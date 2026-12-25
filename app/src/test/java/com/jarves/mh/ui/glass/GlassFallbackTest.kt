package com.jarves.mh.ui.glass

import com.jarves.mh.ui.theme.GlassTier
import org.junit.Assert.assertEquals
import org.junit.Test

/** RV-DSLEAD d S1: the no-controller fallback honours battery saver and reduced motion (C_LOOK, no backdrop read). */
class GlassFallbackTest {
    private val base = GlassEnvironment(sdk = 33)

    @Test fun powerSaveFallsBackToLook() = assertEquals(GlassTier.C_LOOK, GlassFallback.state(base.copy(powerSave = true)).tier)
    @Test fun reducedMotionFallsBackToLook() = assertEquals(GlassTier.C_LOOK, GlassFallback.state(base.copy(reducedMotion = true)).tier)
    @Test fun unreadableEnvironmentFallsBackToLook() = assertEquals(GlassTier.C_LOOK, GlassFallback.state(null).tier)
    @Test fun ordinaryDeviceKeepsTheDefaultTier() = assertEquals(GlassUiState().tier, GlassFallback.state(base).tier)
}
