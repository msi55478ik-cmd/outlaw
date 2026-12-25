package com.jarves.mh.ui.design

import com.jarves.mh.ui.design.ios.IosIcons
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** DRFIX8 (RV-DRFIX6 M1): the shipped direction glyphs flip in RTL; the non-directional ones do not. */
class UxABackChevronMirrorTest {
    @Test fun directionalChevronsMirrorInRtl() {
        assertTrue(IosIcons.ChevronLeft.autoMirror)
        assertTrue(OutlawIcons.ChevronRight.autoMirror)
    }

    @Test fun nonDirectionalGlyphsDoNotMirror() {
        assertFalse(OutlawIcons.ChevronDown.autoMirror)
        assertFalse(OutlawIcons.RefreshCw.autoMirror)
        assertFalse(IosIcons.House.autoMirror)
    }
}
