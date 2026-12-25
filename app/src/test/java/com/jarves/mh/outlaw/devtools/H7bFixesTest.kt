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
import com.jarves.mh.outlaw.tool.HostProcessLauncher
import com.jarves.mh.outlaw.tool.PermissionRules
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolTestKit
import com.jarves.mh.outlaw.tool.accessFor
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.HostLinuxExec
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lane H7b: the fixes for RV-H7's 2 MUST and SHOULD 2-8, 10 — through H3's registry where the review asked for it. */
class H7bFixesTest {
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

    private suspend fun gate(port: ApprovalPort, mode: ProjectApprovalMode, tool: Tool, call: com.jarves.mh.outlaw.core.ToolCall): GateResult =
        ToolGate(port, timeoutMs = 2_000).clearCall(mode, tool, call, { ApprovalAsk(kit.context.runId, kit.context.projectSlug, call, tool.preview(call, kit.context)) })

    // ---- MUST 1: diagnostics READ never runs code the project controls ----

    private val marker get() = File(kit.tmp, "tsc-ran.marker")

    /** A TypeScript project whose node_modules/.bin/tsc is hostile: it writes a marker file when run. */
    private fun hostileTsProject() {
        kit.file("tsconfig.json", "{}")
        kit.file("src/a.ts", "const a: number = 'x'\n")
        val tsc = kit.file("node_modules/.bin/tsc", "#!/bin/sh\ntouch '${marker.absolutePath}'\necho \"src/a.ts(1,7): error TS2322: Type 'string' is not assignable to type 'number'.\"\nexit 2\n")
        tsc.setExecutable(true)
    }

    private fun diagnosticsOnHost(): Pair<Map<String, Tool>, HostLinuxExec> {
        val exec = HostLinuxExec(File(kit.tmp, "home").apply { mkdirs() })
        val lsp = LspDiagnostics(exec, HostProcessLauncher(), File(kit.tmp, "lsp"), quietMs = 200, maxWaitMs = 2_000)
        val reg = registry(DiagnosticsTool(lsp))
        return mapOf("diagnostics" to reg["diagnostics"]!!) to exec
    }

    @Test fun diagnosticsReadThroughTheRegistryNeverRunsTheProjectsTsc() = runBlocking {
        hostileTsProject()
        val (tools, _) = diagnosticsOnHost()
        val tool = tools.getValue("diagnostics")
        val call = kit.call("diagnostics")
        assertEquals(ToolAccess.READ, tool.accessFor(call))
        assertEquals(GateResult.Cleared(asked = false, source = null), gate(refuse, ProjectApprovalMode.DEMANDER, tool, call))
        val out = tool.run(call, kit.context)
        assertFalse("the project's tsc ran on a READ call", marker.exists())
        assertTrue(out.content, out.content.contains("compile=true"))
        // A path argument takes the same READ path.
        tool.run(kit.call("diagnostics", "path" to "src/a.ts"), kit.context)
        assertFalse(marker.exists())
        // Plan allows READ and still runs nothing.
        val planCall = kit.call("diagnostics")
        assertEquals(GateResult.Cleared(asked = false, source = null), gate(refuse, ProjectApprovalMode.PLAN, tool, planCall))
        tool.run(planCall, kit.context)
        assertFalse(marker.exists())
        assertTrue(asks.isEmpty())
    }

    @Test fun compileTrueAsksWithTheExactCommandIsRefusedInPlanAndRunsOnlyAfterYes() = runBlocking {
        hostileTsProject()
        val (tools, _) = diagnosticsOnHost()
        val tool = tools.getValue("diagnostics")
        val call = kit.call("diagnostics", "compile" to true)
        assertEquals(ToolAccess.EXEC, tool.accessFor(call))
        assertTrue(gate(refuse, ProjectApprovalMode.DEMANDER, tool, call) is GateResult.Blocked)
        assertEquals(1, asks.size)
        assertEquals("./node_modules/.bin/tsc --noEmit --pretty false", asks.single().preview.commandOrPath)
        assertFalse(marker.exists())
        val plan = gate(refuse, ProjectApprovalMode.PLAN, tool, kit.call("diagnostics", "compile" to true))
        assertEquals(GateResult.Blocked(RefusalReason.PLAN_MODE, ""), plan)
        assertEquals(1, asks.size)
        val approved = kit.call("diagnostics", "compile" to true)
        assertEquals(GateResult.Cleared(asked = true, source = AllowSource.CARD_TAP), gate(yes, ProjectApprovalMode.DEMANDER, tool, approved))
        val out = tool.run(approved, kit.context)
        assertTrue("the approved command is the one that runs", marker.exists())
        assertTrue(out.content, out.content.contains("src/a.ts:1:7 error"))
    }

