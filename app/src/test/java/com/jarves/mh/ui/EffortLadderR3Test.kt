package com.jarves.mh.ui

import com.jarves.mh.runtime.AgyEffort
import com.jarves.mh.runtime.antigravityCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** R3-M1: one "has an effort ladder" rule for the command line, the composer pill and the sheet. */
class EffortLadderR3Test {
    private val models = listOf(
        "gemini-3.6-flash-low", "gemini-3.6-flash-medium", "gemini-3.6-flash-high",
        "claude-sonnet-5-5", "gpt-oss-120b-medium",
    )

    private fun effortArg(command: List<String>): String? =
        command.indexOf("--effort").takeIf { it >= 0 }?.let { command[it + 1] }

    @Test fun noLadderModelSendsNoFlagShowsNoPillEffortAndNoSheetChips() {
        val model = "claude-sonnet-5-5"
        val stored = "high"
        assertNull(effortArg(antigravityCommand(model, stored, null)))
        assertNull(composerEffortFor(model, stored))
        assertNull(agyEffortLabelRes(composerEffortFor(model, stored)))
        assertTrue(effortsFor(models, model).isEmpty())
    }

    @Test fun suffixedModelShowsItsOwnEffortAndSendsNone() {
        val model = "gemini-3.6-flash-high"
        assertNull(effortArg(antigravityCommand(model, "max", null)))
        assertEquals("high", composerEffortFor(model, "max"))
        assertEquals(com.jarves.mh.R.string.chat_effort_high, agyEffortLabelRes(composerEffortFor(model, "max")))
        assertEquals(listOf("low", "medium", "high"), effortsFor(models, model))
    }

    @Test fun defaultModelSendsAndShowsTheChosenEffort() {
        assertEquals("xhigh", effortArg(antigravityCommand("", "xhigh", null)))
        assertEquals("xhigh", composerEffortFor("", "xhigh"))
        assertEquals(AgyEffort.FLAG_VALUES, effortsFor(models, ""))
    }

    @Test fun pillAndCommandAgreeForEveryModelAndEffort() {
        (models + "").forEach { model ->
            (AgyEffort.FLAG_VALUES + listOf("minimal", "", "turbo")).forEach { stored ->
                val sent = effortArg(antigravityCommand(model, stored, null))
                val shown = composerEffortFor(model, stored)
                // What the pill shows is what is sent, or the model's own suffix when nothing is sent.
                assertEquals("$model/$stored", sent ?: AgyEffort.suffixOf(model), shown)
            }
        }
    }
}
