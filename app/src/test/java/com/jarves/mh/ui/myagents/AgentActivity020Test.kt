package com.jarves.mh.ui.myagents

import com.jarves.mh.outlaw.agents.PersonalAgent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** OUTLAW 0.2.0 D3: the activity mapper never shows plumbing — no tool id, no path, no stack trace, no exception. */
class AgentActivity020Test {
    private val a = PersonalAgent(id = "a1", name = "Jules", role = "r")
    private fun row(t: String, running: Boolean = false) = AgentTaskRowUi(a, "p", "c", t, running, "hier")

    @Test fun plumbingIsRemoved() {
        assertEquals("Refais le logo", AgentActivity.clean("Refais le logo"))
        assertEquals("Lis notes.md", AgentActivity.clean("Lis /data/user/0/ci.outlaw.harness/files/projects/a/notes.md"))
        assertEquals("Cherche dans le drive", AgentActivity.clean("Cherche dans le drive mcp__drive__search"))
        val trace = "Build failed java.lang.IllegalStateException: boom\n\tat com.x.Y.run(Y.kt:12)\nCaused by: x"
        val cleaned = AgentActivity.clean(trace)
        assertFalse(cleaned, cleaned.contains("Exception") || cleaned.contains("at com.") || cleaned.contains("Caused"))
        assertEquals("a raw tool name alone is not a line", "", AgentActivity.clean("bash"))
    }

    @Test fun runningFirstThenTheRestUnreadableDropped() {
        val l = AgentActivity.lines(listOf(row("Relis la PR"), row("Bash"), row("Refais le logo", running = true)))
        assertEquals(listOf("Refais le logo", "Relis la PR"), l.map { it.title })
        assertTrue(l.first().running)
    }
}