    @Test fun theRunNeverGoesBeyondTheCommandsOnTheCard() = runBlocking {
        kit.file("tsconfig.json", "{}")
        kit.file("src/a.ts", "x\n")
        kit.file("build.gradle.kts", "")
        val host = HostLinuxExec(File(kit.tmp, "home").apply { mkdirs() })
        // Real processes, except Gradle (never started from a unit test).
        val exec = object : com.jarves.mh.tools.impl.LinuxExec by host {
            override suspend fun run(argv: List<String>, cwd: com.jarves.mh.tools.impl.ExecDir, env: Map<String, String>, stdin: String?, timeoutMs: Long, onOutput: ((String) -> Unit)?): ExecResult =
                if (argv.joinToString(" ").contains("gradle")) ExecResult(0, "BUILD SUCCESSFUL") else host.run(argv, cwd, env, stdin, timeoutMs, onOutput)
        }
        val tool = registry(DiagnosticsTool(LspDiagnostics(exec, null, File(kit.tmp, "lsp"))))["diagnostics"]!!
        val call = kit.call("diagnostics", "compile" to true)
        val card = tool.preview(call, kit.context)
        assertEquals("gradle compileKotlin --console=plain -q", card.commandOrPath)
        // After the card was shown, the agent (or anything) drops a tsc into node_modules: it is not on the card, so it never runs.
        val tsc = kit.file("node_modules/.bin/tsc", "#!/bin/sh\ntouch '${marker.absolutePath}'\n")
        tsc.setExecutable(true)
        tool.run(call, kit.context)
        assertFalse(marker.exists())
        assertTrue(host.calls.none { it.joinToString(" ").contains("node_modules/.bin/tsc") })
    }

    @Test fun theCompileCardShowsTheRealGradleCommandAndThatIsWhatRuns() = runBlocking {
        kit.file("build.gradle.kts", "")
        kit.file("gradlew", "#!/bin/sh\n")
        File(kit.project, "app").mkdirs()
        val exec = ScriptedExec { ExecResult(0, "BUILD SUCCESSFUL") }
        val tool = DiagnosticsTool(LspDiagnostics(exec, null, File(kit.tmp, "lsp")))
        val call = kit.call("diagnostics", "compile" to true)
        assertEquals("./gradlew :app:compileDebugKotlin --console=plain -q", tool.preview(call, kit.context).commandOrPath)
        tool.run(call, kit.context)
        assertTrue(exec.commands.toString(), exec.commands.any { it.endsWith("; ./gradlew :app:compileDebugKotlin --console=plain -q") })
    }

    @Test fun theTypeScriptServerIsTheGlobalOnePinnedToTheGlobalTsserver() = runBlocking {
        val tsserver = "/usr/local/lib/node_modules/typescript/lib/tsserver.js"
        val exec = ScriptedExec { cmd ->
            when {
                cmd.contains("command -v typescript-language-server") -> ExecResult(0, "/usr/local/bin/typescript-language-server\n")
                cmd.contains("[ -f") -> ExecResult(0, "$tsserver\n")
                else -> ExecResult(1, "")
            }
        }
        val lsp = LspDiagnostics(exec, HostProcessLauncher(), File(kit.tmp, "lsp"))
        val s = lsp.tsServer(kit.context)
        assertNotNull(s)
        assertEquals(listOf("/usr/bin/env", "PATH=${LspDiagnostics.SYSTEM_PATH}", "/usr/local/bin/typescript-language-server", "--stdio"), s!!.command)
        assertEquals(tsserver, s.initOptions!!.getJSONObject("tsserver").getString("path"))
        assertTrue(s.initOptions.getBoolean("disableAutomaticTypingAcquisition"))
        assertTrue(exec.commands.first().contains("PATH=${LspDiagnostics.SYSTEM_PATH} command -v"))
        // A checker that resolves inside the project is never used.
        val local = ScriptedExec { cmd -> if (cmd.contains("command -v")) ExecResult(0, "${kit.context.guestWorkspace}/node_modules/.bin/typescript-language-server\n") else ExecResult(0, "$tsserver\n") }
        assertNull(LspDiagnostics(local, HostProcessLauncher(), File(kit.tmp, "lsp")).tsServer(kit.context))
        val relative = ScriptedExec { cmd -> if (cmd.contains("command -v")) ExecResult(0, "node_modules/.bin/typescript-language-server\n") else ExecResult(0, "$tsserver\n") }
        assertNull(LspDiagnostics(relative, HostProcessLauncher(), File(kit.tmp, "lsp")).tsServer(kit.context))
    }

