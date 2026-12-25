package com.jarves.mh.ui

import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** DRFIX4: the real table column cap scales with the text size (MUST 5 at 150 %). */
class UxATableFontScaleTest {
    @Test fun capAtDefaultTextSizeIs360dp() {
        assertEquals(720, tableMaxColumnPx(Density(2f, 1f)))
    }

    @Test fun capGrowsWithTheTextSize() {
        val normal = tableMaxColumnPx(Density(2f, 1f))
        val large = tableMaxColumnPx(Density(2f, 1.5f))
        assertEquals(1080, large)
        assertTrue(large > normal)
    }
}
