package com.jarves.mh.outlaw.herdr

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.5 item 8: Herdr's agent list → Outlaw's Agents panel (shapes read from a real herdr 0.9.5 server, Nov 7). */
class V025HerdrTest {
    private val list = """{"id":"r1","result":{"type":"agent_list","agents":[
        {"terminal_id":"t1","agent":"claude","name":"Jules","agent_status":"working","workspace_id":"w1","tab_id":"w1:t1","pane_id":"w1:p1","focused":false,"state_change_seq":4,"cwd":"/root/projets/site","revision":0},
        {"terminal_id":"t2","agent":"codex","agent_status":"blocked","workspace_id":"w2","tab_id":"w2:t1","pane_id":"w2:p1","focused":false,"state_change_seq":7,"revision":0},
        {"terminal_id":"t3","agent":"grok","agent_status":"blocked","workspace_id":"w3","tab_id":"w3:t1","pane_id":"w3:p1","state_change_seq":9},
        {"terminal_id":"t4","agent":"opencode","agent_status":"done","workspace_id":"w4","tab_id":"w4:t1","pane_id":"w4:p1","state_change_seq":2},
        {"terminal_id":"t5","agent_status":"unknown","workspace_id":"w5","tab_id":"w5:t1","pane_id":"w5:p1"}]}}"""

    @Test fun statesAndFilter() {
        val agents = Herdr.parseAgents(list, lastLines = mapOf("w3:p1" to "Je pousse sur main ?"))
        assertEquals(listOf("Jules", "codex", "grok", "opencode", "w5:p1"), agents.map { it.name })
        assertEquals(listOf(Herdr.State.TRAVAILLE, Herdr.State.BLOQUE, Herdr.State.QUESTION, Herdr.State.FINI, Herdr.State.INACTIF), agents.map { it.state })
        assertEquals("a question first, then blocked", listOf("w3:p1", "w2:p1", "w1:p1", "w4:p1", "w5:p1"), Herdr.filter(agents, null).map { it.paneId })
        assertEquals(listOf("w2:p1"), Herdr.filter(agents, Herdr.State.BLOQUE).map { it.paneId })
        assertEquals(1, Herdr.counts(agents)[Herdr.State.QUESTION])
        assertTrue(Herdr.parseAgents("nope").isEmpty())
    }

    @Test fun eachChangeOnce() {
        val before = Herdr.parseAgents(list)
        val after = Herdr.parseAgents(list.replace("\"agent_status\":\"working\"", "\"agent_status\":\"done\""))
        val c = Herdr.changes(before, after)
        assertEquals(1, c.size)
        assertEquals(Herdr.State.TRAVAILLE, c[0].from); assertEquals(Herdr.State.FINI, c[0].to)
        assertTrue("nothing new, nothing said", Herdr.changes(after, after).isEmpty())
        assertEquals("an idle newcomer is not news", listOf("w1:p1", "w2:p1", "w3:p1", "w4:p1"), Herdr.changes(emptyList(), before).map { it.agent.paneId })
    }

    @Test fun requestsAndWorktrees() {
        val p = JSONObject(Herdr.prompt("w2:p1", "Relis la PR de Jules"))
        assertEquals("agent.prompt", p.getString("method"))
        assertEquals("w2:p1", p.getJSONObject("params").getString("target"))
        assertEquals("done", p.getJSONObject("params").getJSONObject("wait").getJSONArray("until").getString(0))
        assertTrue(Herdr.agentList().endsWith("\n"))
        assertEquals("outlaw/mariner-2", Herdr.branchFor("Mariner 2"))
        assertEquals("outlaw/elodie", Herdr.branchFor("Élodie"))
        assertEquals("outlaw/agent", Herdr.branchFor("✨"))
        assertEquals("outlaw/jules", JSONObject(Herdr.worktreeCreate("/root/p", "Jules")).getJSONObject("params").getString("branch"))
        assertNull(Herdr.errorOf("""{"id":"x","result":{"type":"ok"}}"""))
        assertEquals("server_not_running", Herdr.errorOf("""{"id":"x","error":{"code":"server_not_running","message":"…"}}"""))
    }
}