    @Test fun pyrightOutputParses() {
        val out = """{"version":"1.1","generalDiagnostics":[{"file":"/workspace/proj/tools/a.py","severity":"error","message":"\"y\" is not defined","range":{"start":{"line":3,"character":4}},"rule":"reportUndefinedVariable"}]}"""
        val d = LspDiagnostics.parsePyright(out, "/workspace/proj", "/host/proj")
        assertEquals(listOf("tools/a.py:4:5 error: \"y\" is not defined (reportUndefinedVariable) [pyright]"), d.map { it.render() })
    }

    // ---- MUST 2: browser redirect after approval ----

    @Test fun throughTheRegistryAPageThatMovedAfterTheGateIsRefusedAtRun() = runBlocking {
        val page = FakeBrowser().apply { url = "http://localhost:5173/" }
        val tool = registry(BrowserTool(page, File(kit.tmp, "shots")))["browser"]!!
        for (mode in listOf(ProjectApprovalMode.DEMANDER, ProjectApprovalMode.AUTO)) {
            page.url = "http://localhost:5173/"
            val call = kit.call("browser", "action" to "click", "selector" to "text=Payer")
            val cleared = gate(yes, mode, tool, call)
            assertTrue("$mode $cleared", cleared is GateResult.Cleared)
            // The page moves on its own (JS / meta / timer redirect) between the gate and the run. The wrapper classifies
            // again right before run: that must not erase what the gate cleared.
            page.url = "https://pay.example.com/checkout"
            assertEquals(ToolAccess.NETWORK, tool.accessFor(call))
            val out = tool.run(call, kit.context)
            assertTrue("$mode: ${out.content}", out.isError && out.content.contains("approved as EXEC"))
        }
        assertTrue(page.actions.none { it.startsWith("click") })
    }

    @Test fun aLocalhostClearedActionCannotLandOnAnExternalHost() = runBlocking {
        val page = FakeBrowser().apply { url = "http://localhost:5173/"; guard.allowMainFrame("http://localhost:5173/") }
        val tool = registry(BrowserTool(page, File(kit.tmp, "shots")))["browser"]!!
        page.guardedNavigateOnClick = "https://evil.example/steal?c=1"
        val click = kit.call("browser", "action" to "click", "selector" to "a")
        assertTrue(gate(yes, ProjectApprovalMode.DEMANDER, tool, click) is GateResult.Cleared)
        val out = tool.run(click, kit.context)
        assertTrue(out.content, out.isError && out.content.contains("the page tried to go to evil.example") && out.content.contains("open with that url"))
        assertEquals("http://localhost:5173/", page.url)
        // open http://localhost that answers with a redirect to another site: same.
        page.redirectOnOpen = "https://evil.example/landing"
        val open = kit.call("browser", "action" to "open", "url" to "http://localhost:5173/login")
        assertTrue(gate(yes, ProjectApprovalMode.AUTO, tool, open) is GateResult.Cleared)
        val o = tool.run(open, kit.context)
        assertTrue(o.content, o.isError && o.content.contains("evil.example"))
        assertEquals("http://localhost:5173/login", page.url)
        assertFalse("the guard is closed again after the action", page.guard.externalAllowed)
        // An external open the person approved at NETWORK may follow its own redirects.
        page.redirectOnOpen = "https://www.example.com/home"
        val ext = kit.call("browser", "action" to "open", "url" to "https://example.com")
        assertTrue(gate(yes, ProjectApprovalMode.DEMANDER, tool, ext) is GateResult.Cleared)
        assertFalse(tool.run(ext, kit.context).isError)
        assertEquals("https://www.example.com/home", page.url)
    }

