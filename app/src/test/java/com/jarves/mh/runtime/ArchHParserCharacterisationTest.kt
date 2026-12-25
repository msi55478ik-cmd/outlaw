package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ARCH-H ARCH-11 (item 24): characterisation tests for the pure stream parsers the CLI bridges use.
 * Recorded-style lines in, events out, so a parser change that alters what the chat shows is caught here
 * instead of on a phone. These pin today's behaviour (they pass on the 1.2.7 code by design).
 */
class ArchHParserCharacterisationTest {
    @Test
    fun antigravityLinesMapToEvents() {
        val p = AntigravityEventParser::parse
        assertEquals(AntigravityParsedEvent.Initialized("c-1"), p("""{"event":"init","conversation_id":"c-1"}"""))
        assertNull("blank conversation id", p("""{"event":"init","conversation_id":""}"""))
        assertEquals(AntigravityParsedEvent.Text("Bon"), p("""{"event":"step_update","step_update":{"text_delta":"Bon"}}"""))
        assertEquals(
            AntigravityParsedEvent.Thinking("hmm"),
            p("""{"event":"step_update","step_update":{"thinking_delta":"hmm"}}"""),
        )
        assertEquals(
            AntigravityParsedEvent.ToolStarted("Bash", "ls -la /x"),
            p("""{"event":"step_update","step_update":{"step_type":"TOOL_CALL","tool_name":"run_command","state":"RUNNING","tool_info":{"parameters":{"CommandLine":"ls -la   /x"}}}}"""),
        )
        assertEquals(
            "tool output is redacted and its line ends normalised",
            AntigravityParsedEvent.ToolCompleted("Read", "api_key=••••\nok", failed = false),
            p("""{"event":"step_update","step_update":{"step_type":"TOOL_CALL","tool_name":"view_file","state":"DONE","tool_info":{"output":"api_key=abc123\r\nok"}}}"""),
        )
        assertEquals(
            AntigravityParsedEvent.ToolCompleted("Search", "boom token: ••••", failed = true),
            p("""{"event":"step_update","step_update":{"step_type":"TOOL_CALL","tool_name":"grep_search","state":"ERROR","tool_info":{"error":{"message":"boom   token: zz"}}}}"""),
        )
        assertEquals(
            AntigravityParsedEvent.Result("c-1", "SUCCESS", "Fini", null, 120L),
            p("""{"event":"result","result":{"conversation_id":"c-1","status":"SUCCESS","response":"Fini","usage":{"input_tokens":100,"cache_read_tokens":20}}}"""),
        )
        assertEquals(
            "a flat result without status is an ERROR with no usage",
            AntigravityParsedEvent.Result(null, "ERROR", null, "x", null),
            p("""{"event":"result","error":"x"}"""),
        )
        assertNull("unknown event types are ignored", p("""{"event":"telemetry","x":1}"""))
        assertNull("a non-JSON line is ignored", p("agy: warn something"))
        assertNull("a step with nothing to show", p("""{"event":"step_update","step_update":{"step_type":"PLANNER_RESPONSE"}}"""))
    }

    @Test
    fun dshHeadlessLinesAreClassified() {
        assertEquals(DshLine.ReasoningHeading, DshHeadlessParser.parseLine("dsh: reasoning:"))
        assertEquals(DshLine.Reasoning("je pense"), DshHeadlessParser.parseLine("  dsh: reasoning: je pense "))
        assertEquals(DshLine.Diagnostic("retrying"), DshHeadlessParser.parseLine("dsh: retrying"))
        assertEquals(DshLine.Diagnostic("dsh:"), DshHeadlessParser.parseLine("dsh:"))
        assertEquals(DshLine.Answer("Bonjour"), DshHeadlessParser.parseLine("Bonjour  "))
    }

