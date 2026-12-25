package com.jarves.mh.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.2 A3-7 (Guest's audit 3, n°7): table columns share the bubble's width instead of running off its edge. */
class V022eTableFitTest {
    @Test fun aTableThatFitsKeepsItsNaturalWidths() {
        assertArrayEquals(intArrayOf(100, 80), fitTableColumns(intArrayOf(60, 40), intArrayOf(100, 80), 400))
    }

    @Test fun aTooWideTableFillsExactlyTheRoomAndEveryColumnKeepsItsLongestWord() {
        val min = intArrayOf(120, 90, 70)
        val max = intArrayOf(260, 160, 200)
        val w = fitTableColumns(min, max, 540)
        assertEquals(540, w.sum())
        w.forEachIndexed { k, v -> assertTrue("column $k keeps its longest word", v >= min[k]); assertTrue(v <= max[k]) }
        // The third column (« Hors ligne ») is no longer pushed past the edge: it gets its share.
        assertTrue("third column visible, was ${w[2]}", w[2] >= 120)
    }

    @Test fun whenEvenTheLongestWordsDoNotFitTheTableScrollsAtNaturalWidth() {
        assertArrayEquals(intArrayOf(300, 300), fitTableColumns(intArrayOf(250, 250), intArrayOf(300, 300), 400))
    }

    @Test fun theThreadTableUsesTheFitAndAnEdgeFadeOnBothSides() {
        val src = java.io.File("src/main/java/com/jarves/mh/ui/MarkdownText.kt").readText()
        assertTrue(".edgeFadeCue(scroll" in src)
        assertTrue("fitWidthPx = fitPx" in src)
    }
}
