package com.jarves.mh.ui.glass

import com.jarves.mh.ui.theme.GlassTier
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Outlaw 0.1.1 (Guest's Stitch review, 2026-10-31: « remove glass blur everywhere », text seen through the bottom bars):
 * every bar, pill and sheet is an opaque surface. No tier with a real-time blur or lens is ever handed to the app, the
 * glass governor no longer runs, and the dead « Effets de verre » choice is gone from Réglages.
 * RED on fee097c7 (the default and the root were tier B / A with Haze blur; Réglages offered Auto / Complet / Allégé).
 */
class Outlaw011NoGlassBlurTest {
    private val blurring = setOf(GlassTier.A_LENS, GlassTier.B_BLUR)

    @Test fun theDefaultSurfaceIsOpaque() {
        assertFalse(GlassUiState().tier in blurring)
    }

    @Test fun theAppRootNeverHandsOutABlur() {
        val phones = listOf(
            null,
            GlassEnvironment(sdk = 35, totalRamMb = 12_288),
            GlassEnvironment(sdk = 33),
            GlassEnvironment(sdk = 31, powerSave = true),
            GlassEnvironment(sdk = 34, highContrastText = true),
        )
        for (env in phones) assertFalse("$env", GlassFallback.state(env).tier in blurring)
    }

    @Test fun theRootRunsNoGlassMachinery() {
        val src = source("ui/glass/GlassRoot.kt")
        val root = src.substring(src.indexOf("fun OutlawGlassRoot("), src.indexOf("enum class GlassEffects"))
        for (gone in listOf("GlassRuntime.controller(", "FrameMetricsFrameTimeSource", "GlassCrashFlag.arm", "LocalGlassController provides")) {
            assertFalse("OutlawGlassRoot still uses $gone", root.contains(gone))
        }
    }

    @Test fun reglagesNoLongerOffersGlassEffects() {
        assertFalse(source("ui/SettingsScreen.kt").contains("GlassEffectsPickerRow"))
        assertFalse(source("ui/settings/SettingsAppearance.kt").contains("fun GlassEffectsPickerRow"))
        assertTrue(source("ui/SettingsScreen.kt").contains("ThemePreviewPicker"))
    }

    private fun source(rel: String): String =
        listOf(File("src/main/java/com/jarves/mh/$rel"), File("app/src/main/java/com/jarves/mh/$rel")).first { it.exists() }.readText()
}
