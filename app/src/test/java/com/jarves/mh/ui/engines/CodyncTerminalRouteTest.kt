package com.jarves.mh.ui.engines

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ENG-C2: « Ouvrir Codync » goes to a visible project terminal — never the screenless global one. */
class CodyncTerminalRouteTest {
    private val known = listOf("p1", "p2")

    @Test fun openProjectWins() = assertEquals("p1", CodyncTerminalRoute.pick("p1", "p2", known))
    @Test fun posteProjectWhenNoneOpen() = assertEquals("p2", CodyncTerminalRoute.pick(null, "p2", known))
    @Test fun staleIdsAreIgnored() = assertEquals("p2", CodyncTerminalRoute.pick("gone", "p2", known))
    @Test fun noProjectMeansNowhere() {
        assertNull(CodyncTerminalRoute.pick(null, null, known))
        assertNull(CodyncTerminalRoute.pick("gone", "gone2", known))
        assertNull(CodyncTerminalRoute.pick(null, null, emptyList()))
    }
}
