package com.jarves.mh.outlaw.economy

import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.tools.ApprovalKind
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * v25 « vrais cerveaux »: what Outlaw learned about the phone (TokenEconomizer's environment facts) is shown in the
 * project's Mémoire and can be deleted there — gone at once, never learned again, and a run ending at the same moment
 * never writes it back.
 */
class V25LearnedFactsTest {
    private val root: File = Files.createTempDirectory("v25lf").toFile()
    private val state: File = Files.createTempDirectory("v25lfs").toFile()
    private fun ctx(run: String) = ToolContext(run, "p1", "proj", root, "/workspace/proj")

    private val shell = object : Tool {
        override val spec = ToolSpec("shell", "d", "{}", ToolAccess.EXEC)
        override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, "x", "x")
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val cmd = JSONObject(call.argumentsJson).optString("command")
            return if (cmd.startsWith("python3 ")) ToolOutcome("hello", "s") else ToolOutcome("sh: 1: python: not found", "s", isError = true)
        }
    }

    private fun session(eco: TokenEconomizer, run: String) = runBlocking {
        val s = eco.open(ctx(run), ToolRegistry(listOf(shell)))
        listOf("python app.py", "python3 app.py").forEach { c -> s.registry["shell"]!!.run(ToolCall("c", "shell", JSONObject().put("command", c).toString()), ctx(run)) }
        s.finish(RunEnd.DONE)
    }

    @Test fun onlyAFactThatHeldUpIsShownAndADeletedOneNeverComesBack() {
        val eco = TokenEconomizer(state)
        val store = EconomyStore(state)
        session(eco, "s1")
        assertTrue("one session is a coincidence, not something learned", store.learned("p1").isEmpty())
        session(eco, "s2"); session(eco, "s3")
        val learned = store.learned("p1")
        assertEquals(1, learned.size)
        val f = learned.single()
        assertEquals("python", f.params.getString("a"))
        assertEquals("python3", f.workingForm())
        assertTrue(store.forget("p1", f.id))
        assertTrue(store.learned("p1").isEmpty())
        // The same failure again and again: not learned again, and nothing reaches the next run's context.
        repeat(5) { session(eco, "again$it") }
        assertTrue(store.learned("p1").isEmpty())
        assertEquals("", eco.open(ctx("next"), ToolRegistry(listOf(shell))).factsBlock)
        assertFalse(EconomyStore(state).load("p1").facts.all().any { it.id == f.id })
        // Nothing of it is ever written into the person's project.
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }

    @Test fun aForgetAndARunEndingTogetherNeverBringTheFactBack() {
        val eco = TokenEconomizer(state)
        repeat(3) { session(eco, "s$it") }
        val id = EconomyStore(state).learned("p1").single().id
        // The run's store and the screen's store are two objects over one file: they share its lock, so the screen's
        // delete waits for the run's write instead of being overwritten by it.
        var screen: Thread? = null
        EconomyStore(state).update("p1") { p ->
            screen = Thread { EconomyStore(state).forget("p1", id) }.apply { start(); join(300) }
            p.offered["x"] = 1
        }
        screen!!.join(5_000)
        assertTrue(EconomyStore(state).learned("p1").isEmpty())
        assertEquals(1, EconomyStore(state).load("p1").offered["x"])
    }

    @Test fun aBrokenGoneListIsNotFatal() {
        val facts = EnvFacts.fromJson(JSONObject().put("now", 3).put("gone", "pas une liste"))
        assertTrue(facts.learned().isEmpty())
        assertFalse(facts.forget(""))
    }
}