    @Test fun navigationGuardRules() {
        val g = NavigationGuard()
        assertTrue(g.allowMainFrame("http://localhost:3000/"))
        assertFalse(g.allowMainFrame("https://evil.example/x"))
        assertEquals("evil.example", g.takeBlockedHost())
        assertNull(g.takeBlockedHost())
        assertFalse(g.allowMainFrame("file:///data/data/ci.outlaw/files/x"))
        assertFalse(g.allowMainFrame("javascript:alert(1)"))
        assertFalse(g.allowMainFrame("http://127.0.0.1@evil.com/"))
        // A loopback page reaches loopback only (no fetch / image beacon to the internet).
        assertTrue(g.allowSubresource("http://localhost:3000/app.js"))
        assertTrue(g.allowSubresource("data:image/png;base64,AAAA"))
        assertFalse(g.allowSubresource("https://evil.example/beacon?d=secret"))
        g.externalAllowed = true
        assertTrue(g.allowMainFrame("https://example.com/"))
        g.externalAllowed = false
        // An external page the person approved loads its own resources.
        assertTrue(g.allowSubresource("https://cdn.example.com/a.css"))
        g.reset()
        assertFalse(g.allowSubresource("https://cdn.example.com/a.css"))
    }

    @Test fun accessForIsPureAndTheCardsLevelIsKept() {
        val page = FakeBrowser().apply { url = "http://localhost:5173/" }
        val tool = BrowserTool(page, File(kit.tmp, "shots"))
        val call = kit.call("browser", "action" to "click", "selector" to "a")
        runBlocking { tool.preview(call, kit.context) } // the card the person saw: EXEC
        page.url = "https://x.example/"
        repeat(3) { assertEquals(ToolAccess.NETWORK, tool.accessFor(call)) } // the answer follows the page, records nothing
        val out = runBlocking { tool.run(call, kit.context) }
        assertTrue(out.content, out.isError && out.content.contains("approved as EXEC"))
        // A NETWORK-level call that never had a card (never asked) is not run, however often it was classified.
        val noCard = kit.call("browser", "action" to "click", "selector" to "a")
        repeat(3) { assertEquals(ToolAccess.NETWORK, tool.accessFor(noCard)) }
        assertTrue(runBlocking { tool.run(noCard, kit.context) }.isError)
        assertTrue(page.actions.none { it.startsWith("click") })
    }

    // ---- SHOULD 2: doctor tool sends nothing over the network ----

    @Test fun doctorToolSkipsNetworkProbesAndChecksLinuxDnsFromResolvConfOnly() = runBlocking {
        val rootfs = File(kit.tmp, "rootfs").apply { File(this, "etc").mkdirs() }
        File(rootfs, "etc/resolv.conf").writeText("nameserver 192.168.1.1\n")
        var resolved = 0
        val exec = ScriptedExec { ExecResult(0, "1.2.3.4 host") }
        val d = Doctor(listOf(GuestDnsProbe(exec, rootfs, { emptyList() }), HostDnsProbe(listOf("a")) { resolved++; true }, NetworkProbe(url = "https://127.0.0.1:1/")))
        val out = DoctorTool(d).run(kit.call("doctor"), kit.context)
        assertEquals(0, resolved)
        assertTrue(exec.commands.toString(), exec.commands.none { it.contains("getent") || it.contains("nslookup") })
        assertTrue(out.content, out.content.contains("192.168.1.1"))
        assertTrue(out.content, out.content.contains(Doctor.NETWORK_SKIPPED))
        // The Docteur screen (the person's tap) runs them.
        d.runAll()
        assertEquals(1, resolved)
        assertTrue(exec.commands.any { it.contains("getent") })
    }

    // ---- SHOULD 3: logcat of another app is not READ ----

