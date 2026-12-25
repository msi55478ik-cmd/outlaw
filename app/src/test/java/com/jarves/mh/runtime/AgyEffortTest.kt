package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** M1: the effort shown is the effort sent. */
class AgyEffortTest {
    private fun effortArg(command: List<String>): String? =
        command.indexOf("--effort").takeIf { it >= 0 }?.let { command[it + 1] }

    @Test fun modelWithoutEffortLadderGetsNoEffortFlag() {
        // R3-M1: an id agy lists without an effort suffix has no ladder: nothing sent, nothing shown.
        listOf("low", "high", "xhigh", "max").forEach { stored ->
            val command = antigravityCommand("claude-sonnet-5-5", stored, null)
            assertEquals("claude-sonnet-5-5", command[command.indexOf("--model") + 1])
            assertNull(effortArg(command))
            assertNull(AgyEffort.effective("claude-sonnet-5-5", stored))
            assertNull(AgyEffort.flagValue("claude-sonnet-5-5", stored))
        }
        assertFalse(AgyEffort.takesFlag("claude-sonnet-5-5"))
        assertTrue(AgyEffort.takesFlag(""))
    }

    @Test fun modelWithSuffixOwnsItsEffort() {
        val command = antigravityCommand("gemini-3.6-flash-high", "max", "c1")
        assertNull(effortArg(command))
        assertEquals("high", AgyEffort.effective("gemini-3.6-flash-high", "max"))
        assertEquals("minimal", AgyEffort.effective("gpt-oss-120b-minimal", "low"))
        assertNull(AgyEffort.flagValue("gpt-oss-120b-minimal", "low"))
    }

    @Test fun defaultModelPassesEveryValidEffort() {
        AgyEffort.FLAG_VALUES.forEach { effort ->
            val command = antigravityCommand("", effort, null)
            assertFalse("--model" in command)
            assertEquals(effort, effortArg(command))
        }
    }

    @Test fun unknownEffortIsNeverSentNorShown() {
        assertNull(effortArg(antigravityCommand("", "turbo", null)))
        assertNull(effortArg(antigravityCommand("claude-sonnet-4-6", "minimal", null)))
        assertNull(AgyEffort.effective("claude-sonnet-4-6", "turbo"))
        assertNull(AgyEffort.effective("", ""))
    }

    @Test fun planModeKeepsEffort() {
        val command = antigravityCommand("", "high", null, mode = com.jarves.mh.harness.AgyMode.PLAN)
        assertEquals(listOf("--mode", "plan"), command.subList(command.indexOf("--mode"), command.indexOf("--mode") + 2))
        assertEquals("high", effortArg(command))
        assertFalse("--dangerously-skip-permissions" in command)
    }

    @Test fun reviewModeAcceptsEditsWithoutSkippingPermissions() {
        val command = antigravityCommand("", "high", null, mode = com.jarves.mh.harness.AgyMode.REVIEW)
        assertEquals(listOf("--mode", "accept-edits"), command.subList(command.indexOf("--mode"), command.indexOf("--mode") + 2))
        assertFalse("--dangerously-skip-permissions" in command)
    }

    @Test fun autoModeSkipsPermissions() {
        val command = antigravityCommand("", "high", null, mode = com.jarves.mh.harness.AgyMode.AUTO)
        assertTrue("--dangerously-skip-permissions" in command)
        assertFalse("--mode" in command)
    }
}
