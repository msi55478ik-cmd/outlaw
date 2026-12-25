package com.jarves.mh.ui.glass

import com.jarves.mh.ui.theme.GlassTier
import com.jarves.mh.ui.theme.GraphiteDark
import com.jarves.mh.ui.theme.GraphiteLight
import com.jarves.mh.ui.theme.OutlawGlass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR 0005 surface table + 0005a: what each surface draws per tier. */
class GlassSurfaceSpecTest {
    private fun spec(kind: GlassKind, tier: GlassTier, frozen: Boolean = false, dark: Boolean = true) =
        GlassSurfaces.spec(kind, GlassUiState(tier, lensFrozen = frozen), if (dark) GraphiteDark else GraphiteLight)

    @Test fun tierBBlursOnlyTheComposerAndTheTopCluster() {
        GlassKind.entries.forEach { k ->
            val blur = spec(k, GlassTier.B_BLUR).blur
            assertEquals("$k", k == GlassKind.COMPOSER || k == GlassKind.TOP_CLUSTER, blur)
            assertFalse("$k never lenses in B", spec(k, GlassTier.B_BLUR).lens)
        }
        // Guest 2026-10-24 17:04Z: the light composer blurs 24 dp (tokens.json), the dark glass 28 dp.
        assertEquals(OutlawGlass.blurComposer, spec(GlassKind.COMPOSER, GlassTier.B_BLUR, dark = false).blurRadius)
        assertEquals(OutlawGlass.blurDark, spec(GlassKind.COMPOSER, GlassTier.B_BLUR, dark = true).blurRadius)
    }

    @Test fun tierAAddsTheSheetAndAtMostOnePill() {
        assertTrue(spec(GlassKind.SHEET, GlassTier.A_LENS).blur)
        assertTrue(spec(GlassKind.PILL_WAITING, GlassTier.A_LENS).lens)
        assertFalse(spec(GlassKind.PILL_NEW, GlassTier.A_LENS).lens)
        assertFalse(spec(GlassKind.CONTROL, GlassTier.A_LENS).lens)
        assertFalse("lens freezes during a fling", spec(GlassKind.COMPOSER, GlassTier.A_LENS, frozen = true).lens)
    }

    @Test fun cLookNeverReadsTheBackdropButKeepsTheLook() {
        GlassKind.entries.forEach { k ->
            val s = spec(k, GlassTier.C_LOOK)
            assertFalse("$k", s.blur); assertFalse(s.lens)
            assertTrue("$k keeps rim (0005a)", s.rim); assertTrue(s.shadow)
        }
        assertEquals(1f, spec(GlassKind.COMPOSER, GlassTier.C_LOOK).fill.alpha, 0f)
    }

    @Test fun teinteIsOpaqueWithABorderAndNoGlassLook() {
        for (dark in listOf(true, false)) GlassKind.entries.forEach { k ->
            val s = spec(k, GlassTier.TEINTE_SOLID, dark = dark)
            assertFalse(s.blur); assertFalse(s.lens); assertFalse(s.rim); assertFalse(s.shadow)
            assertTrue("$k Teinté tint ≥ 0.86 (tokens)", s.fill.alpha >= 0.85f)
            assertEquals((if (dark) GraphiteDark else GraphiteLight).composerBorder, s.border)
        }
    }

    @Test fun glassTiersHaveNoFlatBorder() {
        assertNull(spec(GlassKind.COMPOSER, GlassTier.B_BLUR).border)
    }

    @Test fun waitingPillUsesTheAccentContainerInEveryTier() {
        GlassTier.entries.forEach { t ->
            assertEquals(GraphiteDark.accentContainer, spec(GlassKind.PILL_WAITING, t).fill)
        }
    }
}
