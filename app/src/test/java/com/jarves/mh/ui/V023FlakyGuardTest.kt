package com.jarves.mh.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 0.2.3 (HANDOFF-022-FINAL): V020Shots.agentsPinned read the real clock, so its golden (« 14:02 », « Hier »…) changed
 * whenever recording and verifying fell in different hours. The shot must run on a fixed clock.
 */
class V023FlakyGuardTest {
    private fun test(path: String): String {
        val root = listOf(File("src/test/java"), File("app/src/test/java")).first { it.isDirectory }
        return File(root, path).readText()
    }

    @Test fun agentsPinnedRunsOnAFixedClock() {
        val body = test("com/jarves/mh/ui/V020Shots.kt").substringAfter("fun agentsPinned()").substringBefore("@Test fun")
        assertFalse("no real clock in the agents_pinned golden", body.contains("System.currentTimeMillis"))
        assertTrue("the list's clock is pinned", body.contains("LocalAgentClock provides"))
    }
}
