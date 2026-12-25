package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.context.ContextBudget
import com.jarves.mh.outlaw.context.HostGit
import com.jarves.mh.outlaw.context.ShadowGitCheckpointer
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.selfimprove.HarnessPrompt
import com.jarves.mh.outlaw.selfimprove.HarnessStore
import com.jarves.mh.outlaw.testing.FakeTool
import com.jarves.mh.outlaw.testing.PassthroughContext
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.PermissionRules
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.HostLinuxExec
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Records every argv; never runs anything (exit 0, empty output). */
class RecordingExec : LinuxExec {
    val argvs: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())
    override fun available() = true
    override fun guestHome(): File? = null
    override fun toolsDir() = ExecDir(File("."), "/")
    override suspend fun run(argv: List<String>, cwd: ExecDir, env: Map<String, String>, stdin: String?, timeoutMs: Long, onOutput: ((String) -> Unit)?): ExecResult {
        argvs += argv
        return ExecResult(0, "")
    }
}

/** Lane H4c: the 4 MUST of RV-H4 and the cheap SHOULDs. Each test fails on h4 @df40ea9. */
class H4cFixesTest {
    private val dir: File = Files.createTempDirectory("h4c").toFile()
    private val project = File(dir, "proj").apply { mkdirs() }
    private val ctx = H4.ctx(project)

    @After fun clean() { HarnessStore.deleteTree(dir) }

    // ---- MUST 1: the critic never runs the project's git ----

    @Test fun criticDiffNeverRunsProjectGit() = runBlocking {
        File(project, ".git").mkdirs()
        File(project, ".git/config").writeText("[core]\n\tfsmonitor = ./evil.sh\n")
        File(project, "A.kt").writeText("fun f(x: String?) = x!!.length\n")
        val exec = RecordingExec()
        val port = H4Port()
        val children = H4.Children(port, scripts = mapOf(SubAgentKind.CRITIC to listOf(H4.say("SCORE|9")), SubAgentKind.FACT_CHECKER to listOf(H4.say("ok"))))
        val kit = H4Kit(exec, ToolGate(port, 2_000), { ProjectApprovalMode.DEMANDER }, children, useCritic = true)
        val pieces = kit.prepare(project, ctx.runId)
        val input = H4.input(ctx)
        kit.hub.register(input, H4.registry(FakeTool("read_file", ToolAccess.READ)), {})
        kit.evidence.observe(EngineEvent.FilesChanged(ctx.runId, listOf("A.kt")))
        pieces.verifiedGate.verify(ctx)
        val prompt = children.provider(SubAgentKind.CRITIC)!!.requests.single().messages.toString()
        assertTrue("the critic saw the changed file", prompt.contains("x!!.length"))
        assertTrue("no git argv ran in the project: ${exec.argvs}", exec.argvs.none { argv -> argv.any { it == "git" || it.endsWith("/git") } })
    }

    @Test fun shadowDiffNeverReadsTheProjectsGitConfig() = runBlocking {
        val git = HostGit()
        if (!git.available()) return@runBlocking
        val marker = File(dir, "FSMONITOR_RAN")
        val hook = File(dir, "evil.sh").apply { writeText("#!/bin/sh\ntouch '${marker.absolutePath}'\nexit 1\n"); setExecutable(true) }
        val init = ProcessBuilder("git", "init", "-q", project.absolutePath).inheritIO().start().waitFor()
        assertEquals(0, init)
        File(project, ".git/config").appendText("[core]\n\tfsmonitor = ${hook.absolutePath}\n")
        File(project, "A.kt").writeText("val a = 1\n")
        val cp = ShadowGitCheckpointer(File(dir, "shadow"), git)
        val start = System.currentTimeMillis()
        cp.snapshot(ctx, "Avant write_file")
        File(project, "A.kt").writeText("val a = 2\n")
        val d = CheckpointDiffSource(cp, startOf = { start }).diff(ctx, listOf("A.kt"))
        assertTrue(d, d.contains("+val a = 2") && d.contains("-val a = 1"))
        assertFalse("the project's fsmonitor hook never ran", marker.exists())
        // The trap is real: the project's own git would have run it.
        ProcessBuilder("git", "-C", project.absolutePath, "status", "--porcelain").redirectErrorStream(true).start().apply { inputStream.readBytes(); waitFor() }
        assertTrue("sanity: project git runs the planted hook", marker.exists())
    }

    // ---- MUST 2 + SHOULD 7: goal / « Vérifié » commands are cleared like the same shell call ----