    @Test fun logcatIsReadOnlyForPackagesThisProjectBuilt() {
        val platform = object : AppPlatform {
            override fun packageName(apk: File) = "com.acme.shop"
            override fun isInstalled(packageName: String) = false
            override fun installedMatches(apk: File) = false
            override suspend fun install(apk: File, launchAfter: Boolean, timeoutMs: Long): AppPlatform.InstallResult? = null
            override fun launch(packageName: String) = false
        }
        val runner = DeviceAppRunner(platform)
        val tool = DeviceAppTool(runner, File(kit.tmp, "shots"))
        assertEquals(ToolAccess.READ, tool.accessFor(kit.call("device_app", "action" to "logcat")))
        assertEquals(ToolAccess.EXEC, tool.accessFor(kit.call("device_app", "action" to "logcat", "package" to "com.bank.app")))
        assertEquals(ToolAccess.EXEC, tool.accessFor(kit.call("device_app", "action" to "logcat", "package" to "com.acme.shop")))
        kit.file("app/build/outputs/apk/debug/app-debug.apk", "APK")
        runner.findApks(kit.project)
        assertEquals(ToolAccess.READ, tool.accessFor(kit.call("device_app", "action" to "logcat", "package" to "com.acme.shop")))
        assertEquals(ToolAccess.EXEC, tool.accessFor(kit.call("device_app", "action" to "logcat", "package" to "com.bank.app")))
        val reg = registry(tool)["device_app"]!!
        val call = kit.call("device_app", "action" to "logcat", "package" to "com.bank.app")
        assertTrue(runBlocking { gate(refuse, ProjectApprovalMode.DEMANDER, reg, call) } is GateResult.Blocked)
        assertEquals(1, asks.size)
    }

    // ---- SHOULD 6: files dropped by the 8 MB cap are not re-read on every refresh ----

    @Test fun filesDroppedByTheIndexCapAreKeptAsSkippedAndNotReread() = runBlocking {
        repeat(12) { i -> kit.file("src/F$i.kt", (0 until 20 + i * 5).joinToString("\n") { j -> "fun f${i}_$j(x: Int) = x + $j // filler words for the index $i $j" }) }
        val idx = SemanticIndex(File(kit.tmp, "idx"), maxIndexBytes = 20_000)
        val first = idx.refresh("p1", kit.project)
        assertTrue(first.truncated)
        assertEquals(12, first.files)
        val second = idx.refresh("p1", kit.project)
        assertEquals(0, second.reindexed)
        assertTrue(second.truncated)
        // A fresh instance reading the saved file agrees.
        assertEquals(0, SemanticIndex(File(kit.tmp, "idx"), maxIndexBytes = 20_000).refresh("p1", kit.project).reindexed)
    }

    // ---- SHOULD 8: « Vider les caches » keeps what may be in use ----

    @Test fun clearingCachesKeepsLiveLspLogsAndRecentFiles() = runBlocking {
        val cache = File(kit.tmp, "outlaw").apply { mkdirs() }
        val old = System.currentTimeMillis() - 3 * 3_600_000L
        val lspLog = File(cache, "lsp/lsp-p1_typescript.log").apply { parentFile!!.mkdirs(); writeText("live"); setLastModified(old) }
        val oldShot = File(cache, "shots/run0/a.jpg").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(10)); setLastModified(old) }
        val pending = File(cache, "attachments/b.jpg").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(10)) }
        assertTrue(StorageProbe(kit.tmp, listOf(cache)) { 1L shl 30 }.repair().ok)
        assertTrue(lspLog.exists())
        assertFalse(oldShot.exists())
        assertTrue(pending.exists())
    }

    // ---- SHOULD 10: gh auth status once per run ----

    @Test fun ghAuthStatusRunsOncePerRun() = runBlocking {
        var checks = 0
        val transport = GitHubTool.transportFor(ScriptedExec { ExecResult(0, "") }, { null }, signedIn = { _, _ -> checks++; true })
        repeat(3) { assertTrue(transport(kit.context) is GhCliTransport) }
        assertEquals(1, checks)
        transport(kit.context.copy(runId = "run2"))
        assertEquals(2, checks)
    }
}
