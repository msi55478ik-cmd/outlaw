package com.jarves.mh.ui.theme

import androidx.compose.ui.text.TextStyle
import com.jarves.mh.ui.design.ios.IosContrast
import com.jarves.mh.ui.design.ios.IosType
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** UXA DS-T: one type scale (IosType = OutlawType tokens), the 12 sp floor everywhere, visible dark cards. */
class UxADsTokensTest {
    private fun same(a: TextStyle, b: TextStyle) {
        assertEquals(a.fontSize, b.fontSize); assertEquals(a.lineHeight, b.lineHeight); assertEquals(a.letterSpacing, b.letterSpacing)
    }

    @Test fun iosRampIsTheOutlawScale() {
        same(OutlawType.largeTitle, IosType.largeTitle); same(OutlawType.title1, IosType.title1)
        same(OutlawType.display, IosType.title2); same(OutlawType.titleLarge, IosType.title3)
        same(OutlawType.titleMedium, IosType.headline); same(OutlawType.bodyLarge, IosType.body)
        same(OutlawType.bodyMedium, IosType.callout); same(OutlawType.bodySmall, IosType.footnote)
        val ios = listOf(IosType.largeTitle, IosType.title1, IosType.title2, IosType.title3, IosType.headline, IosType.body,
            IosType.callout, IosType.subheadline, IosType.footnote, IosType.caption1, IosType.caption2)
        val t = OutlawType.typography
        val material = listOf(t.displayLarge, t.displayMedium, t.displaySmall, t.headlineLarge, t.headlineMedium, t.headlineSmall,
            t.titleLarge, t.titleMedium, t.titleSmall, t.bodyLarge, t.bodyMedium, t.bodySmall, t.labelLarge, t.labelMedium, t.labelSmall)
        (ios + material).forEach { assertTrue("${it.fontSize} under 12 sp", it.fontSize.value >= 12f) }
        // Inter tracking (DS-T #15): never SF's −0.43 at 17 sp.
        assertEquals(-0.22f, IosType.headline.letterSpacing.value, 1e-4f)
    }

    @Test fun darkCardsStandOutFromTheOneBlack() {
        assertTrue(IosContrast.cardVisible(GraphiteDark.surface, GraphiteDark.background))
        assertTrue(IosContrast.cardVisible(GraphiteDark.surfaceRaised, GraphiteDark.surface))
        // Cosmic Carbon (Guest 2026-10-24 16:38Z): the code block is its own near-black #0E0E12, a step above the #0A0A0C page.
        assertEquals(Color(0xFF0E0E12), GraphiteDark.codeBackground)
        assertTrue(GraphiteDark.codeBackground != GraphiteDark.background)
    }
}
