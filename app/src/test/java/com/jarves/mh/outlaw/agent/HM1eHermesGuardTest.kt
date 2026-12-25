package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.hermes.HermesKit
import com.jarves.mh.outlaw.hermes.MemoryTarget
import com.jarves.mh.outlaw.tool.ApprovalModeSource
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.PermissionRules
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.RuleGuardedTool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolRegistry
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HM1e (RV-HM1 MUST): the Hermes tools get the same wrapping as every tool: project DENY rules, then the Gardien. */
class HM1eHermesGuardTest {
    private val tmp: File = Files.createTempDirectory("hm1e-guard").toFile()
    private val ws = File(tmp, "ws").apply { mkdirs() }
    private val kit = HermesKit(File(tmp, "state"))
    private val ctx = ToolContext("r1", "p1", "proj", ws, "/root/proj")
    private val rules: (ToolContext) -> PermissionRules = { PermissionRules.load(it.hostWorkspace) }
    private var asked = 0
    private val refusing = ToolGate(ApprovalPort { _ -> asked++; ApprovalVerdict.Refused(RefusalReason.ERROR, "test: refused") })

    private fun registry(mode: ProjectApprovalMode, guardian: Boolean): ToolRegistry =
        hermesToolsGuarded(kit, ToolRegistry(emptyList()), rules, guardian, refusing, ApprovalModeSource { mode })

    @Test fun projectDenyRulesBlockMemoryAndSkillTools() = runBlocking {
        File(ws, ".outlaw/permissions.json").apply { parentFile?.mkdirs() }.writeText("""{"deny":["memory","skill_create"]}""")
        for (guardian in listOf(false, true)) {
            val r = registry(ProjectApprovalMode.AUTO, guardian)
            val mem = r["memory"]!!.run(ToolCall("c1", "memory", """{"action":"add","target":"memory","content":"build with gradle"}"""), ctx)
            assertTrue(mem.content, mem.isError && mem.content.contains("DENIED"))
            assertFalse(kit.memory.read("p1", MemoryTarget.MEMORY).contains("gradle"))
            val create = ToolCall("c2", "skill_create", """{"name":"x","description":"d","body":"b"}""")
            val sk = r["skill_create"]!!.run(create, ctx)
            assertTrue(sk.content, sk.isError && sk.content.contains("DENIED"))
            assertFalse(File(ws, ".outlaw/skills/x/SKILL.md").exists())
            assertTrue(runCatching { r["skill_create"]!!.preview(create, ctx) }.exceptionOrNull() is RuleGuardedTool.DeniedByRule)
        }
    }

    @Test fun autoModeRoutesAMemoryWriteThroughTheGardien() = runBlocking {
        val r = registry(ProjectApprovalMode.AUTO, guardian = true)
        val secret = "ghp_" + "A1b2C3d4E5".repeat(4)
        val out = r["memory"]!!.run(ToolCall("c1", "memory", """{"action":"add","target":"memory","content":"token $secret"}"""), ctx)
        assertEquals("the Gardien escalated to a card (refused here)", 1, asked)
        assertTrue(out.content, out.isError)
        assertFalse(kit.memory.read("p1", MemoryTarget.MEMORY).contains(secret))
        val ok = r["memory"]!!.run(ToolCall("c2", "memory", """{"action":"add","target":"memory","content":"tests live in app/src/test"}"""), ctx)
        assertFalse(ok.content, ok.isError)
        assertEquals(1, asked)
    }

    @Test fun theFactoryWiresHermesOnlyThroughTheGuard() {
        val src = File("src/main/java/com/jarves/mh/outlaw/agent/OutlawNativeRunFactory.kt").readText()
        assertTrue(src.contains("hermesToolsGuarded(hermes, t, rules, parts?.guardian == true, kitGate, modes)"))
        assertFalse(Regex("""hermes\?\.tools\(\s*t\s*\)""").containsMatchIn(src))
    }
}