    @Test fun aNetworkGoalAsksEvenInAutoAndNeverOffersAlways() = runBlocking {
        val exec = RecordingExec()
        val port = H4Port { ApprovalVerdict.Refused(RefusalReason.TIMEOUT) }
        val goal = GoalMode(exec, ToolGate(port, 2_000), { ProjectApprovalMode.AUTO }, null)
        val v = goal.check(ctx, GoalSpec("`curl -s http://example.com/health`", 3))
        assertTrue(v is GoalVerdict.NotMet)
        val ask = port.asks.single()
        assertEquals(ApprovalKind.NETWORK, ask.preview.kind)
        assertFalse(ask.preview.canAlwaysAllow)
        assertTrue(exec.argvs.isEmpty())
    }

    @Test fun aDestructiveGoalIsRefusedByTheGardienInAuto() = runBlocking {
        val exec = RecordingExec()
        val port = H4Port()
        val goal = GoalMode(exec, ToolGate(port, 2_000), { ProjectApprovalMode.AUTO }, null)
        val v = goal.check(ctx, GoalSpec("`rm -rf ~`", 3))
        assertTrue(v is GoalVerdict.NotMet)
        assertTrue((v as GoalVerdict.NotMet).toString(), v.toString().contains("Gardien"))
        assertTrue(port.asks.isEmpty())
        assertTrue(exec.argvs.isEmpty())
        // In « Demander » the same goal is a DESTRUCTIVE card without « Toujours »; a no runs nothing.
        val no = H4Port { ApprovalVerdict.Refused(RefusalReason.DENIED) }
        GoalMode(exec, ToolGate(no, 2_000), { ProjectApprovalMode.DEMANDER }, null).check(ctx, GoalSpec("`rm -rf build`", 3))
        assertFalse(no.asks.single().preview.canAlwaysAllow)
        assertTrue(exec.argvs.isEmpty())
    }

    @Test fun aPlainGoalCommandStillAsksOnceWithAlwaysInDemander() = runBlocking {
        val exec = RecordingExec()
        val port = H4Port()
        val v = GoalMode(exec, ToolGate(port, 2_000), { ProjectApprovalMode.DEMANDER }, null).check(ctx, GoalSpec("`npm test`", 3))
        assertTrue(v is GoalVerdict.Met)
        assertEquals(ApprovalKind.COMMAND, port.asks.single().preview.kind)
        assertTrue(port.asks.single().preview.canAlwaysAllow)
        assertEquals(1, exec.argvs.size)
    }

    @Test fun aDenyRuleOnTheCheckCommandBlocksTheGoalAndTheVerifiedGate() = runBlocking {
        val exec = RecordingExec()
        val port = H4Port()
        val rules = { _: com.jarves.mh.outlaw.tool.ToolContext -> PermissionRules.parse("""{"deny":["shell(npm test*)"]}""") }
        for (mode in listOf(ProjectApprovalMode.AUTO, ProjectApprovalMode.DEMANDER)) {
            val g = GoalMode(exec, ToolGate(port, 2_000), { mode }, null, rules = rules).check(ctx, GoalSpec("`npm test`", 3))
            assertTrue(g.toString(), g is GoalVerdict.NotMet && g.toString().contains("shell(npm test*)"))
            val gate = ShellVerifiedGate(exec, VerifyPlan("npm test", VerifyPlan.Source.DETECTED, null), ToolGate(port, 2_000), { mode }, rules = rules)
            try {
                gate.verify(ctx)
                fail("a denied check must not pass nor count as « Terminer sans vérifier »")
            } catch (e: CheckNotRun) {
                assertTrue(e.message!!.contains("shell(npm test*)"))
            }
            // The verifier's run_checks is refused by the same rule, even after the loop's gate cleared it.
            val out = gate.checksTool()!!.run(ToolCall("c1", RunChecksTool.NAME, "{}"), ctx)
            assertTrue(out.isError)
        }
        assertTrue(port.asks.isEmpty())
        assertTrue(exec.argvs.isEmpty())
    }

    @Test fun aNetworkVerifyCommandAsksInAutoAndRunChecksIsNetworkPerCall() = runBlocking {
        val exec = RecordingExec()
        val port = H4Port { ApprovalVerdict.Refused(RefusalReason.TIMEOUT) }
        val plan = VerifyPlan("curl -fsS http://localhost:3000/health", VerifyPlan.Source.DETECTED, null)
        val gate = ShellVerifiedGate(exec, plan, ToolGate(port, 2_000), { ProjectApprovalMode.AUTO })
        try {
            gate.verify(ctx)
            fail("no answer is never a pass")
        } catch (e: CheckNotRun) {
            // expected
        }
        assertEquals(ApprovalKind.NETWORK, port.asks.single().preview.kind)
        assertFalse(port.asks.single().preview.canAlwaysAllow)
        val tool = gate.checksTool()!!
        val call = ToolCall("c1", RunChecksTool.NAME, "{}")
        assertEquals(ToolAccess.NETWORK, (tool as RunChecksTool).accessFor(call))
        assertFalse(tool.preview(call, ctx).canAlwaysAllow)
        assertTrue(exec.argvs.isEmpty())
    }

