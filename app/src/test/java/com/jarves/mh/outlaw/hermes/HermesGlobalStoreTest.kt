package com.jarves.mh.outlaw.hermes

import com.jarves.mh.outlaw.context.ContextBudget
import com.jarves.mh.outlaw.context.ContextManager
import com.jarves.mh.outlaw.context.PreparedContext
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.ux.OutlawUx
import com.jarves.mh.ui.hermes.loadHermesUi
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F4 (« Mémoire et skills only work inside a project »): a global store, read by every run's real context (the system
 * block from HermesKit.context, the skill catalogue from OutlawUx's RepoExtensions) and written by the agent's own
 * memory and skill tools. The first two tests use only APIs that exist on 7e937c75 and fail there: the `scope` argument
 * was ignored and the write stayed in the first project.
 */
class HermesGlobalStoreTest {
    private val tmp: File = Files.createTempDirectory("hm-global").toFile()
    private val state = File(tmp, "engine").apply { mkdirs() }
    private val wsA = File(tmp, "a").apply { mkdirs() }
    private val wsB = File(tmp, "b").apply { mkdirs() }
    private val ctxA = ToolContext("rA", "pA", "proj-a", wsA, "/root/a")
    private val ctxB = ToolContext("rB", "pB", "proj-b", wsB, "/root/b")

    @After fun tearDown() { tmp.deleteRecursively() }

    private object NoTools : ToolRegistry {
        override val specs: List<ToolSpec> = emptyList()
        override fun get(name: String): Tool? = null
    }

    private val inner = object : ContextManager {
        override suspend fun prepare(context: ToolContext, transcript: List<ModelMessage>, budget: ContextBudget) = PreparedContext("SYS", transcript, 10, false)
    }

    private suspend fun systemFor(kit: HermesKit, c: ToolContext) = kit.context(inner).prepare(c, emptyList(), ContextBudget(100_000)).system

    private suspend fun run(kit: HermesKit, c: ToolContext, tool: String, args: String) =
        kit.tools(NoTools) { it }[tool]!!.run(ToolCall("c", tool, args), c)

    @Test fun aGlobalMemoryWriteIsInEveryLaterRunOfAnyProject() = runBlocking {
        val kit = HermesKit(File(state, "hermes"))
        val out = run(kit, ctxA, "memory", """{"action":"add","target":"user","scope":"global","content":"Guest parle français, tutoiement"}""")
        assertFalse(out.content, out.isError)
        assertTrue("another project's next run sees it", systemFor(kit, ctxB).contains("Guest parle français, tutoiement"))
    }

    @Test fun aGlobalSkillIsOfferedInAnotherProject() = runBlocking {
        val kit = HermesKit(File(state, "hermes"))
        val out = run(kit, ctxA, "skill_create", """{"name":"Release APK","description":"Build and sign the release","body":"1. assemble\n2. sign","scope":"global"}""")
        assertFalse(out.content, out.isError)
        assertFalse("not written into project A", File(wsA, ".outlaw/skills/release-apk").exists())
        val catalogue = OutlawUx(state).extensions.catalogue(wsB).orEmpty()
        assertTrue(catalogue, catalogue.contains("release-apk"))
    }

    @Test fun aChatWithNoProjectWritesGlobalByDefaultAndAProjectWritesToItself() = runBlocking {
        val kit = HermesKit(File(state, "hermes"), isQuickChat = { it == "pA" })
        run(kit, ctxA, "memory", """{"action":"add","target":"memory","content":"from the free chat"}""")
        run(kit, ctxB, "memory", """{"action":"add","target":"memory","content":"only project B"}""")
        assertTrue(kit.memory.read(HermesKit.GLOBAL_ID, MemoryTarget.MEMORY).contains("from the free chat"))
        assertEquals("", kit.memory.read("pA", MemoryTarget.MEMORY))
        assertTrue(kit.memory.read("pB", MemoryTarget.MEMORY).contains("only project B"))
        val sysB = systemFor(kit, ctxB)
        assertTrue(sysB.contains("from the free chat") && sysB.contains("only project B"))
        assertTrue("the global block comes first and says it holds everywhere", sysB.indexOf("from the free chat") < sysB.indexOf("only project B"))
        val sysOther = systemFor(kit, ctxB.copy(runId = "r2", projectId = "pC"))
        assertTrue(sysOther.contains("from the free chat") && !sysOther.contains("only project B"))
    }

    @Test fun aSkillMadeInAChatWithNoProjectIsGlobalAndItsUseIsCountedThere() = runBlocking {
        val kit = HermesKit(File(state, "hermes"), isQuickChat = { it == "pA" })
        run(kit, ctxA, "skill_create", """{"name":"Daily note","description":"Write the daily note","body":"steps"}""")
        assertTrue(AgentSkills.file(kit.globalRoot, "daily-note").isFile)
        assertFalse(AgentSkills.file(wsA, "daily-note").exists())
        // the « Mémoire et skills » page with no project reads the same store
        val ui = loadHermesUi(kit, HermesKit.GLOBAL_ID, kit.globalRoot, null)
        assertEquals(listOf("daily-note"), ui.skills.map { it.slug })
        // a project's own skill of the same name wins over the global one
        AgentSkills.file(wsB, "daily-note").apply { parentFile!!.mkdirs() }.writeText(AgentSkills.render("daily-note", "project one", "x"))
        val skills = OutlawUx(state).extensions.skills(wsB)
        assertEquals(1, skills.count { it.name == "daily-note" })
        assertEquals("projet", skills.first { it.name == "daily-note" }.source)
    }

    @Test fun aGlobalDeleteAndPatchTouchOnlyTheGlobalSkill() = runBlocking {
        val kit = HermesKit(File(state, "hermes"))
        run(kit, ctxA, "skill_create", """{"name":"Tidy","description":"d","body":"old line","scope":"global"}""")
        val p = run(kit, ctxB, "skill_patch", """{"name":"Tidy","old_text":"old line","new_text":"new line","scope":"global"}""")
        assertFalse(p.content, p.isError)
        assertTrue(AgentSkills.file(kit.globalRoot, "tidy").readText().contains("new line"))
        assertTrue("a global skill is not a changed file of the run", p.changedPaths.isEmpty())
        val d = run(kit, ctxB, "skill_delete", """{"name":"Tidy","scope":"global"}""")
        assertFalse(d.content, d.isError)
        assertFalse(AgentSkills.file(kit.globalRoot, "tidy").exists())
    }

    /** Critic F4 M4: with a free chat open, the page shows the global store the agent writes to, not an empty project one. */
    @Test fun aFreeChatOpensTheGlobalStore() {
        val quick = setOf("quick-1")
        assertEquals(null, com.jarves.mh.ui.hermes.hermesProjectFor("quick-1") { it in quick })
        assertEquals("a", com.jarves.mh.ui.hermes.hermesProjectFor("a") { it in quick })
        assertEquals(null, com.jarves.mh.ui.hermes.hermesProjectFor(null) { it in quick })
    }
}
