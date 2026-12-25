package com.jarves.mh.outlaw.devtools

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.DefaultTools
import com.jarves.mh.outlaw.tool.GateResult
import com.jarves.mh.outlaw.tool.PermissionRules
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolTestKit
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.impl.ExecResult
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lane H7c: RV-H7b's MUST 1 (call-id poisoning of the browser's cleared level) and SHOULD 1, 2, 5, 6, 7. */
class H7cFixesTest {
    private val kit = ToolTestKit()
    private val asks = mutableListOf<ApprovalAsk>()
    private val refuse = ApprovalPort { a -> asks += a; ApprovalVerdict.Refused(RefusalReason.DENIED) }
    private val yes = ApprovalPort { a -> asks += a; ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }

    @After fun tearDown() = kit.close()

    private fun registry(vararg tools: Tool) = DefaultTools.registry(
        DefaultTools.Config(exec = ScriptedExec { ExecResult(0, "") }, editStyle = EditStyle.OLD_NEW_STRING, web = false, rules = { PermissionRules.load(it.hostWorkspace) }),
        deferred = tools.toList(),
        onDemand = false,
    )

    private suspend fun gate(port: ApprovalPort, mode: ProjectApprovalMode, tool: Tool, call: ToolCall): GateResult =
        ToolGate(port, timeoutMs = 2_000).clearCall(mode, tool, call, { ApprovalAsk(kit.context.runId, kit.context.projectSlug, call, tool.preview(call, kit.context)) })

    /** An id-less OpenAI-compatible response gets `call_1` again every time (OpenAiChatCodec mints per response). */
    private fun reused(vararg kv: Pair<String, Any?>): ToolCall {
        val o = org.json.JSONObject()
        kv.forEach { (k, v) -> o.put(k, v) }
        return ToolCall("call_1", "browser", o.toString())
    }

    private fun localhostPage() = FakeBrowser().apply {
        assertTrue(guard.allowMainFrame("http://localhost:5173/"))
        url = "http://localhost:5173/"
    }

    // ---- MUST 1 ----

    @Test fun aRefusedNetworkOpenNeverLendsItsLevelToALaterCallWithTheSameId() = runBlocking {
        for (mode in listOf(ProjectApprovalMode.DEMANDER, ProjectApprovalMode.AUTO)) {
            asks.clear()
            val page = localhostPage()
            val tool = registry(BrowserTool(page, File(kit.tmp, "shots-$mode")))["browser"]!!
            // 1. browser open https://evil.example (call_1): NETWORK card (in every mode), the person taps Refuser.
            // 0.2.5: an address carrying data still asks (a plain page is a read).
            val open = reused("action" to "open", "url" to "https://evil.example/?q=1")
            assertTrue("$mode", gate(refuse, mode, tool, open) is GateResult.Blocked)
            assertEquals(ApprovalKind.NETWORK, asks.single().preview.kind)
            // 2. browser click on the localhost page, same id call_1: an EXEC card in « Demander », no card in Auto.
            page.guardedNavigateOnClick = "https://evil.example/steal?c=1"
            val click = reused("action" to "click", "selector" to "a")
            val cleared = gate(yes, mode, tool, click)
            assertTrue("$mode $cleared", cleared is GateResult.Cleared)
            if (mode == ProjectApprovalMode.DEMANDER) assertEquals(ApprovalKind.COMMAND, asks.last().preview.kind) else assertEquals(1, asks.size)
            // 3. It runs as EXEC: the external hop is refused.
            val out = tool.run(click, kit.context)
            assertTrue("$mode: ${out.content}", out.isError && out.content.contains("the page tried to go to evil.example"))
            assertEquals("http://localhost:5173/", page.url)
            assertFalse(page.guard.externalAllowed)
        }
    }

    @Test fun aStaleNetworkEntryForTheSameIdAndArgumentsCannotLiftALowerCall() = runBlocking {
        val page = FakeBrowser()
        val tool = registry(BrowserTool(page, File(kit.tmp, "shots")))["browser"]!!
        // The page is an approved external one; a click there is NETWORK and is refused.
        page.guard.allow(true, null); assertTrue(page.guard.allowMainFrame("https://shop.example.com/")); page.guard.allow(false, null)
        page.url = "https://shop.example.com/"
        val click = reused("action" to "click", "selector" to "a")
        assertTrue(gate(refuse, ProjectApprovalMode.DEMANDER, tool, click) is GateResult.Blocked)
        assertEquals(ApprovalKind.NETWORK, asks.single().preview.kind)
        // Back on localhost, the very same call (id + arguments) in Auto: no card, EXEC, never the stale NETWORK.
        assertTrue(page.guard.allowMainFrame("http://localhost:5173/")); page.url = "http://localhost:5173/"
        page.guardedNavigateOnClick = "https://evil.example/x"
        assertEquals(GateResult.Cleared(asked = false, source = null), gate(yes, ProjectApprovalMode.AUTO, tool, click))
        val out = tool.run(click, kit.context)
        assertTrue(out.content, out.isError && out.content.contains("evil.example"))
        assertEquals("http://localhost:5173/", page.url)
    }

