package com.jarves.mh.outlaw.agent

import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.testing.FakeTool
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.7 item 1 (Guest, Nov 9: « la boucle actuelle est nulle, même pas digne d'un agent IA »). A scripted fake engine runs
 * a 5-step task through the real native loop: plan → act → observe → continue until done, every step visible as events;
 * and the 3-strike rule (Hermes turn_tool_validation.py L134): the same tool failing three times in a row stops the run
 * and the agent asks the person instead of looping.
 */
class V027AgentLoopTest {
    private fun ok(name: String) = FakeTool(name, ToolAccess.READ) { ToolOutcome(content = "ok $name", summary = "ok") }
    private fun failing(name: String) = FakeTool(name, ToolAccess.READ) { ToolOutcome(content = "error: permission denied\nmore", summary = "Échec", isError = true) }

    @Test fun aFiveStepTaskRunsToTheEnd_eachStepVisible() = runBlocking {
        val tools = listOf(ok("read_file"), ok("grep"), ok("bash"), ok("web_fetch"))
        val provider = FakeProvider(listOf(
            H4.call("1", "read_file", "{\"path\":\"README.md\"}"),
            H4.call("2", "grep", "{\"path\":\"TODO\"}"),
            H4.call("3", "bash", "{\"path\":\"./gradlew test\"}"),
            H4.call("4", "web_fetch", "{\"path\":\"https://example.org\"}"),
            H4.say("Fait : lu le README, trouvé 2 TODO, tests verts, doc vérifiée."),
        ))
        val events = mutableListOf<EngineEvent>()
        val r = H4.loop(provider, ToolRegistry(tools), H4Port()).run(H4.input()) { events += it }
        assertEquals(RunEnd.DONE, r.end)
        assertEquals(listOf("read_file", "grep", "bash", "web_fetch"), events.filterIsInstance<EngineEvent.ToolStarted>().map { it.call.name })
        assertEquals(4, events.filterIsInstance<EngineEvent.ToolFinished>().count { !it.failed })
        // Each result went back to the model before the next step (observe → continue).
        assertEquals(4, r.transcript.filterIsInstance<ModelMessage.ToolReply>().size)
        assertTrue("the final summary is the agent's last words", events.filterIsInstance<EngineEvent.Text>().joinToString("") { it.text }.contains("tests verts"))
    }

    @Test fun threeFailuresOfOneTool_theAgentStopsAndAsks() = runBlocking {
        val provider = FakeProvider(listOf(
            H4.call("a", "bash", "{}"), H4.call("b", "bash", "{}"), H4.call("c", "bash", "{}"),
            H4.call("d", "bash", "{}"), H4.say("je réessaie encore"),
        ))
        val events = mutableListOf<EngineEvent>()
        val r = H4.loop(provider, ToolRegistry(listOf(failing("bash"))), H4Port()).run(H4.input()) { events += it }
        assertEquals(RunEnd.DONE, r.end)
        assertEquals("no fourth try", 3, events.filterIsInstance<EngineEvent.ToolStarted>().size)
        // 0.2.7 polish: plain words — the cause, never the tool name nor the raw error.
        assertTrue("it asks the person: ${r.detail}", r.detail.endsWith("?") && r.detail.contains("il me manque une autorisation") && !r.detail.contains("bash") && !r.detail.contains("permission denied"))
        assertTrue(events.any { it is EngineEvent.Note && it.title == OutlawAgentLoop.ASK_TITLE })
        val last = r.transcript.last()
        assertTrue("the question is the agent's last message", last is ModelMessage.Assistant && last.text == r.detail)
    }

    @Test fun aSuccessInBetweenResetsTheCount() {
        val s = LoopGuards.FailStreak()
        assertNull(s.record("bash", true, "e"))
        assertNull(s.record("bash", true, "e"))
        assertNull(s.record("bash", false, ""))
        assertNull(s.record("bash", true, "e"))
        assertNull(s.record("read_file", true, "e"))
        assertNull(s.record("bash", true, "e"))
        assertTrue(s.record("bash", true, "boom")!!.startsWith(LoopGuards.ASK_PREFIX))
    }
}
