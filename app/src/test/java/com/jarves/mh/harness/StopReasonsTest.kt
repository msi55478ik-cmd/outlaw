package com.jarves.mh.harness

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.StopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StopReasonsTest {
    @Test fun classifiesRuntimeWords() {
        assertEquals(StopReason.USER, StopReasons.classify("Stopped by user"))
        assertEquals(StopReason.QUOTA, StopReasons.classify("Your Antigravity account is out of credits. Check the account plan or wait for credits to reset."))
        assertEquals(StopReason.QUOTA, StopReasons.classify("rpc error: code = ResourceExhausted desc = RESOURCE_EXHAUSTED: quota"))
        assertEquals(StopReason.AUTH, StopReasons.classify("Antigravity needs Google sign-in. Open Settings → Coding agent."))
        assertEquals(StopReason.NETWORK, StopReasons.classify("dial tcp: lookup generativelanguage.googleapis.com: no such host"))
        assertEquals(StopReason.TIMEOUT, StopReasons.classify("context deadline exceeded"))
        assertEquals(StopReason.MODEL_UNAVAILABLE, StopReasons.classify("The selected Antigravity model is unavailable. Refresh models in Settings."))
        assertEquals(StopReason.NOT_INSTALLED, StopReasons.classify("Antigravity CLI is not installed."))
        assertEquals(StopReason.TIME_LIMIT, StopReasons.classify("Antigravity reached the 60-minute task limit. Your files were kept."))
        assertEquals(StopReason.CRASH, StopReasons.classify("Antigravity exited with code 2"))
        assertEquals(StopReason.UNKNOWN, StopReasons.classify("something odd"))
        assertEquals(StopReason.UNKNOWN, StopReasons.classify("  "))
    }

    @Test fun modelChangeOnlyForQuotaAndModel() {
        assertTrue(StopReasons.suggestsModelChange(StopReason.QUOTA))
        assertTrue(StopReasons.suggestsModelChange(StopReason.MODEL_UNAVAILABLE))
        assertFalse(StopReasons.suggestsModelChange(StopReason.NETWORK))
        assertFalse(StopReasons.suggestsModelChange(null))
    }

    @Test fun legacyTitlesMapToTypedKinds() {
        assertEquals(ActivityKind.THINK, ActivityItem("Think", "x").kind)
        assertEquals(ActivityKind.STOPPED, ActivityItem("Task stopped", "x").kind)
        assertEquals("Bash", ActivityItem("Running Bash", "ls").tool)
        assertEquals(ActivityKind.TOOL, ActivityItem("Read completed", "a.kt").kind)
        assertEquals(ActivityKind.GENERIC, ActivityItem("Task completed", "done").kind)
        assertNull(ActivityItem("Task completed", "done").tool)
        // A localized title never turns into a typed marker by accident.
        assertEquals(ActivityKind.GENERIC, ActivityItem("Réflexion", "x").kind)
        assertEquals(ActivityKind.THINK, ActivityItem("Réflexion", "x", kind = ActivityKind.THINK).kind)
    }
}