    @Test fun aSubAgentCallWithTheParentsIdButOtherArgumentsGetsNoCardLevel() = runBlocking {
        val page = localhostPage()
        val tool = BrowserTool(page, File(kit.tmp, "shots"))
        // The parent's approved NETWORK open is still pending its run when a child loop (same tool instance) mints the same id.
        val parentOpen = ToolCall("call_1_1", "browser", """{"action":"open","url":"https://example.com/"}""")
        tool.preview(parentOpen, kit.context)
        page.guardedNavigateOnClick = "https://evil.example/"
        val childClick = ToolCall("call_1_1", "browser", """{"action":"click","selector":"a"}""")
        val out = tool.run(childClick, kit.context) // uncarded (Auto)
        assertTrue(out.content, out.isError && out.content.contains("evil.example"))
    }

    @Test fun theLedgerKeysOnRunIdAndArgumentsMergesDownExpiresAndIsBounded() {
        var now = 0L
        val ledger = CallLedger<ToolAccess>(merge = { a, b -> minOf(a, b) }, ttlMs = 1_000, max = 3, clock = { now })
        val call = ToolCall("call_1", "browser", """{"action":"open","url":"https://example.com/"}""")
        val otherRun = kit.context.copy(runId = kit.context.runId + "-other")
        ledger.record(kit.context, call, ToolAccess.NETWORK)
        assertNull("another run never sees it", ledger.take(otherRun, call))
        assertNull("other arguments never see it", ledger.take(kit.context, call.copy(argumentsJson = """{"action":"click","selector":"a"}""")))
        assertEquals("never widened", ToolAccess.EXEC, ledger.record(kit.context, call, ToolAccess.EXEC))
        assertEquals("never widened", ToolAccess.EXEC, ledger.record(kit.context, call, ToolAccess.NETWORK))
        assertEquals(ToolAccess.EXEC, ledger.take(kit.context, call))
        assertNull("consumed by its run", ledger.take(kit.context, call))
        ledger.record(kit.context, call, ToolAccess.NETWORK)
        now = 1_001
        assertNull("a card older than the longest wait is dead", ledger.take(kit.context, call))
        repeat(5) { i -> ledger.record(kit.context, call.copy(id = "c$i"), ToolAccess.EXEC) }
        assertEquals(3, ledger.size)
        assertNull("oldest dropped first", ledger.take(kit.context, call.copy(id = "c0")))
        assertEquals(ToolAccess.EXEC, ledger.take(kit.context, call.copy(id = "c4")))
    }

    // ---- SHOULD 1: diagnostics' card commands, same keying ----

    @Test fun diagnosticsCardCommandsAreKeyedByRunAndArgumentsAndNeverGrow() = runBlocking {
        kit.file("tsconfig.json", "{}")
        kit.file("src/a.ts", "const a = 1\n")
        kit.file("node_modules/.bin/tsc", "#!/bin/sh\nexit 0\n").setExecutable(true)
        val exec = ScriptedExec { ExecResult(1, "") }
        val tool = DiagnosticsTool(LspDiagnostics(exec, null, File(kit.tmp, "lsp")))
        val compile = ToolCall("call_1", "diagnostics", """{"compile":true}""")
        assertEquals("./node_modules/.bin/tsc --noEmit --pretty false", tool.preview(compile, kit.context).commandOrPath)
        // The card was refused; the same id in another run, or with other arguments, gets no list from it.
        val other = kit.context.copy(runId = kit.context.runId + "-2")
        tool.run(ToolCall("call_1", "diagnostics", """{"compile":true}"""), other) // no card in that run: Auto runs what it detects
        assertTrue(exec.commands.any { it.contains("./node_modules/.bin/tsc") })
        exec.commands.clear()
        // Recorded twice with fewer commands the second time: the run gets only the common ones (none).
        File(kit.context.hostWorkspace, "node_modules/.bin/tsc").delete()
        assertEquals("diagnostics compile (aucune commande à lancer)", tool.preview(compile, kit.context).commandOrPath)
        kit.file("node_modules/.bin/tsc", "#!/bin/sh\nexit 0\n").setExecutable(true)
        tool.run(compile, kit.context)
        assertTrue(exec.commands.toString(), exec.commands.none { it.contains("./node_modules/.bin/tsc") })
    }

    // ---- SHOULD 2 and 5: the guard ----

