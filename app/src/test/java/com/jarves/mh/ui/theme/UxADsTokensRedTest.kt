package com.jarves.mh.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.IosType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UXA DS-T (DESIGN_AUDIT #5/#7/#8/#14/#15/#16), red-first: on 3f049946 the Material slots are a second scale
 * (bodyLarge 15, bodyMedium 14…), IosType copies SF tracking on Inter (−0.43 at 17 sp) with an 11 sp caption,
 * touch targets are 44 dp and dark pages use Graphite #111111. Reads only symbols that exist on the base.
 */
class UxADsTokensRedTest {
    private fun hex(c: Color) = "#%06X".format(c.toArgb() and 0xFFFFFF)

    @Test fun oneScaleNeutralsAndTouchTargets() {
        val m = OutlawType.typography
        val sizes = mapOf(
            "displaySmall" to m.displaySmall, "headlineMedium" to m.headlineMedium, "headlineSmall" to m.headlineSmall,
            "titleLarge" to m.titleLarge, "bodyLarge" to m.bodyLarge, "bodyMedium" to m.bodyMedium, "bodySmall" to m.bodySmall,
            "labelLarge" to m.labelLarge, "labelSmall" to m.labelSmall,
        ).mapValues { it.value.fontSize.value }
        assertEquals(
            mapOf("displaySmall" to 34f, "headlineMedium" to 28f, "headlineSmall" to 22f, "titleLarge" to 20f, "bodyLarge" to 17f,
                "bodyMedium" to 16f, "bodySmall" to 13f, "labelLarge" to 15f, "labelSmall" to 12f),
            sizes,
        )
        assertEquals(m.bodyLarge, IosType.body)
        assertEquals(-0.22f, IosType.body.letterSpacing.value, 1e-4f)
        assertTrue("caption2 under 12 sp", IosType.caption2.fontSize.value >= 12f)
        assertEquals(48f, IosMetrics.minTouch.value, 0f)
        assertEquals(48f, IosMetrics.rowMinHeight.value, 0f)
        // 2026-10-24 (Guest: the ChatGPT iOS look): one #212121 page and #2F2F2F cards / user bubble (was #000 / #1C1C1E).
        // 2026-10-24 16:38Z (Guest's « Cosmic Carbon » tokens): one #0A0A0C page, #1C1C21 user bubble.
        assertEquals("#0A0A0C", hex(GraphiteDark.background))
        assertEquals("#1C1C21", hex(GraphiteDark.surface))
        // « Warm Paper »: #FAF9F6 page, #EFECE6 user bubble, #68676E secondary text.
        // 0.2.2 item 0c (Guest 3:11 PM / root 3:18 PM: « gris très doux, plus de beige »): the light page is ChatGPT's white
        // #FFFFFF with a #F4F4F5 neutral surface and a #68686F secondary text (AA 5.4:1) — still pinned exactly.
        assertEquals("#FFFFFF", hex(GraphiteLight.background))
        assertEquals("#F4F4F5", hex(GraphiteLight.surface))
        assertEquals("#68686F", hex(GraphiteLight.textSecondary))
    }
}
