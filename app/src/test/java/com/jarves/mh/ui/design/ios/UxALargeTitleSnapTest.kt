package com.jarves.mh.ui.design.ios

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** UXA DS-E #1: the pure snap and fade rules of the large title (new API; red-first is UxALargeTitleSnapRedTest). */
class UxALargeTitleSnapTest {
    @Test fun snapTargets() {
        assertNull(largeTitleRestTarget(0, 0, 106))
        assertNull(largeTitleRestTarget(0, 106, 106))
        assertNull(largeTitleRestTarget(2, 30, 106))
        assertNull(largeTitleRestTarget(0, 30, 0))
        assertEquals(0, largeTitleRestTarget(0, 52, 106))
        assertEquals(1, largeTitleRestTarget(0, 53, 106))
        assertEquals(1, largeTitleRestTarget(0, 80, 106))
    }

    @Test fun alphaFollowsTheScroll() {
        assertEquals(1f, largeTitleAlpha(0f, 62f), 0f)
        assertEquals(0.5f, largeTitleAlpha(31f, 62f), 0.001f)
        assertEquals(0f, largeTitleAlpha(62f, 62f), 0f)
        assertEquals(0f, largeTitleAlpha(Float.MAX_VALUE, 62f), 0f)
    }
}
