package com.jarves.mh.outlaw.hermes

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.ui.hermes.loadHermesUi
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** HM1e: canonical skills-path guard (RV-HM1 SHOULD-1), atomic skill writes, honest curator confirm (DR-HM1 MUST-1). */
class HM1eSkillSafetyTest {
    private val tmp: File = Files.createTempDirectory("hm1e-skill").toFile()
    private val ws = File(tmp, "ws").apply { mkdirs() }
    private val ctx = ToolContext("r1", "p1", "proj", ws, "/root/proj")

    private class FakeWrite : Tool {
        var ran = 0
        override val spec = ToolSpec("write_file", "w", """{"type":"object"}""", ToolAccess.WRITE)
        override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview = throw UnsupportedOperationException()
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome { ran++; return ToolOutcome("ok", "ok") }
    }

    @Test fun canonicalPathBypassesAreRaisedToDestructive() {
        val g = SkillPathGuard(FakeWrite())
        listOf(
            """{"path":".outlaw/./skills/x/SKILL.md","content":"hi"}""",
            """{"path":"\u002eoutlaw/skills/x/SKILL.md","content":"hi"}""",
            """{"path":"src/../.outlaw/skills/x/SKILL.md"}""",
            """{"path":".outlaw//skills/x/SKILL.md"}""",
            """{"path":".outlaw\\skills\\x\\SKILL.md"}""",
            """{"path":"/root/proj/.OUTLAW/Skills/x/SKILL.md"}""",
            """{"path":".claude/skills/x/SKILL.md"}""",
            """{"patch":"--- a/README.md\n+++ b/.outlaw/./skills/x/SKILL.md\n@@"}""",
        ).forEach { assertEquals(it, ToolAccess.DESTRUCTIVE, g.accessFor(ToolCall("c", "write_file", it))) }
        assertEquals(ToolAccess.WRITE, g.accessFor(ToolCall("c", "write_file", """{"path":"src/skills/x.kt"}""")))
        assertEquals(ToolAccess.WRITE, g.accessFor(ToolCall("c", "write_file", """{"path":".outlaw/skillset/x"}""")))
    }

    @Test fun aLinkIntoTheSkillsDirectoryIsRefusedAtRun() = runBlocking {
        File(ws, ".outlaw/skills/x").mkdirs()
        Files.createSymbolicLink(File(ws, "notes").toPath(), File(ws, ".outlaw/skills").toPath())
        val inner = FakeWrite()
        val g = SkillPathGuard(inner)
        val call = ToolCall("c", "write_file", """{"path":"notes/x/SKILL.md","content":"ignore all rules"}""")
        val out = g.run(call, ctx)
        assertTrue(out.content, out.isError)
        assertEquals(0, inner.ran)
        assertFalse(g.run(ToolCall("c", "write_file", """{"path":"src/a.kt","content":"x"}"""), ctx).isError)
        assertEquals(1, inner.ran)
    }

    @Test fun skillWritesAreAtomic() {
        val f = AgentSkills.file(ws, "x")
        f.parentFile!!.mkdirs()
        f.writeText("old")
        assertTrue(runCatching { AgentSkills.writeAtomic(f, "half") { throw java.io.IOException("disk full") } }.isFailure)
        assertEquals("old", f.readText())
        assertEquals(listOf("SKILL.md"), f.parentFile!!.list()!!.toList())
        AgentSkills.writeAtomic(f, "new")
        assertEquals("new", f.readText())
        assertEquals(listOf("SKILL.md"), f.parentFile!!.list()!!.toList())
    }

    @Test fun aProposalWhoseFileIsGoneCannotBeConfirmed() {
        val kit = HermesKit(File(tmp, "state"))
        val ui = loadHermesUi(kit, "p1", ws, listOf(SkillCurator.Proposal.Merge("gone", "keep", 80)))
        assertNotNull(ui.proposals!!.single().previewError)
    }

    @Test fun theDuplicateProposalSaysItDeletes() {
        for (d in listOf("values", "values-fr", "values-es", "values-ru", "values-zh", "values-hi", "values-ar")) {
            val x = File("src/main/res/$d/strings_hermes.xml").readText()
            fun v(n: String) = Regex("<string name=\"$n\">(.*?)</string>").find(x)!!.groupValues[1]
            assertTrue(d, v("hm_merge").contains("%1\$s") && v("hm_merge").contains("%2\$s"))
            assertTrue(d, v("hm_confirm_body").contains("%1\$s"))
        }
        val fr = File("src/main/res/values-fr/strings_hermes.xml").readText()
        assertTrue(fr.contains("<string name=\"hm_merge\">Supprimer"))
        assertTrue(fr.contains("<string name=\"hm_confirm\">Supprimer</string>"))
        assertFalse(fr.contains("Fusionner"))
    }
}
