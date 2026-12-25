package com.jarves.mh.ui.myagents

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Outlaw 0.1.1 (Guest 2026-10-31: the Agents area as a messaging app; Stitch review: the top carousel repeated the first
 * rows). One row per agent and no strip above; a working agent's row says « en train d'écrire… » where its last message
 * goes, and the time of the last message stays on the right. RED on fee097c7.
 */
class Outlaw011AgentsChatListTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }

    @Test fun oneRowPerAgent_typingInThePreview() {
        val list = File(main, "java/com/jarves/mh/ui/myagents/AgentsListB3.kt").readText()
        assertFalse("no featured strip", list.contains("FeaturedStrip("))
        // 0.2.2 item 3 (Guest 3 Nov): a working agent's row says its real step through the shared mapping, not always « en train d'écrire… ».
        assertTrue(list.contains("LiveStatus.label("))
        assertFalse("the running state is no longer the time", list.contains("if (r.running) stringResource(R.string.v2_agents_running) else r.at"))
        val fr = File(main, "res/values-fr").listFiles()!!.joinToString("\n") { it.readText() }
        assertEquals("en train d’écrire…", Regex("<string name=\"o11_typing\">([^<]*)</string>").find(fr)?.groupValues?.get(1))
    }
}
