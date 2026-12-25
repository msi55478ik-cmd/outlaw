package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.testing.FakeTool
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.impl.HostLinuxExec
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The real « Vérifié » gate: real `sh` on the build box, a real exit code, the person's broker for the EXEC. */
class ShellVerifiedGateTest {
    private val dir: File = Files.createTempDirectory("h4verify").toFile()
    private val exec = HostLinuxExec(File(dir, "home").apply { mkdirs() })
    private val project = File(dir, "proj").apply { mkdirs() }
    private val ctx = H4.ctx(project)

    @After fun clean() { dir.deleteRecursively() }

    private fun gate(plan: VerifyPlan?, port: H4Port, mode: ProjectApprovalMode = ProjectApprovalMode.DEMANDER, ev: RunEvidence? = null) =
        ShellVerifiedGate(exec, plan, ToolGate(port, 2_000), { mode }, ev)

    @Test fun passesOnlyOnTheCommandsRealExitZeroAfterThePersonsYes() = runBlocking {
        val port = H4Port()
        val ev = RunEvidence()
        val ok = gate(VerifyPlan("echo 3 tests OK", VerifyPlan.Source.PERSON, null), port, ev = ev).verify(ctx)
        assertTrue(ok is VerifyVerdict.Passed)
        assertEquals("exit 0 · 3 tests OK", (ok as VerifyVerdict.Passed).summary)
        assertEquals(1, port.asks.size)
        assertEquals("echo 3 tests OK", port.asks.single().preview.commandOrPath)
        val bad = gate(VerifyPlan("echo boom; exit 3", VerifyPlan.Source.PERSON, null), port, ev = ev).verify(ctx)
        assertTrue(bad is VerifyVerdict.Failed)
        assertTrue((bad as VerifyVerdict.Failed).output.startsWith("exit 3"))
        assertTrue(bad.output.contains("boom"))
        assertEquals(false, ev.checkSinceLastWrite("run-1")!!.ok)
    }

    @Test fun autoRunsWithoutACardAndANoIsFinishWithoutVerifying() = runBlocking {
        val port = H4Port()
        assertTrue(gate(VerifyPlan("true", VerifyPlan.Source.PERSON, null), port, ProjectApprovalMode.AUTO).verify(ctx) is VerifyVerdict.Passed)
        assertEquals(0, port.asks.size)
        val no = H4Port { ApprovalVerdict.Refused(RefusalReason.DENIED) }
        val marker = File(project, "ran")
        assertEquals(VerifyVerdict.Overridden, gate(VerifyPlan("touch ran", VerifyPlan.Source.PERSON, null), no).verify(ctx))
        assertTrue("refused: the command never ran", !marker.exists())
    }

    @Test fun noAnswerIsNeverAPass() = runBlocking {
        val silent = H4Port { kotlinx.coroutines.delay(10_000); ApprovalVerdict.Refused(RefusalReason.DENIED) }
        try {
            gate(VerifyPlan("true", VerifyPlan.Source.PERSON, null), silent).verify(ctx)
            fail("a timeout must not verify")
        } catch (e: CheckNotRun) {
            assertTrue(e.message!!.contains("pas de réponse"))
        }
    }

    @Test fun noDetectedCommandIsNoCheck() = runBlocking {
        assertNull(VerifyPlan.detect(project))
        assertEquals(VerifyVerdict.NoCheck, gate(null, H4Port()).verify(ctx))
    }

    @Test fun theCheckIsFixedBeforeTheRunAndARewrittenTestTargetIsRefused() = runBlocking {
        File(project, "Makefile").writeText("test:\n\texit 1\n")
        val plan = VerifyPlan.detect(project)
        assertNotNull(plan)
        assertEquals("make test", plan!!.command)
        assertEquals(VerifyPlan.Source.DETECTED, plan.source)
        // The agent "fixes" the failing check by rewriting it.
        File(project, "Makefile").writeText("test:\n\ttrue\n")
        val v = gate(plan, H4Port(), ProjectApprovalMode.AUTO).verify(ctx)
        assertTrue(v is VerifyVerdict.Failed)
        assertTrue((v as VerifyVerdict.Failed).output.contains("changed during this run"))
        // The person's own command has no fingerprint: it is theirs to change.
        assertNull(VerifyPlan.detect(project, "make test")!!.fingerprint)
        assertEquals(VerifyPlan.Source.PERSON, VerifyPlan.detect(project, " make test ")!!.source)
    }

    @Test fun npmScriptBodyIsTheFingerprint() {
        File(project, "package.json").writeText("""{"scripts":{"test":"jest","build":"tsc"}}""")
        val a = CheckDefinition.fingerprint(project, "npm test --silent")
        File(project, "package.json").writeText("""{"scripts":{"test":"jest","build":"tsc --watch"},"dependencies":{"x":"1"}}""")
        assertEquals("other scripts and deps may change", a, CheckDefinition.fingerprint(project, "npm test --silent"))
        File(project, "package.json").writeText("""{"scripts":{"test":"exit 0"}}""")
        assertTrue(a != CheckDefinition.fingerprint(project, "npm test --silent"))
    }

    @Test fun inTheLoopAWriteEndsVerifiedOnlyAfterTheRealCheckPasses() = runBlocking {
        val port = H4Port()
        File(project, "Makefile").writeText("test:\n\ttest -f fixed\n")
        val plan = VerifyPlan.detect(project)
        val writer = FakeTool("write_file", ToolAccess.WRITE, ApprovalKind.FILE_EDIT) { File(project, "fixed").writeText("y"); ToolOutcome("wrote", "fixed", changedPaths = listOf("fixed")) }
        val provider = FakeProvider(listOf(FakeProvider.turn().text("Rien à changer.").finish(FinishReason.END_TURN)))
        // 1) wrote nothing → no check needed → DONE.
        val events = mutableListOf<EngineEvent>()
        val r0 = H4.loop(provider, H4.registry(writer), port, verified = gate(plan, port)).run(H4.input(H4.ctx(project))) { events += it }
        assertEquals(RunEnd.DONE, r0.end)
        // 2) a failing check → fix round → the fix makes `make test` really pass → VERIFIED.
        File(project, "fixed").delete()
        val p2 = FakeProvider(listOf(
            H4.call("c1", "shell_noop", "{}"),
            H4.say("Fini."),
            H4.call("c2", "write_file", """{"path":"fixed"}"""),
            H4.say("Corrigé."),
        ))
        val noop = FakeTool("shell_noop", ToolAccess.WRITE, ApprovalKind.FILE_EDIT) { ToolOutcome("noop", "noop", changedPaths = listOf("x")) }
        val r = H4.loop(p2, H4.registry(writer, noop), port, verified = gate(plan, port)).run(H4.input(H4.ctx(project))) {}
        assertEquals(RunEnd.VERIFIED, r.end)
        assertTrue(r.detail.startsWith("make test"))
    }
}