    @Test
    fun dshSdkFramesMapToEvents() {
        val p = DshSdkProtocolParser("s1")
        assertEquals(DshSdkProtocolEvent.Initialized, p.parseLine("""{"jsonrpc":"2.0","id":1,"result":{}}"""))
        assertEquals(DshSdkProtocolEvent.PromptAccepted, p.parseLine("""{"jsonrpc":"2.0","id":2,"result":{}}"""))
        assertEquals(DshSdkProtocolEvent.ShutdownAcknowledged, p.parseLine("""{"jsonrpc":"2.0","id":3,"result":{}}"""))
        assertEquals(DshSdkProtocolEvent.Ignored, p.parseLine("""{"jsonrpc":"2.0","id":9,"result":{}}"""))
        assertEquals(DshSdkProtocolEvent.Failed("bad"), p.parseLine("""{"id":2,"error":{"message":"bad"}}"""))
        assertEquals(
            DshSdkProtocolEvent.Failed("DeepSeek Harness SDK request 2 failed"),
            p.parseLine("""{"id":2,"error":{"message":"null"}}"""),
        )
        assertEquals(DshSdkProtocolEvent.Failed("oops"), p.parseLine("dsh: oops"))
        assertEquals(DshSdkProtocolEvent.Failed(DshFailure.UNSPECIFIED.message), p.parseLine("dsh:"))
        assertEquals(DshSdkProtocolEvent.Ignored, p.parseLine("random noise"))
        assertEquals(
            DshSdkProtocolEvent.Status(true),
            p.parseLine("""{"method":"session.status","params":{"sessionId":"s1","status":"running"}}"""),
        )
        assertEquals(
            "another session's status is ignored",
            DshSdkProtocolEvent.Ignored,
            p.parseLine("""{"method":"session.status","params":{"sessionId":"other","status":"running"}}"""),
        )
        fun end(reason: String) =
            p.parseLine("""{"method":"session.event","params":{"sessionId":"s1","event":{"type":"turn/end","data":{"reason":$reason}}}}""")
        assertEquals(DshSdkProtocolEvent.TurnCompleted, end("""{"kind":"done"}"""))
        assertEquals(DshSdkProtocolEvent.Failed(DshFailure.BLOCKED.message), end("""{"kind":"blocked"}"""))
        assertEquals(DshSdkProtocolEvent.Failed("quota"), end("""{"kind":"error","error":{"message":"quota"}}"""))
        assertEquals(DshSdkProtocolEvent.Failed(DshFailure.TURN_FAILED.message), end("""{"kind":"error","error":{}}"""))
    }

    @Test
    fun dshSdkStreamingStateIsKeptPerBlock() {
        val p = DshSdkProtocolParser("s1")
        fun chunk(c: String) =
            """{"jsonrpc":"2.0","method":"session.event","params":{"sessionId":"s1","event":{"type":"assistant/chunk","data":{"turn":1,"step":0,"chunk":$c}}}}"""
        assertEquals(
            DshSdkProtocolEvent.Reasoning(1_000_000L, "Je", startsNewBlock = true, isFinal = false),
            p.parseLine(chunk("""{"index":0,"type":"reasoning-delta","text":"Je"}""")),
        )
        assertEquals(
            DshSdkProtocolEvent.Reasoning(1_000_000L, "Je pense", startsNewBlock = false, isFinal = false),
            p.parseLine(chunk("""{"index":0,"type":"reasoning-delta","text":" pense"}""")),
        )
        assertEquals(
            "block-end with no text keeps the streamed reasoning",
            DshSdkProtocolEvent.Reasoning(1_000_000L, "Je pense", startsNewBlock = false, isFinal = true),
            p.parseLine(chunk("""{"index":0,"type":"block-end","block":{"type":"reasoning","text":""}}""")),
        )
        assertEquals(DshSdkProtocolEvent.AssistantText("Sal"), p.parseLine(chunk("""{"index":1,"type":"text-delta","text":"Sal"}""")))
        assertEquals(
            "a streamed text block's completed copy is not shown twice",
            DshSdkProtocolEvent.Ignored,
            p.parseLine(chunk("""{"index":1,"type":"block-end","block":{"type":"text","text":"Sal"}}""")),
        )
        val repeat = """{"jsonrpc":"2.0","method":"session.event","params":{"sessionId":"s1","event":{"type":"assistant/message","data":{}}}}"""
        assertTrue("the SDK's repeated final message is dropped once", p.consumeDuplicateAssistantMessage(repeat))
        assertFalse("and only once", p.consumeDuplicateAssistantMessage(repeat))
        val started = p.parseLine(
            """{"method":"session.event","params":{"sessionId":"s1","event":{"type":"tool/call","data":{"callId":"c1","name":"str_replace_editor","arguments":"{\"command\":\"view\",\"path\":\"/a.txt\"}"}}}}""",
        )
        assertTrue(started is DshSdkProtocolEvent.ToolStarted)
        started as DshSdkProtocolEvent.ToolStarted
        assertEquals("c1" to "Read", started.callId to started.name)
        val done = p.parseLine(
            """{"method":"session.event","params":{"sessionId":"s1","event":{"type":"tool/result","data":{"message":{"content":[{"toolCallId":"c1","content":[]}]},"error":{"message":"denied"}}}}}""",
        )
        assertTrue(done is DshSdkProtocolEvent.ToolCompleted)
        done as DshSdkProtocolEvent.ToolCompleted
        assertEquals("the call's display name is remembered until its result", "c1" to "Read", done.callId to done.name)
        assertTrue(done.summary, done.summary.contains("denied"))
    }
}
