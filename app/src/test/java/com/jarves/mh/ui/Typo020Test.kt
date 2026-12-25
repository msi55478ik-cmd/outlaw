package com.jarves.mh.ui

import androidx.compose.ui.text.font.FontWeight
import com.jarves.mh.ui.obsidian.ObsidianType
import org.junit.Assert.assertEquals
import org.junit.Test

/** 0.2.0 (carried): two weights do the work — names and headings W600, body and meta W400 (no W500 beside the body). */
class Typo020Test {
    @Test fun weights() {
        assertEquals(FontWeight.W400, ObsidianType.body.fontWeight)
        assertEquals(FontWeight.W400, ObsidianType.caption.fontWeight)
        assertEquals(FontWeight.W400, ObsidianType.quiet.fontWeight)
        assertEquals(FontWeight.W600, ObsidianType.section.fontWeight)
        assertEquals(FontWeight.W600, ObsidianType.hero.fontWeight)
    }
}
