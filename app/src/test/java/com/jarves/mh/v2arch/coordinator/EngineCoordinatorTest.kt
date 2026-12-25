package com.jarves.mh.v2arch.coordinator

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChangeItem
import com.jarves.mh.model.RiskLevel
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.runtime.Utf8ChunkDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2.0 item 1: every engine adapter, fed split multi-byte chunks and raw JSON tool payloads, never lets raw JSON or a
 * broken UTF-8 / UTF-16 sequence reach the UI events, and emits the typed stream.
 */
class EngineCoordinatorTest {
    private val engines = listOf(AgentKind.CLAUDE_CODE, AgentKind.DEEPSEEK_HARNESS, AgentKind.ANTIGRAVITY, AgentKind.CURSOR, AgentKind.COPILOT, AgentKind.OUTLAW)
    private val sample = "Voilà « l’écran » réglé — 漢字 et 😀 fin.\n"

    private fun coordinator(engine: AgentKind, sink: MutableList<CoordinatorEvent>) =
        EngineCoordinator(EngineAdapter.forEngine(engine), publish = { sink += it }, reportedUsage = { null })

    private fun uiText(events: List<RuntimeEvent>) = events.filterIsInstance<RuntimeEvent.AssistantDelta>().joinToString("") { it.text }

    private fun assertClean(s: String) {
        assertFalse("U+FFFD in $s", '\uFFFD' in s)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (Character.isHighSurrogate(c)) { assertTrue("lone high surrogate", i + 1 < s.length && Character.isLowSurrogate(s[i + 1])); i += 2; continue }
            assertFalse("lone low surrogate", Character.isLowSurrogate(c))
            i++
        }
        assertFalse("raw JSON key in $s", Regex(""""(tool_use_id|arguments|type|CommandLine|jsonrpc)"\s*:""").containsMatchIn(s))
    }

    @Test fun splitBytesAtEveryOffsetDecodeCleanForEveryEngine() {
        val bytes = sample.toByteArray(Charsets.UTF_8)
        for (engine in engines) for (cut in 1 until bytes.size) {
            val dec = Utf8ChunkDecoder()
            val sink = mutableListOf<CoordinatorEvent>()
            val c = coordinator(engine, sink)
            val out = mutableListOf<RuntimeEvent>()
            out += c.accept(RuntimeEvent.AssistantDelta("s", dec.decode(bytes.copyOfRange(0, cut), cut)))
            out += c.accept(RuntimeEvent.AssistantDelta("s", dec.decode(bytes.copyOfRange(cut, bytes.size), bytes.size - cut)))
            out += c.accept(RuntimeEvent.SessionCompleted("s"))
            val text = uiText(out)
            assertEquals("$engine cut $cut", sample, text)
            assertEquals(sample, sink.filterIsInstance<CoordinatorEvent.Stream>().joinToString("") { it.text })
            assertTrue(sink.last() is CoordinatorEvent.Done)
        }
    }

    @Test fun surrogatePairCutBetweenStringDeltasIsJoined() {
        for (engine in engines) for (cut in 1 until sample.length) {
            val c = coordinator(engine, mutableListOf())
            val out = c.accept(RuntimeEvent.AssistantDelta("s", sample.substring(0, cut))) +
                c.accept(RuntimeEvent.AssistantDelta("s", sample.substring(cut))) + c.accept(RuntimeEvent.SessionCompleted("s"))
            out.filterIsInstance<RuntimeEvent.AssistantDelta>().forEach { assertClean(it.text) }
            assertEquals("$engine cut $cut", sample, uiText(out))
        }
    }

    @Test fun replacementCharsAnsiAndLoneSurrogatesNeverReachTheUi() {
        val c = coordinator(AgentKind.CLAUDE_CODE, mutableListOf())
        val out = c.accept(RuntimeEvent.AssistantDelta("s", "a\uFFFDb\u001B[31mrouge\u001B[0m \uDC00c\u001B[3")) +
            c.accept(RuntimeEvent.AssistantDelta("s", "2mvert\u001B]0;titre\u0007 fin")) + c.accept(RuntimeEvent.SessionCompleted("s"))
        assertEquals("abrouge cvert fin", uiText(out))
    }

    private val payloads = mapOf(
        AgentKind.CLAUDE_CODE to """{"type":"tool_use","id":"toolu_1","name":"Bash","input":{"command":"ls -la"}}""",
        AgentKind.DEEPSEEK_HARNESS to """{"type":"tool_result","tool_use_id":"toolu_1","content":"ok"}""",
        AgentKind.ANTIGRAVITY to """{"CommandLine":"./gradlew assembleDebug","Cwd":"/workspace/app","WaitMsBeforeAsync":500}""",
        AgentKind.CURSOR to """{"jsonrpc":"2.0","method":"session/update","params":{"update":{"sessionUpdate":"tool_call"}}}""",
        AgentKind.COPILOT to """[{"type":"function_call","name":"read","arguments":"{\"path\":\"a.kt\"}"}]""",
        AgentKind.OUTLAW to """{"name":"read_file","args":{"path":"src/Main.kt"}}""",
    )

    @Test fun rawJsonToolPayloadsAreDroppedForEveryEngineEvenWhenSplit() {
        for ((engine, json) in payloads) {
            val whole = "Je regarde.\n$json\nC’est fait."
            for (cut in listOf(1, 5, 12, whole.length / 2, whole.length - 3)) {
                val c = coordinator(engine, mutableListOf())
                val out = c.accept(RuntimeEvent.AssistantDelta("s", whole.substring(0, cut))) +
                    c.accept(RuntimeEvent.AssistantDelta("s", whole.substring(cut))) + c.accept(RuntimeEvent.SessionCompleted("s"))
                val text = uiText(out)
                assertClean(text)
                assertEquals("$engine cut $cut", "Je regarde.\n\nC’est fait.", text)
            }
        }
    }

    @Test fun unfinishedPayloadAtTheEndOfTheTurnIsDropped() {
        val c = coordinator(AgentKind.CLAUDE_CODE, mutableListOf())
        val out = c.accept(RuntimeEvent.AssistantDelta("s", "Ok.\n{\"type\":\"tool_use\",\"input\":{\"command\":\"l")) +
            c.accept(RuntimeEvent.SessionCompleted("s"))
        assertEquals("Ok.\n", uiText(out))
    }

    @Test fun ordinaryJsonIsKeptAsAFencedCodeBlockAndFencedJsonIsUntouched() {
        val c = coordinator(AgentKind.OUTLAW, mutableListOf())
        val plain = c.accept(RuntimeEvent.AssistantDelta("s", "Le fichier :\n{\"versionName\": \"2.0\", \"minSdk\": 28}\nvoilà")) +
            c.accept(RuntimeEvent.SessionCompleted("s"))
        assertEquals("Le fichier :\n```json\n{\"versionName\": \"2.0\", \"minSdk\": 28}\n```\nvoilà", uiText(plain))
        val c2 = coordinator(AgentKind.OUTLAW, mutableListOf())
        val fenced = "```json\n{\"type\":\"tool_use\",\"x\":1}\n```\n"
        assertEquals(fenced, uiText(c2.accept(RuntimeEvent.AssistantDelta("s", fenced)) + c2.accept(RuntimeEvent.SessionCompleted("s"))))
    }

    @Test fun bracketTextThatIsNotJsonIsReleased() {
        val c = coordinator(AgentKind.ANTIGRAVITY, mutableListOf())
        val t = "[lien](https://x.y) et\n{voir plus bas}\n[1] note\n"
        assertEquals(t, uiText(c.accept(RuntimeEvent.AssistantDelta("s", t)) + c.accept(RuntimeEvent.SessionCompleted("s"))))
    }

    @Test fun toolDetailsBecomeHumanAndCardsPairUp() {
        val sink = mutableListOf<CoordinatorEvent>()
        val c = coordinator(AgentKind.ANTIGRAVITY, sink)
        val ui = c.accept(RuntimeEvent.ToolStarted("s", "run_command", """{"CommandLine":"./gradlew assembleDebug --no-daemon","Cwd":"/w"}""")) +
            c.accept(RuntimeEvent.ToolCompleted("s", "run_command", """{"output":"BUILD SUCCESSFUL\nin 2s"}"""))
        assertEquals("./gradlew assembleDebug --no-daemon", (ui[0] as RuntimeEvent.ToolStarted).detail)
        assertEquals("BUILD SUCCESSFUL\nin 2s", (ui[1] as RuntimeEvent.ToolCompleted).summary)
        val start = sink.filterIsInstance<CoordinatorEvent.ToolCardStart>().single()
        val end = sink.filterIsInstance<CoordinatorEvent.ToolCardEnd>().single()
        assertEquals(ToolKind.SHELL, start.tool)
        assertEquals(start.cardId, end.cardId)
        assertFalse(start.title.contains("{"))
    }

    @Test fun claudeAndAcpToolKindsAndJsonDetails() {
        val claude = EngineAdapter.forEngine(AgentKind.CLAUDE_CODE)
        assertEquals(ToolKind.READ, claude.kind("Read"))
        assertEquals("app/Main.kt", claude.detail("Read", """{"file_path":"app/Main.kt","limit":20}"""))
        assertEquals(ToolKind.SEARCH, claude.kind("Grep"))
        val acp = EngineAdapter.forEngine(AgentKind.CURSOR)
        assertEquals(ToolKind.SHELL, acp.kind("execute"))
        assertEquals("npm test", acp.detail("execute", """{"command":"npm test"}"""))
        val native = EngineAdapter.forEngine(AgentKind.OUTLAW)
        assertEquals(ToolKind.WRITE, native.kind("edit_file"))
        assertEquals("a\"b", native.detail("shell", """{"command":"a\"b"}"""))
    }

    @Test fun longOutputsAreNeverCut() {
        val c = coordinator(AgentKind.CLAUDE_CODE, mutableListOf())
        val log = (1..3_000).joinToString("\n") { "line $it" } + "\nBUILD SUCCESSFUL\n/workspace/app/build/outputs/apk/debug/app-debug.apk"
        c.accept(RuntimeEvent.ToolStarted("s", "Bash", "./gradlew assembleDebug"))
        assertEquals(log, (c.accept(RuntimeEvent.ToolCompleted("s", "Bash", log)).single() as RuntimeEvent.ToolCompleted).summary)
    }

    @Test fun mcpDetailsStayForTheSmartPill() {
        val sink = mutableListOf<CoordinatorEvent>()
        val c = coordinator(AgentKind.ANTIGRAVITY, sink)
        val raw = """{"ServerName":"outlaw_config","ToolName":"write_file","Arguments":"{\"path\":\"theme.json\"}"}"""
        val ui = c.accept(RuntimeEvent.ToolStarted("s", "Call mcp tool", raw))
        assertEquals(raw, (ui.single() as RuntimeEvent.ToolStarted).detail)
        assertEquals(ToolKind.MCP, sink.filterIsInstance<CoordinatorEvent.ToolCardStart>().single().tool)
    }

    @Test fun approvalMediaErrorAndThinkingAreTyped() {
        val sink = mutableListOf<CoordinatorEvent>()
        val c = coordinator(AgentKind.CLAUDE_CODE, sink)
        c.accept(RuntimeEvent.ThinkingDelta("s", "je r\uD83D"))
        c.accept(RuntimeEvent.ThinkingDelta("s", "\uDE00fléchis"))
        val req = ToolRequest(approvalId = "a1", sessionId = "s", toolName = "Bash", explanation = "lister\u0007", commandPreview = """{"command":"rm -rf build"}""", risk = RiskLevel.REVIEW)
        val ui = c.accept(RuntimeEvent.ToolRequested("s", req))
        assertEquals("approval data travels unchanged", req, (ui.last() as RuntimeEvent.ToolRequested).request)
        c.accept(RuntimeEvent.FilesChanged("s", listOf(ChangeItem("out/shot.png", 0, 0), ChangeItem("src/A.kt", 1, 0))))
        val failed = c.accept(RuntimeEvent.SessionFailed("s", "coupé\u001B[0m"))
        assertEquals("coupé\u001B[0m", (failed.last() as RuntimeEvent.SessionFailed).reason)
        assertEquals("je r😀fléchis", sink.filterIsInstance<CoordinatorEvent.ThinkingDelta>().joinToString("") { it.text })
        val pending = sink.filterIsInstance<CoordinatorEvent.ApprovalPending>().single()
        assertEquals("a1", pending.id)
        assertEquals("Bash · rm -rf build", pending.summary)
        assertEquals(listOf(CoordinatorEvent.MediaArtifactReady("s", "out/shot.png", "image/png")), sink.filterIsInstance<CoordinatorEvent.MediaArtifactReady>())
        assertEquals("coupé", sink.filterIsInstance<CoordinatorEvent.Error>().single().message)
    }

    @Test fun doneCarriesReportedUsageWhenTheEngineGaveIt() {
        val sink = mutableListOf<CoordinatorEvent>()
        val c = EngineCoordinator(EngineAdapter.forEngine(AgentKind.OUTLAW), publish = { sink += it }, reportedUsage = { TurnUsage(900, 40, estimated = false) })
        c.accept(RuntimeEvent.AssistantDelta("s", "abcd"))
        c.accept(RuntimeEvent.SessionCompleted("s"))
        assertEquals(TurnUsage(900, 40, estimated = false), (sink.last() as CoordinatorEvent.Done).usage)
        val est = mutableListOf<CoordinatorEvent>()
        val e = coordinator(AgentKind.ANTIGRAVITY, est)
        e.accept(RuntimeEvent.AssistantDelta("s", "x".repeat(40)))
        e.accept(RuntimeEvent.SessionCompleted("s"))
        assertEquals(TurnUsage(0, 10, estimated = true), (est.last() as CoordinatorEvent.Done).usage)
    }
}
