package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

/** N-M5: side calls never inherit a high chat effort. */
class AgyEffortSideCallTest {
    @Test fun unsuffixedModelIsCapped() {
        assertEquals("claude-sonnet-5" to "medium", AgyEffort.sideCall("claude-sonnet-5", "max", "medium", emptyList()))
        assertEquals("claude-sonnet-5" to "low", AgyEffort.sideCall("claude-sonnet-5", "low", "medium", emptyList()))
        assertEquals("claude-sonnet-5" to "low", AgyEffort.sideCall("claude-sonnet-5", "high", "low", emptyList()))
        assertEquals("m" to "medium", AgyEffort.sideCall("m", "", "medium", emptyList()))
    }

    @Test fun suffixedModelSwapsToACheaperSibling() {
        val list = listOf("gemini-3.6-flash-low", "gemini-3.6-flash-medium", "gemini-3.6-flash-high")
        assertEquals("gemini-3.6-flash-medium", AgyEffort.sideCall("gemini-3.6-flash-high", "high", "medium", list).first)
        assertEquals("gemini-3.6-flash-low", AgyEffort.sideCall("gemini-3.6-flash-high", "high", "low", list).first)
        // Already cheap enough, or no sibling listed: the id stays (it owns its effort; no --effort is sent).
        assertEquals("gemini-3.6-flash-low", AgyEffort.sideCall("gemini-3.6-flash-low", "low", "medium", list).first)
        assertEquals("x-pro-max", AgyEffort.sideCall("x-pro-max", "max", "medium", list).first)
        assertEquals(null, AgyEffort.flagValue("gemini-3.6-flash-medium", "medium"))
    }
}
