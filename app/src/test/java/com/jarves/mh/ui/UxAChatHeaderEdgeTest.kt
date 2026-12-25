package com.jarves.mh.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** DRFIX2 (DR-UXA MUST 2, chat part): the real rule the chat header draws its hairline with. */
class UxAChatHeaderEdgeTest {
    @Test fun noEdgeAtTheTop() = assertEquals(0f, chatHeaderEdgeAlpha(scrolledUnder = false))

    @Test fun anEdgeOnceContentIsUnder() {
        assertEquals(CHAT_HEADER_EDGE_ALPHA, chatHeaderEdgeAlpha(scrolledUnder = true))
        assertTrue(CHAT_HEADER_EDGE_ALPHA in 0.4f..1f)
    }
}
