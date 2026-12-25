package com.jarves.mh.harness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryPreambleTest {
    @Test fun emptyHistoryGivesNull() {
        assertNull(HistoryPreamble.build(emptyList()))
        assertNull(HistoryPreamble.build(listOf(HistoryPreamble.Turn(true, "   "))))
    }

    @Test fun keepsTurnsInOrderWithRoles() {
        val p = HistoryPreamble.build(listOf(
            HistoryPreamble.Turn(true, "make a todo app"),
            HistoryPreamble.Turn(false, "Done:\n created index.html"),
        ))!!
        assertTrue(p.startsWith("<earlier_conversation>"))
        assertTrue(p.endsWith("</earlier_conversation>"))
        val user = p.indexOf("User: make a todo app")
        val assistant = p.indexOf("Assistant: Done: created index.html")
        assertTrue(user in 0 until assistant)
    }

    @Test fun clipsLongTurnsAndDropsOldestFirst() {
        val turns = (1..40).map { HistoryPreamble.Turn(it % 2 == 1, "turn $it " + "x".repeat(1000)) }
        val p = HistoryPreamble.build(turns, maxTotal = 3000, maxTurn = 500)!!
        assertTrue(p.contains("turn 40 "))
        assertFalse(p.contains("turn 1 x"))
        assertTrue(p.contains("older turns omitted"))
        p.lines().filter { it.startsWith("User: ") || it.startsWith("Assistant: ") }.forEach {
            assertTrue(it.length <= "Assistant: ".length + 500)
        }
    }

    @Test fun singleHugeTurnStillKept() {
        val p = HistoryPreamble.build(listOf(HistoryPreamble.Turn(true, "y".repeat(10_000))), maxTotal = 100, maxTurn = 700)!!
        assertEquals(1, p.lines().count { it.startsWith("User: ") })
    }
}
