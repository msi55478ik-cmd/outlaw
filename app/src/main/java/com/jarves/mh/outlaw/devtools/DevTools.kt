package com.jarves.mh.outlaw.devtools

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import com.jarves.mh.data.ApiKeyVault
import com.jarves.mh.outlaw.tool.ProcessLauncher
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File

/**
 * Lane H7's dev tools, built once per app process (language servers and the index outlive one run) and handed to
 * `DefaultTools.registry(config, deferred = devTools.tools())` by the native run factory: they are then offered through
 * `tool_search` and every call goes through the same RuleGuardedTool → ToolGate → « Demander » broker path as H3's tools.
 *
 * Access per tool: search_code, find_symbol, doctor = READ; diagnostics = READ (EXEC with compile=true); browser =
 * EXEC on localhost / NETWORK elsewhere / READ for screenshot·console·page; github = NETWORK (asks in every mode);
 * device_app = EXEC for install·launch·screenshot, READ for list·status·logcat.
 *
 * The UI lanes call the same objects: [doctor] (Docteur screen + « Réparer »), [bugReporter] (one-tap report),
 * [attachments] (« Montre le bug » in the composer), [deviceRunner], [PreviewBrowserHost] (Aperçu registration).
 */
class DevTools(
    context: Context,
    private val exec: LinuxExec,
    launcher: ProcessLauncher?,
    /** The « Clés & moteurs » GitHub row (ApiKeyVault provider id "github"). */
    private val githubToken: suspend () -> String? = { runCatching { ApiKeyVault(context.applicationContext).get(GITHUB_KEY_ID) }.getOrNull() },
) {
    private val app = context.applicationContext
    private val shots = File(app.cacheDir, "outlaw/shots")

    val index = SemanticIndex(File(app.filesDir, "outlaw/index"))
    val lsp = LspDiagnostics(exec, launcher, File(app.cacheDir, "outlaw/lsp"))
    /** Cheap to build: the offscreen WebView is only created by the first `open` of an external or unshown page. */
    val browser = WebViewBrowserDriver(app).also { b ->
        // 0.2.0 U1: the native sign-in sheet fills the agent's page directly (the password never goes through the agent).
        // Gauntlet R1: only on the saved site's own https page (checked here and again inside the page).
        com.jarves.mh.outlaw.vault.LoginBridge.fill = { site, user, pass ->
            try {
                com.jarves.mh.outlaw.vault.LoginBridge.siteMatches(b.currentUrl(), site) &&
                    b.runPrivate(com.jarves.mh.outlaw.vault.LoginBridge.fillScript(site, user, pass)) == "ok"
            } finally { pass.fill('\u0000') }
        }
    }
    val deviceRunner = DeviceAppRunner(AndroidAppPlatform(app), AdbBridge(exec))
    val doctor: Doctor = Doctor.standard(app, exec, File(app.filesDir, "runtime/ubuntu"), extra = listOf(lspProbe()), onRelease = ::release)
    val bugReporter = BugReporter(app)
    val attachments = BugAttachments(File(app.cacheDir, "outlaw/attachments"))

    /** The tools for one run (new instances are cheap; the heavy state lives in the fields above). */
    fun tools(): List<Tool> = listOf(
        SearchCodeTool(index),
        FindSymbolTool(index),
        DiagnosticsTool(lsp),
        BrowserTool(browser, shots, isConnected = { id -> runCatching { com.jarves.mh.outlaw.connect.ConnectorEnv.forApp(app).store.status(id).connected }.getOrDefault(false) }),
        GitHubTool(GitHubTool.transportFor(exec, githubToken)),
        DoctorTool(doctor),
        DeviceAppTool(deviceRunner, shots),
    )

    /** 0.2.5: the browser alone, for the app's MCP bridge (Claude Code, agy, the ACP engines get it too). */
    // One instance for the bridge: what the person approved on a call's card (its ledger) is read by the same tool at run.
    private val bridgeBrowser: BrowserTool by lazy { BrowserTool(browser, shots, isConnected = { id -> runCatching { com.jarves.mh.outlaw.connect.ConnectorEnv.forApp(app).store.status(id).connected }.getOrDefault(false) }) }
    fun browserTool(): Tool = bridgeBrowser

    /** onTrimMemory / Docteur « Libérer »: index out of RAM, language servers stopped, offscreen WebView destroyed. */
    fun release() {
        index.trimMemory()
        lsp.trimMemory()
        browser.close()
    }

    /** Which language servers are installed in Linux (informational line in the Docteur). */
    private fun lspProbe() = CallbackProbe("lsp", "Serveurs de langage", checkFn = {
        if (!exec.available()) Doctor.Status.SKIPPED to "Linux pas installé"
        else {
            val r = exec.run(listOf("sh", "-c", "for b in typescript-language-server tsc pyright ruff; do command -v \$b >/dev/null 2>&1 && echo \$b; done"), exec.toolsDir(), timeoutMs = 8_000)
            val found = r.output.lines().map { it.trim() }.filter { it.isNotEmpty() }
            (if (found.isEmpty()) Doctor.Status.WARN else Doctor.Status.OK) to (if (found.isEmpty()) "aucun (Kotlin passe par la compilation)" else found.joinToString())
        }
    }, usesNetwork = false)

    private val trimCallbacks = object : ComponentCallbacks2 {
        @Suppress("DEPRECATION")
        override fun onTrimMemory(level: Int) {
            if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) release()
        }
        override fun onConfigurationChanged(newConfig: Configuration) {}
        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = release()
    }

    init {
        app.registerComponentCallbacks(trimCallbacks)
    }

    companion object {
        const val GITHUB_KEY_ID = "github"

        /**
         * 0.2.5 (ORDERS_025 item 3, « le navigateur partout »): the browser is offered up front to every native run — an
         * agent should not have to search for it — and the other dev tools stay behind `tool_search`.
         */
        fun frontAndDeferred(tools: List<Tool>): Pair<List<Tool>, List<Tool>> = tools.partition { it.spec.name == BrowserTool.NAME }

        @Volatile private var instance: DevTools? = null

        /** One per process: the native run factory calls this for every run. */
        fun forApp(context: Context, exec: LinuxExec, launcher: ProcessLauncher?): DevTools =
            instance ?: synchronized(this) { instance ?: DevTools(context, exec, launcher).also { instance = it } }
    }
}
