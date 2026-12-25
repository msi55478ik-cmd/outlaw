package com.jarves.mh.outlaw.tool

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.outlaw.tool.fs.GrepTool
import com.jarves.mh.outlaw.tool.fs.ReadFileTool
import com.jarves.mh.outlaw.tool.fs.StrReplaceEditorTool
import com.jarves.mh.outlaw.tool.fs.WriteFileTool
import com.jarves.mh.outlaw.tool.mcp.ProjectMcpConsent
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.tools.impl.HostLinuxExec
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lane H3c: RV-H3b MUST 1 (str_replace_editor view is READ per call, through every wrapper), MUST 2 (insert_text), cheap SHOULDs. */
class H3cFixesTest {
    private val k = ToolTestKit()
    @After fun tearDown() = k.close()

    private fun registry(style: EditStyle = EditStyle.STR_REPLACE, rules: (ToolContext) -> PermissionRules = { PermissionRules.EMPTY }) =
        DefaultTools.registry(DefaultTools.Config(HostLinuxExec(File(k.tmp, "home")), style, web = false, rules = rules), onDemand = false)

    private fun ed(json: String) = k.raw(StrReplaceEditorTool.NAME, json)

    // MUST 1 (i): exact `view` only is READ; everything else of the same tool is WRITE.
    @Test fun strReplaceEditorAccessIsPerCallAndExact() {
        val t = StrReplaceEditorTool()
        assertTrue((t as Any) is CallAccess)
        assertEquals(ToolAccess.WRITE, t.spec.access)
        assertEquals(ToolAccess.READ, t.accessFor(ed("""{"command":"view","path":"a.txt"}""")))
        for (j in listOf(
            """{"command":"create","path":"a.txt","file_text":"x"}""",
            """{"command":"str_replace","path":"a.txt","old_str":"a","new_str":"b"}""",
            """{"command":"insert","path":"a.txt","insert_line":0,"insert_text":"x"}""",
            """{"command":"undo_edit","path":"a.txt"}""",
            """{"command":"VIEW","path":"a.txt"}""",
            """{"command":" view","path":"a.txt"}""",
            """{"command":["view"],"path":"a.txt"}""",
            """{"path":"a.txt"}""",
            """not json""",
            """[]""",
        )) assertEquals(j, ToolAccess.WRITE, t.accessFor(ed(j)))
    }

    // MUST 1 (ii): through DefaultTools' RuleGuardedTool wrapper the per-call access is still visible (editor + shell).
    @Test fun wrappedToolsForwardTheirPerCallAccess() {
        val reg = registry()
        val editor = reg[StrReplaceEditorTool.NAME]!!
        assertTrue(editor is RuleGuardedTool)
        assertTrue(editor is CallAccess)
        assertEquals(ToolAccess.READ, editor.accessFor(ed("""{"command":"view","path":"a.txt"}""")))
        assertEquals(ToolAccess.WRITE, editor.accessFor(ed("""{"command":"create","path":"a.txt","file_text":"x"}""")))
        val shell = reg[ShellTool.NAME]!!
        assertEquals(ToolAccess.NETWORK, shell.accessFor(k.call(ShellTool.NAME, "command" to "curl https://example.com")))
        assertEquals(ToolAccess.EXEC, shell.accessFor(k.call(ShellTool.NAME, "command" to "ls")))
        // a tool without per-call access keeps its declared one
        assertEquals(ToolAccess.READ, reg[ReadFileTool.NAME]!!.accessFor(k.call(ReadFileTool.NAME, "path" to "a.txt")))
    }

    // MUST 1: the gate with the per-call access — view needs no card (Demander) and runs in Plan; writes still ask / are refused.
    @Test fun gateClearsViewWithoutACardButStillAsksForWrites() = runBlocking {
        k.file("a.txt", "one\ntwo\n")
        val editor = registry()[StrReplaceEditorTool.NAME]!!
        var asks = 0
        val gate = ToolGate({ asks++; ApprovalVerdict.Refused(RefusalReason.DENIED) }, timeoutMs = 1_000)
        val view = ed("""{"command":"view","path":"a.txt"}""")
        val create = ed("""{"command":"create","path":"b.txt","file_text":"x"}""")
        val ask = { c: com.jarves.mh.outlaw.core.ToolCall -> suspend { ApprovalAsk("run1", "proj", c, editor.preview(c, k.context)) } }

        assertEquals(GateResult.Cleared(asked = false, source = null), gate.clearCall(ProjectApprovalMode.DEMANDER, editor, view, ask(view)))
        assertEquals(GateResult.Cleared(asked = false, source = null), gate.clearCall(ProjectApprovalMode.PLAN, editor, view, ask(view)))
        assertEquals(0, asks)
        val out = editor.run(view, k.context)
        assertFalse(out.content, out.isError)
        assertTrue(out.content.contains("two"))

        val demander = gate.clearCall(ProjectApprovalMode.DEMANDER, editor, create, ask(create))
        assertTrue(demander is GateResult.Blocked && demander.reason == RefusalReason.DENIED)
        assertEquals(1, asks)
        val plan = gate.clearCall(ProjectApprovalMode.PLAN, editor, create, ask(create))
        assertTrue(plan is GateResult.Blocked && plan.reason == RefusalReason.PLAN_MODE)
        assertFalse(File(k.project, "b.txt").exists())
    }

