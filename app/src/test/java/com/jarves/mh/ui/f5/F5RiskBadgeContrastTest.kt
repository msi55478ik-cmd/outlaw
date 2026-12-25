package com.jarves.mh.ui.f5

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.obsidian.riskTextColor
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * AUDIT A P2 #66: « Risque élevé » (coral, dark) 4.13:1 and « Risque moyen » (amber, light) 4.21:1 on their 13 % tint, under
 * 4.5:1 for 12 sp text. Red on beta 3: the text was the raw accent. The bar here is the bubbles' 4.8:1.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class F5RiskBadgeContrastTest {
    private fun ratio(a: Color, b: Color): Double {
        val (hi, lo) = listOf(a.luminance().toDouble(), b.luminance().toDouble()).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test fun everyBadgeReadsAtLeast48to1() {
        val dark = listOf(Color(0xFF0A0A0C), Color(0xFF1C1C21)) to Color(0xFFF4F4F6)
        val light = listOf(Color(0xFFFAF9F6), Color(0xFFFFFFFF)) to Color(0xFF111113)
        val darkAccents = listOf(0xFFF43F5E, 0xFFF59E0B, 0xFF10B981).map { Color(it) }
        val lightAccents = listOf(0xFFBE123C, 0xFFB45309, 0xFF047857).map { Color(it) }
        for ((theme, accents) in listOf(dark to darkAccents, light to lightAccents)) {
            val (bases, text) = theme
            for (accent in accents) for (base in bases) {
                val bg = accent.copy(alpha = 0.13f).compositeOver(base)
                val r = ratio(riskTextColor(accent, text), bg)
                assertTrue("accent $accent on $base: $r", r >= 4.8)
            }
        }
    }
}
