package com.jarves.mh.ui.design.ios

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** DR-DSLEAD MUST-A: grouped cards stand out from what is behind them (ΔL >= 8, Rec. 601, 0..255) in both themes. */
class IosContrastTest {
    @Test fun sheetCardsAreVisibleInBothThemes() {
        for (dark in listOf(false, true)) {
            val d = IosContrast.deltaL(IosColors.groupedCellElevated(dark), IosColors.groupedSheetBackground(dark))
            assertTrue("sheet card dark=$dark ΔL=$d", d >= IosContrast.MIN_CARD_DELTA_L)
        }
    }

    @Test fun pageCardsAreVisibleInBothThemes() {
        for (dark in listOf(false, true)) {
            val d = IosContrast.deltaL(IosColors.groupedCell(dark), IosColors.groupedBackground(dark))
            assertTrue("page card dark=$dark ΔL=$d", d >= IosContrast.MIN_CARD_DELTA_L)
        }
    }

    /** Prove-fail: the colours DR-DSLEAD measured on the 30e379f sheet goldens (card on thick glass) are rejected. */
    @Test fun guardRejectsTheOldThickGlassSheet() {
        assertFalse(IosContrast.cardVisible(Color(28, 28, 30), Color(27, 27, 27)))
        assertFalse(IosContrast.cardVisible(Color(255, 255, 255), Color(250, 250, 250)))
    }
}
