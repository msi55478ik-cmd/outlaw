package com.jarves.mh.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** R2-M3: a failed command shows its end, and "Voir tout" can always reach the error. */
class ToolOutputViewTest {
    private val log = (1..40).joinToString("\n") { "PASS test $it" } + "\nFAIL src/cart.test.ts\nTests: 1 failed, 40 passed"

    @Test fun failedOrCommand_showsTheTail_withHiddenCount() {
        val v = toolOutputView(log, showAll = false, tail = true)
        assertTrue(v.text.endsWith("Tests: 1 failed, 40 passed"))
        assertTrue(v.text.contains("FAIL src/cart.test.ts"))
        assertEquals(12, v.text.lines().size)
        assertEquals(30, v.hiddenAbove)
    }

    @Test fun readOutput_keepsTheHead() {
        val v = toolOutputView(log, showAll = false, tail = false)
        assertTrue(v.text.startsWith("PASS test 1\n"))
        assertEquals(0, v.hiddenAbove)
    }

    @Test fun showAll_hugeLog_keepsTheEnd() {
        val huge = (1..3_000).joinToString("\n") { "line $it of gradle output" } + "\nBUILD FAILED"
        val v = toolOutputView(huge, showAll = true, tail = true)
        assertTrue(v.headOmitted)
        assertTrue(v.text.endsWith("BUILD FAILED"))
        assertTrue(v.text.length <= TOOL_FULL_OUTPUT_CHARS)
        assertTrue(v.text.startsWith("line ")) // cut on a line boundary
        val small = toolOutputView(log, showAll = true, tail = true)
        assertFalse(small.headOmitted)
        assertEquals(log, small.text)
    }

    @Test fun errorLines_areTinted() {
        val s = highlightErrorLines("PASS a\nFAIL b\nnpm ERR! code 1\nok", Color.Red)
        val tinted = s.spanStyles.map { s.text.substring(it.start, it.end) }
        assertEquals(listOf("FAIL b", "npm ERR! code 1"), tinted)
    }
}