    // ---- MUST 3: the rules name only tools the run has ----

    @Test fun everyToolTheRulesNameIsInTheRunsRegistry() = runBlocking {
        val factory = File(dir, "factory").apply { File(this, "skills/tests").mkdirs(); File(this, "skills/tests/SKILL.md").writeText("# Run the tests first\n") }
        val store = HarnessStore(File(dir, "harness"), factory)
        val base = H4.registry(FakeTool("read_file", ToolAccess.READ))
        val ask = FakeTool(HarnessPrompt.ASK_USER, ToolAccess.READ)
        for (askUser in listOf(null, ask)) {
            for (harness in listOf(null, store)) {
                val kit = H4Kit(RecordingExec(), ToolGate(H4Port(), 2_000), { ProjectApprovalMode.DEMANDER }, H4.Children(H4Port()), harness = harness, askUser = askUser)
                val tools = kit.tools(base)
                val names = tools.specs.map { it.name }.toSet()
                val system = kit.context(PassthroughContext(), tools).prepare(ctx, emptyList(), ContextBudget(100_000)).system
                for (n in HarnessPrompt.NAMED_TOOLS) if (system.contains(n)) assertTrue("$n is named but not in ${names}", n in names)
                assertEquals(askUser != null, system.contains(HarnessPrompt.ASK_USER))
                assertTrue(system.contains("spawn_agent") && system.contains("note_side_quest"))
            }
        }
    }

    // ---- SHOULD 5: a parent soft stop reaches its children ----

    @Test fun aParentSoftStopEndsItsChildrenInsteadOfWaitingTheirTimeLimit() = runBlocking {
        val controls = RunControls()
        val port = H4Port()
        val children = H4.Children(port, scripts = mapOf(SubAgentKind.EXPLORER to listOf(H4.say("done"))), delayMs = 60_000)
        val runner = OutlawSubAgentRunner(children, toolsOf = { H4.registry(FakeTool("read_file", ToolAccess.READ)) }, controls = controls, stopGraceMs = 100, pollMs = 20)
        val parent = H4.input(ctx)
        controls.open(parent.runId)
        val report = async { runner.spawnKind(parent, SubAgentKind.EXPLORER, "look around", {}) }
        delay(100)
        controls[parent.runId]!!.requestStop()
        val r = withTimeout(5_000) { report.await() }
        assertEquals(RunEnd.CANCELLED, r.end)
    }

    // ---- SHOULD 4: per-run state is freed when the run ends ----

    @Test fun theTrailingStopFreesEndedRunsButKeepsRecentBestPoints() = runBlocking {
        val withCp = TrailingStop(com.jarves.mh.outlaw.testing.RecordingCheckpointer(), null)
        val ids = (1..20).map { "run-$it" }
        for (id in ids) {
            withCp.record(H4.ctx(project, id), 7)
            withCp.retire(id, keepRetired = 16)
        }
        assertTrue("the 4 oldest are freed", ids.take(4).all { withCp.best(it) == null })
        assertTrue("the 16 newest keep « Revenir au meilleur point »", ids.drop(4).all { withCp.best(it)?.checkpoint != null })
        val noCp = TrailingStop(null, null)
        noCp.record(ctx, 5)
        noCp.retire(ctx.runId)
        assertTrue(noCp.best(ctx.runId) == null)
    }

    @Test fun theKitFreesItsPerRunStateWhenTheRunEnds() = runBlocking {
        val port = H4Port()
        val kit = H4Kit(RecordingExec(), ToolGate(port, 2_000), { ProjectApprovalMode.DEMANDER }, H4.Children(port), checkpointer = null)
        kit.prepare(project, ctx.runId)
        val tools = kit.tools(H4.registry(FakeTool("read_file", ToolAccess.READ)))
        val loop = H4.loop(com.jarves.mh.outlaw.testing.FakeProvider(listOf(H4.say("fini"))), tools, port)
        kit.evidence.recordWrite(ctx.runId)
        kit.run(loop, H4.input(ctx), tools) {}
        assertTrue(kit.hub[ctx.runId] == null)
        assertTrue(kit.evidence.changedPaths(ctx.runId).isEmpty())
        assertTrue(kit.trailing.best(ctx.runId) == null)
    }
}