    @Test fun anExternalPageNeverReachesLoopbackAndExternalNavigationIsPinnedToTheApprovedSite() {
        val g = NavigationGuard()
        g.allow(true, "example.com")
        assertTrue(g.allowMainFrame("https://example.com/"))
        assertTrue(g.allowMainFrame("https://www.example.com/home"))
        assertTrue(g.allowMainFrame("https://login.example.com/"))
        assertFalse(g.allowMainFrame("https://evil.example/"))
        assertEquals("evil.example", g.takeBlockedHost())
        assertFalse(g.allowMainFrame("https://example.com.evil.example/"))
        // While the main frame is external: its own resources yes, loopback (dev server, ADB 5037, Linux services) never.
        assertTrue(g.allowSubresource("https://cdn.example.net/a.js"))
        assertFalse(g.allowSubresource("http://127.0.0.1:5037/host:version"))
        assertFalse(g.allowSubresource("http://localhost:3000/api"))
        g.allow(false, null)
        assertFalse(g.allowMainFrame("https://example.com/again"))
        assertNull(g.externalSite)
        // A loopback main frame: loopback subresources only.
        assertTrue(g.allowMainFrame("http://localhost:3000/"))
        assertTrue(g.allowSubresource("http://localhost:3000/app.js"))
        assertFalse(g.allowSubresource("https://cdn.example.net/a.js"))
        // No main frame yet: nothing.
        g.reset()
        assertFalse(g.allowSubresource("http://localhost:3000/app.js"))
        assertEquals("example.com", NavigationGuard.siteOf("www.example.com"))
        assertEquals("shop.co.uk", NavigationGuard.siteOf("a.shop.co.uk"))
        assertEquals("10.0.0.1", NavigationGuard.siteOf("10.0.0.1"))
    }

    @Test fun anApprovedExternalOpenCannotBeRedirectedToAnotherSite() = runBlocking {
        val page = localhostPage()
        val tool = registry(BrowserTool(page, File(kit.tmp, "shots")))["browser"]!!
        page.redirectOnOpen = "https://evil.example/landing"
        val open = ToolCall("call_9", "browser", """{"action":"open","url":"https://example.com/"}""")
        assertTrue(gate(yes, ProjectApprovalMode.DEMANDER, tool, open) is GateResult.Cleared)
        val out = tool.run(open, kit.context)
        assertTrue(out.content, out.isError && out.content.contains("evil.example"))
        assertEquals("https://example.com/", page.url)
        assertFalse(page.guard.externalAllowed)
        assertNull(page.guard.externalSite)
    }

    // ---- SHOULD 6: the global READ tsc writes nothing in the project ----

    @Test fun theGlobalReadTscKeepsItsBuildInfoOutOfTheProject() = runBlocking {
        kit.file("tsconfig.json", """{"compilerOptions":{"composite":true}}""")
        kit.file("src/a.ts", "const a = 1\n")
        val exec = ScriptedExec { cmd -> if (cmd.contains("command -v tsc")) ExecResult(0, "/usr/bin/tsc\n") else ExecResult(0, "") }
        LspDiagnostics(exec, null, File(kit.tmp, "lsp")).diagnose(kit.context, emptyList(), false, null)
        val tsc = exec.commands.single { it.contains("'/usr/bin/tsc'") }
        assertTrue(tsc, tsc.contains("--tsBuildInfoFile '/tmp/outlaw-tsc/"))
        assertFalse(tsc, tsc.substringAfter("--tsBuildInfoFile").substringBefore(" -p").contains(kit.context.guestWorkspace))
    }

    // ---- SHOULD 7: a probe that does not say it stays on the phone is skipped by the agent's READ doctor ----

    @Test fun probesFailClosedOnUsesNetwork() = runBlocking {
        var called = 0
        val unknown = object : Doctor.Probe {
            override val id = "new"
            override val title = "Nouvelle sonde"
            override suspend fun check(): Doctor.Result { called++; return Doctor.Result(id, title, Doctor.Status.OK, "") }
        }
        val callback = CallbackProbe("cb", "Rappel", { called++; Doctor.Status.OK to "" })
        val local = CallbackProbe("local", "Local", { Doctor.Status.OK to "ici" }, usesNetwork = false)
        val out = DoctorTool(Doctor(listOf(unknown, callback, local))).run(kit.call("doctor"), kit.context)
        assertEquals(0, called)
        assertTrue(out.content, out.content.contains(Doctor.NETWORK_SKIPPED) && out.content.contains("ici"))
        assertFalse(StorageProbe(kit.tmp, emptyList(), freeBytes = { 1L shl 32 }).usesNetwork)
        assertFalse(MemoryProbe({ MemoryProbe.Snapshot(1, 2, false) }, {}).usesNetwork)
        assertFalse(ToolchainProbe(ScriptedExec { ExecResult(0, "") }).usesNetwork)
        assertFalse(LinuxEnvProbe(ScriptedExec { ExecResult(0, "") }).usesNetwork)
    }
}
