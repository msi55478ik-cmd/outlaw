package com.jarves.mh.ui.myagents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 0.2.0 (carried): the running task's compact card says « depuis 2 min », in whole minutes, changing once a minute. */
class RunningCard020Test {
    private val start = 1_000_000_000L

    @Test fun minutesOnly() {
        assertNull(AgentActivity.sinceMinutes(0L, start))
        assertEquals(0, AgentActivity.sinceMinutes(start, start + 59_000L))
        assertEquals(1, AgentActivity.sinceMinutes(start, start + 60_000L))
        assertEquals(2, AgentActivity.sinceMinutes(start, start + 130_000L))
        assertEquals(0, AgentActivity.sinceMinutes(start, start - 5_000L))
        assertEquals(50_000L, AgentActivity.msToNextMinute(start, start + 130_000L))
    }

    @Test fun theRunningLineKeepsItsStart() {
        val a = com.jarves.mh.outlaw.agents.PersonalAgent(id = "a", name = "Jules", role = "")
        val lines = AgentActivity.lines(listOf(AgentTaskRowUi(a, "p", "c", "Trier mes mails", true, "", startedAt = start)))
        assertEquals(start, lines.single().startedAt)
    }

    @Test fun staticUnderReducedMotionAndNeverPerSecond() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val src = File(main, "java/com/jarves/mh/ui/myagents/AgentPage020.kt").readText()
        val card = src.substringAfter("fun RunningTaskCard(").substringBefore("private fun StopRound")
        assertTrue(card.contains("if (reduced) null else"))
        assertTrue(src.contains("AgentActivity.msToNextMinute("))
    }
}
