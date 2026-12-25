package com.jarves.mh.outlaw.agui

import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.5 item 7 (LOOP_STUDY_025 §4: AG-UI, ag-ui-protocol MIT): the native loop's events read as the AG-UI stream —
 * run, steps, text messages, tool calls with their results — in an order the verifier accepts; a run waiting for the
 * person ends as an « interrupt ».
 */
class V025AgUiTest {
    private val call = ToolCall("c1", "read_file", """{"path":"a.txt"}""")

    @Test fun engineEventsBecomeAValidStream() {
        val a = EngineEventAdapter("thread-1")
        val out = listOf(
            EngineEvent.RunStarted("r1"),
            EngineEvent.StepStarted("r1", 1),
            EngineEvent.Text("r1", "Je "),
            EngineEvent.Text("r1", "regarde."),
            EngineEvent.ToolStarted("r1", call, "a.txt"),
            EngineEvent.ToolFinished("r1", call, "lu", failed = false),
            EngineEvent.StepStarted("r1", 2),
            EngineEvent.Text("r1", "C’est fait."),
            EngineEvent.RunEnded("r1", RunEnd.DONE),
        ).flatMap { a.map(it) }
        val types = out.map { it.type }
        assertEquals(
            listOf(
                "RUN_STARTED", "STEP_STARTED", "TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_END",
                "TOOL_CALL_START", "TOOL_CALL_ARGS", "TOOL_CALL_END", "TOOL_CALL_RESULT", "STEP_FINISHED",
                "STEP_STARTED", "TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_END", "STEP_FINISHED", "RUN_FINISHED",
            ),
            types,
        )
        val v = AgUiVerifier()
        out.forEach { assertNull("${it.type} accepted", v.accept(it)) }
        assertEquals("thread-1", (out.first() as AgUiEvent.RunStarted).threadId)
        assertEquals("RUN_FINISHED", out.last().toJson().getString("type"))
        assertEquals("""{"path":"a.txt"}""", (out[7] as AgUiEvent.ToolCallArgs).delta)
    }

    @Test fun waitingForThePersonIsAnInterrupt() {
        val a = EngineEventAdapter("t")
        val out = listOf(
            EngineEvent.RunStarted("r1"), EngineEvent.StepStarted("r1", 1),
            EngineEvent.AwaitingApproval("r1", call, "Lire a.txt"),
            EngineEvent.RunEnded("r1", RunEnd.PARKED, "en attente"),
        ).flatMap { a.map(it) }
        val end = out.last() as AgUiEvent.RunFinished
        assertEquals("interrupt", end.outcome)
        assertEquals("c1", end.interrupts.single().toolCallId)
        val v = AgUiVerifier(); out.forEach { assertNull(v.accept(it)) }
    }

    @Test fun aFailureIsARunError() {
        val a = EngineEventAdapter("t")
        val out = listOf(EngineEvent.RunStarted("r1"), EngineEvent.Text("r1", "x"), EngineEvent.RunEnded("r1", RunEnd.FAILED, "clé refusée")).flatMap { a.map(it) }
        assertEquals("RUN_ERROR", out.last().type)
        assertEquals("TEXT_MESSAGE_END", out[out.size - 2].type)
    }

    @Test fun theVerifierRefusesBadOrders() {
        assertNotNull(AgUiVerifier().accept(AgUiEvent.TextMessageContent("m", "x")))
        val v = AgUiVerifier()
        assertNull(v.accept(AgUiEvent.RunStarted("t", "r")))
        assertNotNull("content of a message never started", v.accept(AgUiEvent.TextMessageContent("m", "x")))
        assertNull(v.accept(AgUiEvent.TextMessageStart("m")))
        assertNotNull("started twice", v.accept(AgUiEvent.TextMessageStart("m")))
        assertNotNull("run finished with a message open", v.accept(AgUiEvent.RunFinished("t", "r")))
        assertNull(v.accept(AgUiEvent.TextMessageEnd("m")))
        assertNotNull("result before the call ended", v.accept(AgUiEvent.ToolCallResult("x", "c9", "ok")))
        assertNull(v.accept(AgUiEvent.RunFinished("t", "r")))
        assertNotNull("nothing after the end", v.accept(AgUiEvent.StepStarted("s")))
        assertTrue(AgUiEvent.RunError("boom").toJson().getString("message") == "boom")
    }
}
