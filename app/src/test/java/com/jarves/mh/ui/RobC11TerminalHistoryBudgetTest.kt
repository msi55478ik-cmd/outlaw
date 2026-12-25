package com.jarves.mh.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** C11: the saved terminal history stays near its budget; the newest lines keep their output first. */
class RobC11TerminalHistoryBudgetTest {
    @Test fun aHundredHugeLinesFitTheBudgetAndTheNewestIsWhole() {
        val lines = (1..100).map { TerminalOutputLine(command = "build $it", output = "x".repeat(150_000) + "fin $it", exitCode = 0) }
        val kept = TerminalHistoryBudget.trim(lines, perLineMax = 200_000, budget = 1_000_000)
        assertEquals(100, kept.size)
        assertTrue(kept.sumOf { it.output.length } <= 1_000_000)
        assertEquals(lines.last().output, kept.last().output)
        assertTrue(kept.first().output.isEmpty())
        assertEquals("build 1", kept.first().command)
    }

    @Test fun smallHistoriesAreUntouched() {
        val lines = (1..5).map { TerminalOutputLine(command = "ls", output = "a\nb", exitCode = 0) }
        assertEquals(lines, TerminalHistoryBudget.trim(lines, perLineMax = 200_000))
    }
}
