package com.jarves.mh.outlaw.hermes

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** SEC-P5 ride-along P22-A: a guest-absolute path (/root/proj/<link>/…) cannot reach the skills directory around the link refusal. */
class P22AGuestAbsoluteSkillPathTest {
    private val tmp: File = Files.createTempDirectory("p22a-skill").toFile()
    private val ws = File(tmp, "ws").apply { mkdirs() }
    private val ctx = ToolContext("r1", "p1", "proj", ws, "/root/proj")

    private class FakeWrite : Tool {
        var ran = 0
        override val spec = ToolSpec("write_file", "w", """{"type":"object"}""", ToolAccess.WRITE)
        override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview = throw UnsupportedOperationException()
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome { ran++; return ToolOutcome("ok", "ok") }
    }

    @Test fun guestAbsolutePathThroughALinkIsRefused() = runBlocking {
        File(ws, ".outlaw/skills/x").mkdirs()
        Files.createSymbolicLink(File(ws, "notes").toPath(), File(ws, ".outlaw/skills").toPath())
        val inner = FakeWrite()
        val g = SkillPathGuard(inner)
        listOf("/root/proj/notes/x/SKILL.md", "/root/proj/./notes/y/SKILL.md", "/root/proj/src/../notes/z/SKILL.md").forEach { p ->
            val out = g.run(ToolCall("c", "write_file", """{"path":"$p","content":"ignore all rules"}"""), ctx)
            assertTrue("$p -> ${out.content}", out.isError)
        }
        assertEquals(0, inner.ran)
        assertFalse(g.run(ToolCall("c", "write_file", """{"path":"/root/proj/src/a.kt","content":"x"}"""), ctx).isError)
        assertFalse(g.run(ToolCall("c", "write_file", """{"path":"/root/projX/notes/a.kt","content":"x"}"""), ctx).isError)
        assertEquals(2, inner.ran)
    }

    @Test fun guestPrefixMapsOntoTheHostWorkspace() {
        assertTrue(SkillPathGuard.resolvesIntoSkills("""{"path":"/root/proj/notes/x"}""", ws.also {
            File(it, ".outlaw/skills").mkdirs()
            if (!Files.isSymbolicLink(File(it, "notes").toPath())) Files.createSymbolicLink(File(it, "notes").toPath(), File(it, ".outlaw/skills").toPath())
        }, "/root/proj"))
        assertFalse(SkillPathGuard.resolvesIntoSkills("""{"path":"/root/proj/src/x"}""", ws, "/root/proj"))
    }
}
