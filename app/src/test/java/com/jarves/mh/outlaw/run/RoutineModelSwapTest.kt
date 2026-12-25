package com.jarves.mh.outlaw.run

import org.junit.Assert.assertEquals
import org.junit.Test

/** F5 S7: an Antigravity routine's model must not stay set globally after the routine. */
class RoutineModelSwapTest {
    private var model = "gemini-flash"
    private val applied = mutableListOf<String>()
    private val swap = RoutineModelSwap({ model }, { model = it; applied += it })

    @Test fun theRoutinesModelIsUsedForItsRun_andThePersonsChoiceComesBack() {
        swap.begin("gemini-pro")
        assertEquals("gemini-pro", model)
        swap.end()
        assertEquals("the person's own model again", "gemini-flash", model)
        assertEquals(listOf("gemini-pro", "gemini-flash"), applied)
    }

    @Test fun noModelOrTheSameModel_changesNothing() {
        swap.begin(null); swap.begin(" "); swap.begin("gemini-flash"); swap.end()
        assertEquals("gemini-flash", model)
        assertEquals(emptyList<String>(), applied)
    }

    @Test fun aModelThePersonPicksDuringTheRoutineIsKept() {
        swap.begin("gemini-pro")
        model = "gemini-ultra"
        swap.end()
        assertEquals("gemini-ultra", model)
    }

    @Test fun twoRoutinesInARow_restoreTheOriginalChoice() {
        swap.begin("gemini-pro")
        swap.end()
        swap.begin("gemini-lite")
        swap.end()
        assertEquals("gemini-flash", model)
        swap.end()
        assertEquals("a second end is a no-op", "gemini-flash", model)
    }
}
