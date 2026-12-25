package com.jarves.mh.v2arch.coordinator

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.RuntimeEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v2e: Hermes Agent / OpenClaw tool titles become typed tool cards. FIXTURES: titles written from the engines' own source,
 * not captured from a live run — Hermes Agent v0.22.5 acp_adapter/tools.py build_tool_title (« <tool_name>: <preview> »)
 * and OpenClaw src/acp/event-mapper.ts formatToolTitle (« <name>: key: value, … »).
 */
class EngineAdapterB2Test {
    private fun kinds(engine: AgentKind, vararg titles: String) = titles.map { EngineAdapter.forEngine(engine).kind(it) }

    @Test fun hermesTitlesAreJudgedByTheToolNameNotTheArguments() {
        assertEquals(
            listOf(ToolKind.READ, ToolKind.WRITE, ToolKind.WRITE, ToolKind.SEARCH, ToolKind.SHELL, ToolKind.SHELL, ToolKind.WEB, ToolKind.AGENT),
            kinds(
                AgentKind.HERMES_AGENT,
                "read_file: src/Main.kt", "patch: app/build.gradle.kts", "write_file: notes/todo.md", "search_files: TODO",
                // « cat README » holds « read »: still a shell command.
                "terminal: cat README.md", "execute_code", "web_extract: https://example.org", "delegate_task: write the tests",
            ),
        )
    }

    @Test fun openClawTitlesAreJudgedByTheToolName() {
        assertEquals(
            listOf(ToolKind.SHELL, ToolKind.READ, ToolKind.WRITE, ToolKind.WRITE, ToolKind.WEB, ToolKind.SHELL),
            kinds(
                AgentKind.OPENCLAW,
                "exec: command: cat README.md, workdir: /workspace/proj", "read: path: README.md",
                "edit: path: src/a.kt, oldText: x, newText: y", "apply_patch: input: *** Begin Patch",
                "web_fetch: url: https://example.org", "process: action: poll",
            ),
        )
    }

    @Test fun bareAcpKindsStillMap() {
        for (engine in listOf(AgentKind.HERMES_AGENT, AgentKind.OPENCLAW)) {
            assertEquals(listOf(ToolKind.READ, ToolKind.WRITE, ToolKind.SHELL, ToolKind.SEARCH, ToolKind.WEB), kinds(engine, "read", "edit", "execute", "search", "fetch"))
        }
    }

    @Test fun aHermesTurnBecomesTypedEvents() {
        val sink = mutableListOf<CoordinatorEvent>()
        val c = EngineCoordinator(EngineAdapter.forEngine(AgentKind.HERMES_AGENT), publish = { sink += it }, reportedUsage = { null })
        val out = listOf(
            RuntimeEvent.ThinkingDelta("s", "Je lis le projet."),
            RuntimeEvent.ToolStarted("s", "read_file: README.md", "README.md"),
            RuntimeEvent.ToolCompleted("s", "read_file: README.md", "{\"content\": \"# Outlaw\", \"total_lines\": 12}", false),
            RuntimeEvent.ToolStarted("s", "terminal: npm test", "$ npm test"),
            RuntimeEvent.ToolCompleted("s", "terminal: npm test", "{\"output\": \"12 passing\", \"exit_code\": 0}", false),
            RuntimeEvent.AssistantDelta("s", "Tout est vert."),
            RuntimeEvent.SessionCompleted("s"),
        ).flatMap(c::accept)
        val cards = sink.filterIsInstance<CoordinatorEvent.ToolCardStart>()
        assertEquals(listOf(ToolKind.READ, ToolKind.SHELL), cards.map { it.tool })
        val ends = sink.filterIsInstance<CoordinatorEvent.ToolCardEnd>()
        assertEquals(listOf("# Outlaw", "12 passing"), ends.map { it.summary })
        assertTrue(sink.first() is CoordinatorEvent.ThinkingDelta)
        assertEquals("Tout est vert.", sink.filterIsInstance<CoordinatorEvent.Stream>().joinToString("") { it.text })
        assertTrue(sink.last() is CoordinatorEvent.Done)
        val shown = out.filterIsInstance<RuntimeEvent.ToolCompleted>().joinToString { it.summary }
        assertFalse("no raw JSON reaches the chat: $shown", shown.contains("\"exit_code\""))
    }
}
