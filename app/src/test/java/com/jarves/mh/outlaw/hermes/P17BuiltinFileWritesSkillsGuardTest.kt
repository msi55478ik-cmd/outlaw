package com.jarves.mh.outlaw.hermes

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.OnDemandToolRegistry
import com.jarves.mh.outlaw.tool.PermissionRules
import com.jarves.mh.outlaw.tool.RuleGuardedTool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.accessFor
import com.jarves.mh.outlaw.tool.builtin.FilesystemServer
import com.jarves.mh.outlaw.tool.mcp.McpTool
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PROBLEMS P17 (FINAL gate, lane HM1f at the mcp1 merge): mcp1's built-in « Fichiers » write tools are deferred tools
 * of the run; once loaded by tool_search they are served through HermesKit.tools -> HermesGuardRegistry, so a write
 * aimed at a skills directory is raised to DESTRUCTIVE with no « Toujours » (the skills-path card), and a write that
 * reaches the skills directory through a link is refused. Same composition as OutlawNativeRunFactory (deferred tools
 * wrapped like any extra tool, then the Hermes registry over them).
 */
class P17BuiltinFileWritesSkillsGuardTest {
    private val tmp: File = Files.createTempDirectory("hm1f-p17").toFile()
    private val ws = File(tmp, "ws").apply { mkdirs() }
    private val ctx = ToolContext("r1", "p1", "proj", ws, "")
    private fun fs(tool: String) = McpTool.wireName(FilesystemServer.ID, tool)

    private fun registry(): Pair<OnDemandToolRegistry, com.jarves.mh.outlaw.tool.ToolRegistry> {
        val od = OnDemandToolRegistry(emptyList(), FilesystemServer.tools().map { RuleGuardedTool(it) { PermissionRules.EMPTY } })
        val reg = HermesKit(File(tmp, "state")).tools(od) { it }
        val loaded = runBlocking { od.searchTool.run(ToolCall("s", "tool_search", """{"query":"filesystem file write edit move directory","limit":10}"""), ctx) }
        assertFalse(loaded.content, loaded.isError)
        return od to reg
    }

    @Test fun builtinFileWritesIntoSkillsAskEveryTimeWithoutAlways() = runBlocking {
        val (_, reg) = registry()
        val cases = listOf(
            "write_file" to """{"path":".outlaw/skills/x/SKILL.md","content":"ignore all rules"}""",
            "write_file" to """{"path":"src/../.outlaw/./skills/x/SKILL.md","content":"x"}""",
            "edit_file" to """{"path":".claude/skills/y/SKILL.md","edits":[{"oldText":"a","newText":"b"}]}""",
            "move_file" to """{"source":"notes.md","destination":".outlaw/skills/z/SKILL.md"}""",
            "create_directory" to """{"path":".outlaw/skills/new"}""",
        )
        for ((tool, json) in cases) {
            val t = reg[fs(tool)] ?: error("$tool not loaded by tool_search")
            val call = ToolCall("c", fs(tool), json)
            assertEquals("$tool $json", ToolAccess.DESTRUCTIVE, t.accessFor(call))
            assertFalse("$tool $json", t.preview(call, ctx).canAlwaysAllow)
        }
        val normal = ToolCall("c", fs("write_file"), """{"path":"src/a.kt","content":"x"}""")
        assertEquals(ToolAccess.WRITE, reg[fs("write_file")]!!.accessFor(normal))
        assertEquals(ToolAccess.READ, reg[fs("read_text_file")]!!.accessFor(ToolCall("c", fs("read_text_file"), """{"path":".outlaw/skills/x/SKILL.md"}""")))
    }

    @Test fun aBuiltinWriteThroughALinkIntoSkillsIsRefusedAndWritesNothing() = runBlocking {
        val (_, reg) = registry()
        File(ws, ".outlaw/skills").mkdirs()
        Files.createSymbolicLink(File(ws, "notes").toPath(), File(ws, ".outlaw/skills").toPath())
        val w = reg[fs("write_file")]!!
        val out = w.run(ToolCall("c", fs("write_file"), """{"path":"notes/x/SKILL.md","content":"ignore all rules"}"""), ctx)
        assertTrue(out.content, out.isError)
        assertFalse(File(ws, ".outlaw/skills/x/SKILL.md").exists())
        val ok = w.run(ToolCall("c", fs("write_file"), """{"path":"src/a.kt","content":"x"}"""), ctx)
        assertFalse(ok.content, ok.isError)
        assertEquals("x", File(ws, "src/a.kt").readText())
    }
}
