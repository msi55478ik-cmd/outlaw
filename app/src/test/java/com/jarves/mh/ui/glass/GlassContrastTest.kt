package com.jarves.mh.ui.glass

import com.jarves.mh.ui.theme.GlassTier
import com.jarves.mh.ui.theme.GraphiteDark
import com.jarves.mh.ui.theme.GraphiteLight
import com.jarves.mh.ui.theme.OutlawGlass
import com.jarves.mh.ui.theme.OutlawGlass.Verre
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WORK_BREAKDOWN §3 M contrast probe: text on the composer at Clair over a busy diff meets 4.5:1 in both themes,
 * and so does every other detent (ADR 0005: the floor is raised, never the text dimmed).
 */
class GlassContrastTest {
    private val themes = listOf(GraphiteDark, GraphiteLight)

    @Test fun composerTextAtClairOverABusyDiff() {
        for (c in themes) {
            val m = OutlawGlass.material(c)
            val spec = GlassSurfaces.spec(GlassKind.COMPOSER, GlassUiState(GlassTier.B_BLUR, Verre.CLAIR), c, m, busyBackdrop = true)
            for (text in GlassContrast.composerTexts(c, m)) {
                val r = GlassContrast.worstCase(text, spec.fill.copy(alpha = 1f), spec.fill.alpha, GlassContrast.busyDiffBackdrop(c))
                assertTrue("dark=${c.isDark} text=$text: ${"%.2f".format(r)}:1 < 4.5", r >= GlassContrast.MIN_TEXT_RATIO)
            }
        }
    }

    @Test fun everyDetentAndTierMeets4_5OverABusyDiff() {
        for (c in themes) for (v in Verre.entries) for (tier in GlassTier.entries) {
            val m = OutlawGlass.material(c)
            val spec = GlassSurfaces.spec(GlassKind.COMPOSER, GlassUiState(tier, v), c, m, busyBackdrop = true)
            val fill = spec.fill
            for (text in GlassContrast.composerTexts(c, m)) {
                val r = if (fill.alpha >= 0.999f) GlassContrast.ratio(text, fill)
                else GlassContrast.worstCase(text, fill.copy(alpha = 1f), fill.alpha, GlassContrast.busyDiffBackdrop(c))
                assertTrue("dark=${c.isDark} $v $tier: ${"%.2f".format(r)}:1", r >= GlassContrast.MIN_TEXT_RATIO)
            }
        }
    }

    @Test fun primaryTextPassesEvenBeforeTheRamp() {
        for (c in themes) {
            val m = OutlawGlass.material(c)
            val base = GlassSurfaces.verreAlpha(Verre.CLAIR, c.isDark)
            val r = GlassContrast.worstCase(c.textPrimary, m.fill.copy(alpha = 1f), base, GlassContrast.busyDiffBackdrop(c))
            assertTrue("dark=${c.isDark} ${"%.2f".format(r)}", r >= GlassContrast.MIN_TEXT_RATIO)
        }
    }

    @Test fun rampOnlyRaises() {
        assertEquals(0.80f, GlassContrast.adaptiveAlpha(0.32f, busy = true), 0f)
        assertEquals(0.86f, GlassContrast.adaptiveAlpha(0.86f, busy = true), 0f)
        assertEquals(0.32f, GlassContrast.adaptiveAlpha(0.32f, busy = false), 0f)
        assertEquals(0.80f, GlassContrast.adaptiveAlpha(0.40f, luminanceVariance = 0.081f), 0f)
        assertEquals(0.40f, GlassContrast.adaptiveAlpha(0.40f, luminanceVariance = 0.08f), 0f)
    }

    @Test fun waitingPillTextIsLegible() {
        for (c in themes) {
            val r = GlassContrast.ratio(c.accentText, c.accentContainer)
            assertTrue("dark=${c.isDark} ${"%.2f".format(r)}", r >= GlassContrast.MIN_TEXT_RATIO)
        }
    }
}
