package com.jarves.mh.ui.design.ios

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** DRFIX1 (DR-UXA MUST 1 + 2): the real rule and constant used by LargeTitleScaffold. */
class UxALargeTitleOneWordTest {
    @Test fun singleWordsNeverWrap() {
        assertFalse(largeTitleSoftWrap("\u0627\u0644\u0645\u062D\u0631\u0643\u0627\u062A"))
        assertFalse(largeTitleSoftWrap("Réglages"))
        assertFalse(largeTitleSoftWrap("  Moteurs  "))
    }

    @Test fun severalWordsMayWrapAtASpace() = assertTrue(largeTitleSoftWrap("Outils de développement"))

    @Test fun collapsedBarScrimIsNearlyOpaque() = assertTrue(COLLAPSED_BAR_SCRIM_ALPHA >= 0.94f)
}
