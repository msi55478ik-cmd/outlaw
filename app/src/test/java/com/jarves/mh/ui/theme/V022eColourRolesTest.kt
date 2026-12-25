package com.jarves.mh.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.2 item 0c: colour roles from the emerald seed — neutral greys (no beige), emerald the only action colour. */
class V022eColourRolesTest {
    private fun contrast(a: Color, b: Color): Double {
        val (l1, l2) = listOf(a.luminance() + 0.05, b.luminance() + 0.05).sortedDescending()
        return (l1 / l2).toDouble()
    }

    /** A neutral has (almost) no hue: max − min channel ≤ 3/255. Warm Paper #FAF9F6 is 4, #EFECE6 is 9. */
    private fun neutral(c: Color) = (maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)) * 255f <= 3.5f

    @Test fun theSurfacesAreTrueGreys() {
        fun roles(p: OutlawColors) = listOf(p.background, p.surface, p.surfaceRaised, p.surfaceOverlay, p.sidebar, p.codeBackground, p.border)
        roles(GraphiteLight).forEach { assertTrue("neutral: $it", neutral(it)) }
        // Dark keeps Guest's « Cosmic Carbon » near-blacks (pinned by UxADsTokensRedTest): never warm, never beige.
        roles(GraphiteDark).forEach { assertTrue("not warm: $it", it.blue >= it.red) }
        assertTrue(neutral(com.jarves.mh.ui.design.ios.IosColors.groupedBackground(false)))
        assertTrue(neutral(com.jarves.mh.ui.design.ios.IosColors.groupedSheetBackground(false)))
    }

    @Test fun timesAndCountsUseTabularFigures() {
        listOf(OutlawType.labelLarge, OutlawType.labelMedium, OutlawType.labelSmall).forEach {
            assertTrue("tnum in ${it.fontFeatureSettings}", it.fontFeatureSettings?.contains("tnum") == true)
        }
    }

    /**
     * Was « emerald is the only action colour » (v0.2.2e). Guest replaced emerald with colour C, NASA blue (Nov 6, 11:32 AM;
     * commit 5e3c2356): the rule is the same with the new family — one action colour, clearly blue, never black or white.
     */
    @Test fun nasaBlueIsTheOnlyActionColourAndNoButtonIsBlackOrWhite() {
        listOf(GraphiteLight, GraphiteDark).forEach { p ->
            // The action takes NASA blue (#0B3D91 Light, its #8BA6CA tint Dark); the send disc is the same colour.
            assertEquals(p.primary, p.send)
            assertTrue("NASA-blue action: ${p.primary}", p.primary.blue > p.primary.red + 0.2f && p.primary.blue > p.primary.green)
            assertTrue("primary is not black or white", p.primary.luminance() in 0.05f..0.9f)
            assertTrue("label on the action AA", contrast(p.primary, p.onPrimary) >= 4.5)
            assertTrue("secondary text AA on the page", contrast(p.textSecondary, p.background) >= 4.5)
            assertTrue("secondary text AA on the raised surface", contrast(p.textSecondary, p.surfaceRaised) >= 4.5)
        }
    }
}