    // MUST 1: a view stays a read — ignore rules and `read_file(...)` deny rules still apply; a malformed rules file
    // (fail closed for non-reads) does not block a view but still blocks an edit.
    @Test fun viewIsJudgedAsAReadByTheRules() = runBlocking {
        k.file("private/k.txt", "s3cret\n")
        k.file("a.txt", "a\n")
        val denyRead = PermissionRules.parse("""{"deny":["read_file(private/*)"]}""")
        val editor = registry(rules = { denyRead })[StrReplaceEditorTool.NAME]!!
        val viewSecret = editor.run(ed("""{"command":"view","path":"private/k.txt"}"""), k.context)
        assertTrue(viewSecret.isError)
        assertTrue(viewSecret.content, viewSecret.content.contains("rule"))
        assertFalse(viewSecret.content.contains("s3cret"))
        // without the rule the same view reads the file (so the rule is what refused it)
        assertTrue(registry()[StrReplaceEditorTool.NAME]!!.run(ed("""{"command":"view","path":"private/k.txt"}"""), k.context).content.contains("s3cret"))

        k.file(".outlaw/permissions.json", "{ broken")
        val failClosed = registry(rules = { PermissionRules.load(it.hostWorkspace) })[StrReplaceEditorTool.NAME]!!
        assertFalse(failClosed.run(ed("""{"command":"view","path":"a.txt"}"""), k.context).isError)
        assertTrue(failClosed.run(ed("""{"command":"create","path":"c.txt","file_text":"x"}"""), k.context).isError)
        assertFalse(File(k.project, "c.txt").exists())
    }

    // MUST 2: insert takes insert_text (Claude text_editor_20250728) and new_str alike; neither → an error naming insert_text.
    @Test fun insertAcceptsInsertTextAndNewStr() = runBlocking {
        val t = StrReplaceEditorTool()
        k.file("a.txt", "one\ntwo\n")
        k.file("b.txt", "one\ntwo\n")
        assertFalse(t.run(ed("""{"command":"insert","path":"a.txt","insert_line":1,"insert_text":"mid"}"""), k.context).isError)
        assertFalse(t.run(ed("""{"command":"insert","path":"b.txt","insert_line":1,"new_str":"mid"}"""), k.context).isError)
        assertEquals("one\nmid\ntwo\n", k.read("a.txt"))
        assertEquals(k.read("a.txt"), k.read("b.txt"))
        val preview = t.preview(ed("""{"command":"insert","path":"a.txt","insert_line":0,"insert_text":"top"}"""), k.context)
        assertTrue(preview.diffPreview.orEmpty().contains("+top"))
        val none = t.run(ed("""{"command":"insert","path":"a.txt","insert_line":0}"""), k.context)
        assertTrue(none.isError)
        assertTrue(none.content, none.content.contains("insert_text"))
        assertTrue(t.spec.parametersSchema.contains("\"insert_text\""))
    }

    // SHOULD 1: a dangling symlink (to an outside path or into secrets/) is refused; nothing is created at its target.
    @Test fun danglingSymlinksAreRefused() = runBlocking {
        val outside = File(k.tmp, "outside/new.txt")
        Files.createSymbolicLink(File(k.project, "x").toPath(), outside.toPath())
        Files.createSymbolicLink(File(k.project, "dir").toPath(), File(k.tmp, "nowhere").toPath())
        val w = WriteFileTool()
        assertTrue(w.run(k.call("write_file", "file_path" to "x", "content" to "pwn"), k.context).isError)
        assertTrue(w.run(k.call("write_file", "file_path" to "dir/y.txt", "content" to "pwn"), k.context).isError)
        assertFalse(outside.exists())
        assertFalse(File(k.tmp, "nowhere").exists())
        assertTrue(StrReplaceEditorTool().run(ed("""{"command":"create","path":"x","file_text":"pwn"}"""), k.context).isError)
        assertFalse(outside.exists())
    }

    // SHOULD 5: the budget and Stop are checked INSIDE one file's match (a catastrophic regex no longer runs unbounded).
    @Test fun grepBudgetIsCheckedInsideAMatch() {
        val long = "a".repeat(5_000)
        fun abandoned(chars: CharSequence) = try { Regex("b").containsMatchIn(chars); false } catch (e: GrepTool.BudgetedChars.OutOfBudget) { true }
        assertFalse(abandoned(GrepTool.BudgetedChars(long, System.nanoTime() + 60_000_000_000L, kotlinx.coroutines.Job())))
        assertTrue("past the deadline", abandoned(GrepTool.BudgetedChars(long, System.nanoTime() - 1, kotlinx.coroutines.Job())))
        val stopped = kotlinx.coroutines.Job().apply { cancel() }
        assertTrue("after Stop", abandoned(GrepTool.BudgetedChars(long, Long.MAX_VALUE, stopped)))
        assertEquals(long, GrepTool.BudgetedChars(long, Long.MAX_VALUE, null).toString())
    }

    // SHOULD 6: the run's own cancellation is not swallowed by the project-server consent (it stops the run).
    @Test fun projectMcpConsentLetsTheRunsCancellationThrough() = runBlocking {
        val asked = CompletableDeferred<Unit>()
        val consent = ProjectMcpConsent(
            store = File(k.tmp, "consent.txt"),
            port = { asked.complete(Unit); kotlinx.coroutines.awaitCancellation() },
            projectRoot = k.project,
            projectSlug = "proj",
            runId = { "run1" },
            mode = { ProjectApprovalMode.DEMANDER },
            timeoutMs = 60_000,
        )
        val server = McpServer(id = "p", name = "p", transport = McpTransport.STDIO, command = "node", args = listOf("s.js"), scope = McpScope.PROJECT)
        val d = async { consent.allow(server) }
        withTimeout(5_000) { asked.await() }
        d.cancel()
        var propagated = false
        try { d.await() } catch (e: CancellationException) { propagated = true }
        assertTrue(propagated)
    }
}
