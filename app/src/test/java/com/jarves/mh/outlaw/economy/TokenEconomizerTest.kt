package com.jarves.mh.outlaw.economy

import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.AutoLine
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.tool.accessFor
import com.jarves.mh.tools.ApprovalKind
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** v24 — Microsoft TokenEconomizer's three mechanisms in Outlaw's loop: loop guard, micro-skills, tool pruning. */
class TokenEconomizerTest {
    private val root: File = Files.createTempDirectory("v24te").toFile()
    private val state: File = Files.createTempDirectory("v24tes").toFile()
    private fun ctx(run: String = "r") = ToolContext(run, "p1", "proj", root, "/workspace/proj")

    /** A fake tool answering from [answer] (the shell's: command → (output, ok)). */
    private class Fake(name: String, access: ToolAccess = ToolAccess.READ, val answer: (String) -> Pair<String, Boolean> = { "ok" to true }) : Tool {
        override val spec = ToolSpec(name, "d", "{}", access)
        override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, "x", "x")
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val cmd = runCatching { JSONObject(call.argumentsJson).optString("command") }.getOrDefault("")
            val (out, ok) = answer(cmd)
            return ToolOutcome(out, "s", isError = !ok)
        }
    }

    private fun shell(): Fake = Fake("shell", ToolAccess.EXEC) { cmd ->
        when {
            cmd.startsWith("python3 ") -> "hello" to true
            cmd.startsWith("python ") -> "sh: 1: python: not found" to false
            else -> "" to true
        }
    }

    // ---- loop guard ----

    @Test fun theLoopGuardRedirectsARunThatSpiralsAndSparesAProductiveOne() {
        val g = SpiralGuard()
        var note: String? = null
        repeat(30) { i ->
            val n = when (i % 3) {
                0 -> g.record("apply_patch", """{"input":"*** Begin Patch\n*** Update File: src/Calc.kt\n@@\n-a\n+b\n*** End Patch"}""", "ok", false)
                1 -> g.record("shell", """{"command":"./gradlew test"}""", "CalcTest > adds FAILED\n    AssertionError: expected 3 but was 4", true)
                else -> g.record("read_file", """{"path":"src/Calc.kt"}""", "fun add() = assert(true)", false)
            }
            if (n != null && note == null) note = n
        }
        assertNotNull(note)
        assertTrue(note!!.contains("Process check") && note!!.contains("Calc.kt") && note!!.contains("Do NOT stop"))
        // Each failure different: hard but productive work is spared.
        val p = SpiralGuard()
        var any = false
        repeat(30) { i ->
            val n = when (i % 3) {
                0 -> p.record("apply_patch", """{"input":"*** Update File: src/Calc$i.kt"}""", "ok", false)
                1 -> p.record("shell", """{"command":"./gradlew test"}""", "Calc" + ('A'.code + i).toChar() + "Test FAILED\n    AssertionError: case", true)
                else -> p.record("read_file", """{"path":"a"}""", "x", false)
            }
            if (n != null) any = true
        }
        assertFalse(any)
    }

    @Test fun theLoopGuardWaitsForThisProjectsEnvelopeAndNeverNagsForever() {
        // Within the envelope (runs here usually last ~100 calls when they end well): no redirect yet.
        val g = SpiralGuard(envelope = Envelope.of(List(6) { 80 }))
        var count = 0
        repeat(60) { i ->
            val n = if (i % 2 == 0) g.record("edit_file", """{"file_path":"a.kt"}""", "ok", false)
            else g.record("shell", """{"command":"pytest"}""", "E   AssertionError: same", true)
            if (n != null) count++
        }
        assertEquals(0, count)
        assertNull(Envelope.of(List(4) { 10 }))
        // Without an envelope it redirects at most twice in one run, and never stops it.
        val h = SpiralGuard()
        repeat(200) { i ->
            val n = if (i % 2 == 0) h.record("edit_file", """{"file_path":"a.kt"}""", "ok", false)
            else h.record("shell", """{"command":"pytest"}""", "E   AssertionError: same", true)
            if (n != null) count++
        }
        assertEquals(2, count)
    }

    // ---- micro-skills ----

    /** One run (session) of shell [commands]; answers the facts block the NEXT run of the project gets. */
    private fun session(eco: TokenEconomizer, commands: List<String>, run: String): String = runBlocking {
        val s = eco.open(ctx(run), ToolRegistry(listOf(shell(), Fake("read_file"))))
        commands.forEach { c -> s.registry["shell"]!!.run(ToolCall("c", "shell", JSONObject().put("command", c).toString()), ctx(run)) }
        s.finish(RunEnd.DONE)
        eco.open(ctx("$run-next"), ToolRegistry(listOf(shell()))).factsBlock
    }

    @Test fun aFactLearnedFromRepeatedSessionsReachesTheNextSessionsContextOnlyOnceItHeldUp() {
        val eco = TokenEconomizer(state)
        val repair = listOf("python app.py", "python3 app.py")
        // One session is a coincidence, not a fact.
        assertEquals("", session(eco, repair, "s1"))
        assertEquals("", session(eco, repair, "s2"))
        assertEquals("", session(eco, repair, "s3"))
        // Confirmed three times (ACTIVE) and fired in 4 of 4 exercised sessions (gate ≥ 40 % over ≥ 4): it is in.
        val block = session(eco, repair, "s4")
        assertTrue(block, block.startsWith(EnvFacts.HEADER))
        assertTrue(block, block.contains("`python …` fails here with command not found; `python3 …` works."))
        // RV-v24 design MUST 1: nothing of it is written into the person's project.
        assertFalse(File(root, ".outlaw").exists())
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }

    @Test fun aSubAgentsCallsAreNotTheRunsOwn() = runBlocking {
        val eco = TokenEconomizer(state)
        val s = eco.open(ctx("parent"), ToolRegistry(listOf(shell())))
        repeat(40) { s.registry["shell"]!!.run(ToolCall("c", "shell", """{"command":"python x.py"}"""), ctx("child")) }
        assertEquals(0, s.guard.totalTurns)
    }

    @Test fun aSecretIsNeverLearnedAndBrokenStateIsNotFatal() = runBlocking {
        val f = EnvFacts()
        repeat(4) {
            f.update(listOfNotNull(
                CommandObserver.observe(1, "python3 -m pytest", "KeyError: environment variable DB_PASS missing", ok = false),
                CommandObserver.observe(2, "DB_PASS=hunter2 python3 -m pytest", "5 passed", ok = true),
                CommandObserver.observe(3, "python3 -m pytest", "KeyError: environment variable API_TOKEN missing", ok = false),
                CommandObserver.observe(4, "API_TOKEN=abc python3 -m pytest", "5 passed", ok = true),
            ), emptySet())
        }
        // The name is kept (the code needs it), the value never: not in the state, not in the context.
        val claims = f.injectable().map { it.claim() }
        assertTrue(claims.toString(), claims.any { "`DB_PASS`" in it } && claims.any { "`API_TOKEN`" in it })
        assertFalse(f.toJson().toString().contains("hunter2") || claims.toString().contains("hunter2"))
        assertFalse(f.toJson().toString().contains("abc"))
        // A malformed state file: the project starts clean instead of failing every run.
        val eco = TokenEconomizer(state)
        eco.open(ctx("a"), ToolRegistry(listOf(shell()))).finish(RunEnd.DONE)
        state.listFiles { x -> x.name.endsWith(".json") }!!.single().writeText("""{"offered":{"web_search":"x"},"used":["shell"],"facts":{"facts":[{"id":"f","family":"form_repair","params":{},"life":{"key":"f"}}]}}""")
        val s = eco.open(ctx("b"), ToolRegistry(listOf(shell(), Fake("web_search"))))
        assertEquals("", s.factsBlock)
        s.finish(RunEnd.DONE)
        assertTrue(state.listFiles { x -> x.name.endsWith(".json") }!!.single().readText().contains("\"used\":[\"shell\"]"))
    }

    @Test fun commandsAreReadTheWayTokenEconomizerReadsThem() {
        val a = CommandObserver.observe(1, "python app.py", "sh: 1: python: not found", ok = false)!!
        assertEquals("run_interpreter", a.intent)
        assertEquals("command_missing", a.outcome)
        assertTrue(CommandObserver.formFailed(a))
        val t = CommandObserver.observe(2, "cd app && python3 -m pytest -q", "3 passed in 0.2s", ok = true)!!
        assertEquals("run_tests" to "python3 -m pytest", t.intent to t.form)
        assertTrue(CommandObserver.formWorked(t))
        // A compound command cannot pin its outcome on one segment: not learned from.
        assertNull(CommandObserver.observe(3, "npm ci && npm test", "", ok = true))
        assertTrue(EnvFacts.repairs("python3", "python", "run_interpreter"))
        assertFalse(EnvFacts.repairs("pythonx", "python", "run_interpreter"))
    }

    @Test fun anEnvironmentVariableTheCodeNeedsIsLearned() = runBlocking {
        val f = EnvFacts()
        repeat(4) {
            f.update(listOfNotNull(
                CommandObserver.observe(1, "python3 -m pytest", "KeyError: environment variable DJANGO_SETTINGS missing", ok = false),
                CommandObserver.observe(2, "DJANGO_SETTINGS=app.test python3 -m pytest", "5 passed", ok = true),
            ), emptySet())
        }
        val claims = f.injectable().map { it.claim() }
        assertTrue(claims.toString(), claims.any { it.contains("`DJANGO_SETTINGS=app.test` works") })
    }

    // ---- tool pruning ----

    @Test fun aToolNeverUsedInThisProjectIsHiddenAndComesBackOnDemandWithItsApprovalsUnchanged() = runBlocking {
        val eco = TokenEconomizer(state)
        val push = object : Tool, CallAccess {
            override val spec = ToolSpec("git_push", "push", "{}", ToolAccess.NETWORK)
            override fun accessFor(call: ToolCall) = ToolAccess.NETWORK
            override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, "push", "push", canAlwaysAllow = false)
            override suspend fun run(call: ToolCall, context: ToolContext) = ToolOutcome("pushed", "pushed")
        }
        val godot = object : Tool, AutoLine {
            override val spec = ToolSpec("godot_run", "g", "{}", ToolAccess.EXEC)
            override fun autoLine() = "auto"
            override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, "g", "g")
            override suspend fun run(call: ToolCall, context: ToolContext) = ToolOutcome("ran", "ran")
        }
        val reg = ToolRegistry(listOf(Fake("read_file"), shell(), Fake("web_search", ToolAccess.NETWORK), push, godot))
        repeat(ToolPrune.EVIDENCE_RUNS) { i ->
            val s = eco.open(ctx("p$i"), reg)
            assertTrue(s.registry.specs.any { it.name == "web_search" })
            s.registry["godot_run"]!!.run(ToolCall("g", "godot_run", "{}"), ctx("p$i"))
            s.finish(RunEnd.DONE)
        }
        val s = eco.open(ctx("p-next"), reg)
        val names = s.registry.specs.map { it.name }
        assertFalse("web_search" in names)
        assertFalse("git_push" in names)
        // The work surface is never hidden; a tool used once is protected for good.
        assertTrue("read_file" in names && "shell" in names && "godot_run" in names)
        assertTrue(RestoreTool.NAME in names)
        val restore = s.registry[RestoreTool.NAME]!!
        assertTrue(restore.spec.description.contains("web_search"))
        assertFalse(restore.run(ToolCall("r", RestoreTool.NAME, """{"name":"web_search"}"""), ctx()).isError)
        assertTrue("web_search" in s.registry.specs.map { it.name })
        // A hidden tool keeps its own access and approval card when called: pruning never touches the gate.
        val p = s.registry["git_push"]!!
        assertEquals(ToolAccess.NETWORK, p.accessFor(ToolCall("x", "git_push", "{}")))
        assertFalse(p.preview(ToolCall("x", "git_push", "{}"), ctx()).canAlwaysAllow)
        assertTrue(s.registry["godot_run"] is AutoLine)
    }
}
