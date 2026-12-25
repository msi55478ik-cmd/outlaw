package com.jarves.mh.outlaw.devtools

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.DefaultTools
import com.jarves.mh.outlaw.tool.GateResult
import com.jarves.mh.outlaw.tool.PermissionRules
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolTestKit
import com.jarves.mh.outlaw.tool.accessFor
import com.jarves.mh.tools.impl.ExecResult
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The 0.5 rule holds for every dev tool: in « Demander » each non-READ call goes to the broker, and anything but the
 * person's yes (no, timeout, error) means the call did not run; NETWORK asks in every mode; Plan refuses EXEC.
 * The tools go through H3's registry (RuleGuardedTool keeps their per-call access).
 */
class DevToolsGateTest {
    private val kit = ToolTestKit()
    private val asks = mutableListOf<ApprovalAsk>()
    private val refuse = ApprovalPort { a -> asks += a; ApprovalVerdict.Refused(RefusalReason.DENIED) }
    private val page = FakeBrowser()

    private val devTools = listOf(
        SearchCodeTool(SemanticIndex(File(kit.tmp, "idx"))),
        FindSymbolTool(SemanticIndex(File(kit.tmp, "idx"))),
        DiagnosticsTool(LspDiagnostics(ScriptedExec { ExecResult(0, "") }, null, File(kit.tmp, "lsp"))),
        BrowserTool(page, File(kit.tmp, "shots")),
        GitHubTool { null },
        DoctorTool(Doctor(emptyList())),
        DeviceAppTool(DeviceAppRunner(object : AppPlatform {
            override fun packageName(apk: File) = null
            override fun isInstalled(packageName: String) = false
            override fun installedMatches(apk: File) = false
            override suspend fun install(apk: File, launchAfter: Boolean, timeoutMs: Long): AppPlatform.InstallResult? = error("must never run")
            override fun launch(packageName: String): Boolean = error("must never run")
        }), File(kit.tmp, "shots")),
    )

    private val registry = DefaultTools.registry(
        DefaultTools.Config(exec = ScriptedExec { ExecResult(0, "") }, editStyle = EditStyle.OLD_NEW_STRING, web = false, rules = { PermissionRules.load(it.hostWorkspace) }),
        deferred = devTools,
        onDemand = false,
    )

    @After fun tearDown() = kit.close()

    private suspend fun gate(mode: ProjectApprovalMode, name: String, vararg kv: Pair<String, Any?>): Pair<ToolAccess, GateResult> {
        val tool = registry[name]!!
        val call = kit.call(name, *kv)
        val access = tool.accessFor(call)
        return access to ToolGate(refuse, timeoutMs = 2_000).clearCall(mode, tool, call, { ApprovalAsk(kit.context.runId, kit.context.projectSlug, call, tool.preview(call, kit.context)) })
    }

    @Test fun everyDevToolIsRegisteredThroughH3sRegistry() {
        listOf("search_code", "find_symbol", "diagnostics", "browser", "github", "doctor", "device_app").forEach { assertTrue(it, registry[it] != null) }
    }

    @Test fun demanderAsksForEveryNonReadCallAndARefusalBlocksIt() = runBlocking {
        val nonRead = listOf(
            arrayOf<Pair<String, Any?>>("action" to "open", "url" to "http://localhost:5173") to "browser",
            arrayOf<Pair<String, Any?>>("action" to "open", "url" to "https://example.com/?q=1") to "browser",
            arrayOf<Pair<String, Any?>>("action" to "create_pr", "title" to "x") to "github",
            arrayOf<Pair<String, Any?>>("action" to "get_pr", "number" to 1) to "github",
            arrayOf<Pair<String, Any?>>("action" to "install") to "device_app",
            arrayOf<Pair<String, Any?>>("action" to "screenshot") to "device_app",
            arrayOf<Pair<String, Any?>>("compile" to true) to "diagnostics",
        )
        for ((args, name) in nonRead) {
            val before = asks.size
            val (access, r) = gate(ProjectApprovalMode.DEMANDER, name, *args)
            assertTrue("$name ${args.toList()} is $access", access != ToolAccess.READ)
            assertEquals("$name must ask", before + 1, asks.size)
            assertTrue(r is GateResult.Blocked)
        }
        assertTrue(page.actions.isEmpty())
    }

    @Test fun readCallsNeverAsk() = runBlocking {
        for ((name, args) in listOf(
            "search_code" to arrayOf<Pair<String, Any?>>("query" to "x"),
            "find_symbol" to arrayOf<Pair<String, Any?>>("name" to "x"),
            "diagnostics" to arrayOf<Pair<String, Any?>>(),
            "doctor" to arrayOf<Pair<String, Any?>>(),
            "browser" to arrayOf<Pair<String, Any?>>("action" to "screenshot"),
            "device_app" to arrayOf<Pair<String, Any?>>("action" to "list"),
        )) {
            val (access, r) = gate(ProjectApprovalMode.DEMANDER, name, *args)
            assertEquals(name, ToolAccess.READ, access)
            assertEquals(name, GateResult.Cleared(asked = false, source = null), r)
        }
        assertTrue(asks.isEmpty())
    }

    @Test fun networkAsksEvenInAutoAndPlanRefusesExec() = runBlocking {
        val (_, gh) = gate(ProjectApprovalMode.AUTO, "github", "action" to "get_issue", "number" to 3)
        assertTrue(gh is GateResult.Blocked)
        assertEquals(1, asks.size)
        val (_, ext) = gate(ProjectApprovalMode.AUTO, "browser", "action" to "open", "url" to "https://example.com/?q=1")
        assertTrue(ext is GateResult.Blocked)
        assertEquals(2, asks.size)
        val (_, plan) = gate(ProjectApprovalMode.PLAN, "device_app", "action" to "install")
        assertEquals(GateResult.Blocked(RefusalReason.PLAN_MODE, ""), plan)
        assertEquals(2, asks.size)
    }

    @Test fun onlyThePersonsYesClearsANetworkCall() = runBlocking {
        val yes = ApprovalPort { ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }
        val tool = registry["github"]!!
        val call = kit.call("github", "action" to "get_pr", "number" to 1)
        val r = ToolGate(yes).clearCall(ProjectApprovalMode.DEMANDER, tool, call, { ApprovalAsk("r", "p", call, tool.preview(call, kit.context)) })
        assertEquals(GateResult.Cleared(asked = true, source = AllowSource.CARD_TAP), r)
        val silent = ApprovalPort { kotlinx.coroutines.delay(10_000); ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }
        val t = ToolGate(silent, timeoutMs = 100).clearCall(ProjectApprovalMode.DEMANDER, tool, call, { ApprovalAsk("r", "p", call, tool.preview(call, kit.context)) })
        assertEquals(GateResult.Blocked(RefusalReason.TIMEOUT, ""), t)
    }
}
