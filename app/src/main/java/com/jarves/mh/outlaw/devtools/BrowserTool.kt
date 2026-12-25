package com.jarves.mh.outlaw.devtools

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.webkit.ConsoleMessage
import android.os.Handler
import android.os.Looper
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.OutputClip
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.Args
import com.jarves.mh.outlaw.tool.fs.badArgs
import com.jarves.mh.outlaw.tool.fs.boolProp
import com.jarves.mh.outlaw.tool.fs.enumProp
import com.jarves.mh.outlaw.tool.fs.intProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.outlaw.tool.fs.toolError
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import java.net.URI
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** One console line (or uncaught error) of the page. */
data class ConsoleLine(val level: String, val message: String, val source: String = "", val line: Int = 0)

/** What the page looks like after an action, for the model: where it is, its title, its text and what can be clicked. */
data class PageState(val url: String, val title: String, val text: String, val controls: List<String>, val loaded: Boolean)

/**
 * The hands of [BrowserTool]. The phone implementation is [WebViewBrowserDriver] (the Aperçu WebView, or an offscreen
 * one); tests use a fake. Every method is safe to call from any thread.
 */
interface BrowserDriver {
    suspend fun open(url: String, timeoutMs: Long): PageState
    /** Clicks the first element matching [selector] (CSS, or `text=Envoyer` for a visible label). Returns what happened. */
    suspend fun click(selector: String, timeoutMs: Long): String
    suspend fun type(selector: String, text: String, submit: Boolean, timeoutMs: Long): String
    /** The visible viewport as JPEG of at most [maxBytes], written to [out]; false when nothing is shown. */
    suspend fun screenshot(out: File, maxBytes: Int): Boolean
    suspend fun consoleLogs(): List<ConsoleLine>
    suspend fun state(): PageState?
    /** Design mode (HARNESS_ALL 58): the element under a selector or a point (fractions of the viewport), as JSON. */
    suspend fun inspect(selector: String?, xFrac: Double?, yFrac: Double?): String
    /** 0.2.0 U1: runs [script] (the login filler) on the open page; its result, or null. Never logged. */
    suspend fun runPrivate(script: String): String? = null
    /** 0.2.0 P6: the open page, top to bottom, as a PDF in [out] (at most [maxPages] pages); the pages written, 0 = none. */
    suspend fun savePdf(out: File, maxPages: Int): Int = 0
    fun currentUrl(): String?
    fun close()

    /** The page's address right now, read live (on the main thread for a WebView); also refreshes [currentUrl]. */
    suspend fun liveUrl(): String? = currentUrl()

    /**
     * Whether the action now running was cleared at NETWORK and may take the page to a non-loopback site. The tool sets
     * it before each navigating action and resets it to false after; with false, a top-level navigation or redirect to
     * another site is refused by the driver. [site] (RV-H7b SHOULD 5) pins it to the approved site
     * ([NavigationGuard.siteOf]: the host's registrable part, so www./login. variants pass); null = any site.
     */
    fun allowExternalNavigation(allowed: Boolean, site: String? = null) {}

    /** The host of the last top-level navigation the driver refused, cleared on read; null when none. */
    fun takeBlockedHost(): String? = null
}

/**
 * The offscreen WebView's navigation policy (also used by tests without a WebView). A top-level navigation or redirect
 * to an http(s) host that is not loopback is refused unless the running action was cleared at NETWORK
 * ([externalAllowed]), and then only to the approved site ([externalSite], when set); `file:`, `content:`,
 * `javascript:`, `intent:` … main frames are always refused. While the page is a loopback page, its subresources may
 * only reach loopback (like the Aperçu), so a localhost-cleared page cannot send anything to the internet; an external
 * page the person approved loads its own subresources but can never reach loopback (RV-H7b SHOULD 2: no requests from
 * a web site to the dev server, ADB or the Linux services on 127.0.0.1).
 * Not seen here (shouldInterceptRequest does not see them): WebSocket and WebRTC connections. A localhost page could
 * open `wss://` to the internet; that page is the dev server's own code, which already runs at EXEC with network
 * access in the Linux, so this is not a new channel (RV-H7b SHOULD 3, deferred).
 */
class NavigationGuard {
    @Volatile var externalAllowed: Boolean = false
    /** The site an allowed external navigation may reach ([siteOf] form); null = any (only when set without one). */
    @Volatile var externalSite: String? = null
    @Volatile var mainFrameUrl: String? = null
        private set
    private val blocked = java.util.concurrent.atomic.AtomicReference<String?>(null)

    /** Main-frame navigation (link, form POST, redirect, JS location change). False = refused (host recorded). */
    fun allowMainFrame(url: String): Boolean {
        val scheme = runCatching { URI(url).scheme?.lowercase() }.getOrNull()
        val ok = when {
            url == "about:blank" -> true
            scheme != "http" && scheme != "https" -> false
            BrowserTool.isLoopback(url) -> true
            else -> externalAllowed && externalSite.let { it == null || siteOf(hostOf(url)) == it }
        }
        if (ok) mainFrameUrl = url else blocked.set(hostOf(url))
        return ok
    }

    /** A subresource (script, image, fetch, XHR …): free on an approved external page, loopback-only on a loopback page. */
    fun allowSubresource(url: String): Boolean {
        val scheme = runCatching { URI(url).scheme?.lowercase() }.getOrNull()
        if (scheme == "data" || scheme == "blob") return true
        if (scheme != "http" && scheme != "https") return false
        val main = mainFrameUrl ?: return false
        val mainIsExternal = BrowserTool.externalHost(main) != null
        return if (BrowserTool.isLoopback(url)) !mainIsExternal && BrowserTool.isLoopback(main) else mainIsExternal
    }

    fun takeBlockedHost(): String? = blocked.getAndSet(null)

    /** The page was closed / reset. */
    fun reset() { mainFrameUrl = null; externalAllowed = false; externalSite = null; blocked.set(null) }

    /** Opens (or closes, with false) external navigation for one action, pinned to [site] when given. */
    fun allow(allowed: Boolean, site: String?) {
        externalSite = if (allowed) site else null
        externalAllowed = allowed
    }

    companion object {
        fun hostOf(url: String): String = runCatching { URI(url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: url.take(80)

        /**
         * The registrable part of [host], approximated without a public-suffix list: the last two labels, or three when
         * the second-to-last is a short second-level label under a two-letter country code (`shop.co.uk` → `shop.co.uk`,
         * `www.example.com` → `example.com`). An IP address is itself.
         */
        fun siteOf(host: String): String {
            val h = host.lowercase().trimEnd('.').removePrefix("[").removeSuffix("]")
            if (h.isEmpty() || h.all { it.isDigit() || it == '.' } || ':' in h) return h
            val labels = h.split('.')
            if (labels.size <= 2) return h
            val tld = labels.last()
            val second = labels[labels.size - 2]
            val n = if (tld.length == 2 && second.length <= 3 && second in SECOND_LEVEL) 3 else 2
            return labels.takeLast(n).joinToString(".")
        }

        private val SECOND_LEVEL = setOf("co", "com", "net", "org", "gov", "edu", "ac", "or", "ne", "go", "gouv")
    }
}

/** The offscreen driver's WebViewClient: [NavigationGuard] on every main-frame and subresource request. */
class GuardedWebViewClient(private val guard: NavigationGuard, private val onUrl: (String) -> Unit = {}) : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val r = request ?: return true
        if (!r.isForMainFrame) return false
        return !guard.allowMainFrame(r.url.toString())
    }

    /** Also sees POSTs and server redirects, which shouldOverrideUrlLoading does not; a refusal answers 403 and sends nothing. */
    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
        val r = request ?: return blocked()
        val url = r.url.toString()
        val ok = if (r.isForMainFrame) guard.allowMainFrame(url) else guard.allowSubresource(url)
        return if (ok) null else blocked()
    }

    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
        url?.let(onUrl)
    }

    private fun blocked() = WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
}

/**
 * browser (FINAL_SCOPE 30): open the app being built in a real WebView, click, type, take a screenshot (JPEG ≤ 80 kB,
 * sent back to the model as an image) and read the console. Access is per call ([CallAccess], « Règle de deux »):
 * a localhost / 127.0.0.1 page is EXEC (asks in « Demander »), any other site is NETWORK (asks in every mode);
 * screenshot, console_logs and page are READ. If a click moved the page to another site between the approval and the
 * run, the call is refused and must be asked again at its new level. `file:`, `content:` and `javascript:` are refused.
 */
class BrowserTool(
    private val driver: BrowserDriver,
    /** Where screenshots go (app cache), one folder per run. */
    private val shotsDir: File,
    private val maxShotBytes: Int = MAX_SHOT_BYTES,
    private val timeoutMs: Long = 20_000,
    /** 0.2.0 V2: whether a connector is connected (null = no hints: the page gets no connector suggestion). */
    private val isConnected: ((com.jarves.mh.outlaw.connect.ConnectorId) -> Boolean)? = null,
) : Tool, CallAccess {
    override val spec = ToolSpec(
        NAME,
        "Drive a real browser on the phone to test the app being built: open (url), click (selector), type (selector, " +
            "text, submit), screenshot (you get the image), console_logs, page (text + clickable controls), inspect (an " +
            "element's HTML and styles), pdf (saves the open page as a PDF in the project's pdf/ folder). Selectors are CSS, or text=Label for a visible label. Use http://localhost:PORT for a dev server.",
        objectSchema(
            listOf(
                "action" to enumProp("What to do", ACTIONS),
                "url" to stringProp("open: the address (http://localhost:5173/ …)"),
                "selector" to stringProp("click / type / inspect: CSS selector or text=Label"),
                "text" to stringProp("type: the text to enter"),
                "submit" to boolProp("type: press Enter / submit the form after typing"),
                "x" to intProp("inspect: horizontal position in % of the viewport (0-100), instead of selector"),
                "y" to intProp("inspect: vertical position in % of the viewport (0-100)"),
            ),
            listOf("action"),
        ),
        ToolAccess.NETWORK,
    )

    /**
     * The level shown on each call's approval card, recorded at [preview] and taken by [run] (RV-H7b MUST 1): keyed by
     * run + call id + arguments, merged to the LOWER level when recorded twice, expired after a card's longest wait,
     * bounded (see [CallLedger]). A call that got no card was cleared without asking, which ToolPolicy only does for
     * READ or EXEC (NETWORK asks in every mode and its card has no « Toujours »), so run() takes EXEC for it. run()
     * also never goes above the level the call has NOW from the page's last known address: a stale NETWORK entry left
     * by a refused card cannot lift a later call that classifies lower (the page itself cannot leave loopback without
     * a NETWORK-cleared action, the guard sees to that).
     */
    private val cleared = CallLedger<ToolAccess>(merge = { old, new -> minOf(old, new) })

    /**
     * Pure (no side effect: RuleGuardedTool and the loop call it several times per call): the level from the
     * arguments and the page's last known address.
     */
    override fun accessFor(call: ToolCall): ToolAccess = accessNow(Args.parse(call.argumentsJson))

    private fun accessNow(args: Args?): ToolAccess = when (args?.str("action")) {
        "screenshot", "console_logs", "page" -> ToolAccess.READ
        "open" -> openAccess(args.str("url").orEmpty())
        else -> pageAccess(driver.currentUrl())
    }

    /** Same as [accessNow] but against the page's live address (a JS / meta / timer redirect is seen). */
    private suspend fun accessLive(args: Args): ToolAccess = when (args.str("action")) {
        "screenshot", "console_logs", "page" -> ToolAccess.READ
        "open" -> openAccess(args.str("url").orEmpty())
        else -> pageAccess(driver.liveUrl())
    }

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val a = Args.parse(call.argumentsJson)
        val action = a?.str("action").orEmpty()
        val access = accessNow(a) // the card shows the call's true level now; the ledger keeps the lower of the two
        cleared.record(context, call, access)
        val target = when (action) {
            "open" -> a?.str("url").orEmpty()
            "type" -> "${a?.str("selector").orEmpty()} ← « ${OutputClip.oneLine(a?.str("text").orEmpty(), 60)} »" + if (a?.bool("submit") == true) " ⏎" else ""
            else -> a?.str("selector") ?: driver.currentUrl().orEmpty()
        }
        val summary = when (action) {
            "open" -> if (access == ToolAccess.NETWORK) "Ouvrir un site externe dans le navigateur" else "Ouvrir l’app dans le navigateur"
            "click" -> "Cliquer dans la page"
            "type" -> "Écrire dans la page"
            else -> "Navigateur : $action"
        }
        return ApprovalPreview(
            kind = if (access == ToolAccess.NETWORK) ApprovalKind.NETWORK else ApprovalKind.COMMAND,
            summary = summary,
            commandOrPath = "browser $action $target" + (driver.currentUrl()?.takeIf { action != "open" }?.let { "\n(page: $it)" } ?: ""),
            canAlwaysAllow = access == ToolAccess.EXEC && action == "open",
        )
    }

    // 0.2.0 lot H: the live card in the thread shows what this browser does — a frame at most once a second.
    private val liveThrottle = FrameThrottle()
    private var liveFlip = false

    private suspend fun publishLive(action: String) {
        val kind = when (action) {
            "open" -> LiveComputer.Action.OPEN
            "click" -> LiveComputer.Action.CLICK
            "type" -> LiveComputer.Action.TYPE
            else -> LiveComputer.Action.READ
        }
        val frame = if (liveThrottle.tryAcquire()) {
            liveFlip = !liveFlip
            val out = File(File(shotsDir, "live").apply { mkdirs() }, if (liveFlip) "live-a.jpg" else "live-b.jpg")
            out.takeIf { driver.screenshot(it, LIVE_FRAME_BYTES) && it.isFile }
        } else null
        LiveComputer.browser(kind, driver.currentUrl(), frame)
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        // 0.2.0 H2: while the person has the hand (« Prendre la main »), the agent's next browser action waits.
        TakeOver.awaitAgentTurn()
        val out = runAction(call, context)
        try {
            publishLive(Args.parse(call.argumentsJson)?.str("action").orEmpty())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // the live card is a courtesy: a frame that cannot be taken never fails the action
        }
        return out
    }

    private suspend fun runAction(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", EXPECTED)
        val action = a.str("action")?.takeIf { it in ACTIONS } ?: return badArgs(NAME, "action must be one of ${ACTIONS.joinToString()}", EXPECTED)
        val carded = cleared.take(context, call) ?: if (action in READ_ACTIONS) ToolAccess.READ else ToolAccess.EXEC
        val gated = minOf(carded, accessNow(a))
        val now = accessLive(a)
        if (now.ordinal > gated.ordinal) {
            return toolError(NAME, "the page is now on ${driver.currentUrl()} (${now.name}); this call was approved as ${gated.name}. Call it again so the person can approve it")
        }
        if (action !in NAVIGATING) return act(action, a, context)
        driver.takeBlockedHost()
        // 0.2.5 (Guest « reads don't ask »): opening a page that carries no data in its address is a read — it may
        // leave the phone like an approved open, and only acting on the page (click, type) asks.
        val readOpen = action == "open" && gated == ToolAccess.READ
        val site = if (gated == ToolAccess.NETWORK || readOpen) approvedSite(action, a) else null
        driver.allowExternalNavigation(gated == ToolAccess.NETWORK || readOpen, site)
        val out = try { act(action, a, context) } finally { driver.allowExternalNavigation(false, null) }
        driver.takeBlockedHost()?.let { host ->
            return toolError(NAME, "the page tried to go to $host; that was blocked. Call open with that url so the person can approve it")
        }
        if (gated != ToolAccess.NETWORK && !readOpen) {
            externalHost(driver.liveUrl())?.let { host ->
                return toolError(NAME, "the page tried to go to $host; call open with that url so the person can approve it")
            }
        }
        return out
    }

    /**
     * The site a NETWORK-cleared navigating action may reach (RV-H7b SHOULD 5): the url's for open, else the page's the
     * card was about (the live page, which the run already checked is at most the cleared level).
     */
    private suspend fun approvedSite(action: String, a: Args): String? {
        val url = if (action == "open") a.str("url")?.trim()?.let { normalize(it) } else driver.liveUrl()
        return url?.let { externalHost(it) }?.let { NavigationGuard.siteOf(it) }
    }

    private suspend fun act(action: String, a: Args, context: ToolContext): ToolOutcome {
        return when (action) {
            "open" -> {
                val raw = a.str("url")?.trim()?.takeIf { it.isNotEmpty() } ?: return badArgs(NAME, "url is missing", EXPECTED)
                val url = normalize(raw) ?: return toolError(NAME, "only http(s) addresses can be opened (got \"${raw.take(80)}\")")
                val s = driver.open(url, timeoutMs)
                // 0.2.0 V2: a sign-in page of a service Outlaw connects → the agent is told to offer the connector.
                val hint = isConnected?.let { c -> com.jarves.mh.outlaw.connect.ConnectorHints.forPage(s.url.ifBlank { url }, c) }
                    ?.let { com.jarves.mh.outlaw.connect.ConnectorHints.hint(it) }.orEmpty()
                val login = if (s.controls.any { it.startsWith("input[password]") }) LOGIN_HINT.format(com.jarves.mh.outlaw.vault.SiteLoginStore.siteOf(s.url.ifBlank { url })) else ""
                ToolOutcome(render(s) + hint + login, "navigateur : ${s.title.ifBlank { url }.take(60)}", isError = !s.loaded)
            }
            "click" -> {
                val sel = a.str("selector")?.takeIf { it.isNotBlank() } ?: return badArgs(NAME, "selector is missing", """{"action":"click","selector":"text=Envoyer"}""")
                val r = driver.click(sel, timeoutMs)
                val s = driver.state()
                ToolOutcome(r + (s?.let { "\n\n" + render(it) } ?: ""), "clic : ${sel.take(60)}", isError = r.startsWith("error"))
            }
            "type" -> {
                val sel = a.str("selector")?.takeIf { it.isNotBlank() } ?: return badArgs(NAME, "selector is missing", """{"action":"type","selector":"#email","text":"a@b.c"}""")
                val text = a.str("text") ?: return badArgs(NAME, "text is missing", """{"action":"type","selector":"#email","text":"a@b.c"}""")
                val r = driver.type(sel, text, a.bool("submit") == true, timeoutMs)
                val s = driver.state()
                ToolOutcome(r + (s?.let { "\n\n" + render(it) } ?: ""), "saisie : ${sel.take(60)}", isError = r.startsWith("error"))
            }
            "screenshot" -> {
                val dir = File(shotsDir, safe(context.runId)).apply { mkdirs() }
                val out = File(dir, "shot-${System.currentTimeMillis()}.jpg")
                if (!driver.screenshot(out, maxShotBytes) || !out.isFile) return toolError(NAME, "nothing to capture: open a page first")
                ToolOutcome("screenshot of ${driver.currentUrl().orEmpty()} (${out.length() / 1024} kB) attached", "capture d’écran", imagePaths = listOf(out.absolutePath))
            }
            "pdf" -> {
                // 0.2.0 P6: « Enregistrer en PDF » — a new file in the project's pdf/ folder, the card in the thread opens it.
                val title = driver.state()?.title?.takeIf { it.isNotBlank() } ?: driver.currentUrl()?.let { com.jarves.mh.outlaw.tool.PermissionRules.hostOf(it) } ?: "page"
                val name = pdfName(title)
                val out = File(File(context.hostWorkspace, "pdf"), name)
                val pages = driver.savePdf(out, MAX_PDF_PAGES)
                if (pages <= 0 || !out.isFile) return toolError(NAME, "nothing to save: open a page first")
                val guest = context.guestWorkspace.trimEnd('/') + "/pdf/" + name
                ToolOutcome("saved $guest ($pages pages, ${out.length() / 1024} kB)", "PDF : $name", changedPaths = listOf("pdf/$name"))
            }
            "console_logs" -> {
                val logs = driver.consoleLogs()
                if (logs.isEmpty()) return ToolOutcome("console is empty", "console : vide")
                val errors = logs.count { it.level == "error" }
                ToolOutcome(
                    OutputClip.clip(logs.takeLast(200).joinToString("\n") { l -> "[${l.level}] ${l.message}" + if (l.source.isNotBlank()) " (${l.source.substringAfterLast('/')}:${l.line})" else "" }, 8_000),
                    "console : ${logs.size} lignes, $errors erreurs",
                )
            }
            "page" -> {
                val s = driver.state() ?: return toolError(NAME, "no page is open")
                ToolOutcome(render(s), "page : ${s.title.take(60)}")
            }
            "inspect" -> {
                val sel = a.str("selector")
                val x = a.int("x")
                val y = a.int("y")
                if (sel.isNullOrBlank() && (x == null || y == null)) return badArgs(NAME, "selector, or x and y, is needed", """{"action":"inspect","selector":"header h1"}""")
                val r = driver.inspect(sel, x?.div(100.0), y?.div(100.0))
                ToolOutcome(OutputClip.clip(r, 6_000), "inspecter : ${sel ?: "$x%,$y%"}", isError = r.startsWith("error"))
            }
            else -> badArgs(NAME, "unknown action", EXPECTED)
        }
    }

    companion object {
        const val NAME = "browser"
        const val MAX_SHOT_BYTES = 80 * 1024
        /** 0.2.0 lot H: the live card's frame (a thumbnail; small on purpose). */
        const val LIVE_FRAME_BYTES = 48 * 1024
        const val MAX_PDF_PAGES = 30

        /** 0.2.0 U1: a password field is on the page — the person signs in themselves, the agent never sees the password. */
        const val LOGIN_HINT = "\n[Outlaw] This page asks for a password. Never ask for it and never type one: write an ```outlaw-login``` block {\"site\":\"%s\",\"why\":\"…\"}; the person signs in from a native form and you are told when it is done."

        /** A file name for the page (letters, digits, dashes), never empty, never a path. */
        fun pdfName(title: String): String {
            val base = java.text.Normalizer.normalize(title, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
                .lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(48).trim('-')
            return (base.ifEmpty { "page" }) + ".pdf"
        }

        val ACTIONS = listOf("open", "click", "type", "screenshot", "console_logs", "page", "inspect", "pdf")
        private val READ_ACTIONS = setOf("screenshot", "console_logs", "page")
        /** Actions that can make the page navigate (inspect runs script, so it counts). */
        private val NAVIGATING = setOf("open", "click", "type", "inspect")
        private const val EXPECTED = """{"action": "open", "url": "http://localhost:5173/"}"""

        private val LOOPBACK = setOf("localhost", "127.0.0.1", "0.0.0.0", "::1", "[::1]")

        fun isLoopback(url: String): Boolean = runCatching {
            val u = URI(url)
            u.scheme?.lowercase() in setOf("http", "https") && (u.host?.lowercase()?.let { it in LOOPBACK || it.endsWith(".localhost") } == true)
        }.getOrDefault(false)

        /** The host when [url] is an http(s) page outside loopback; null for loopback, about:blank, null. */
        fun externalHost(url: String?): String? {
            if (url.isNullOrBlank()) return null
            val u = runCatching { URI(url) }.getOrNull() ?: return null
            if (u.scheme?.lowercase() !in setOf("http", "https")) return null
            return if (isLoopback(url)) null else u.host ?: url.take(80)
        }

        /** Level of an action on the page at [url]: an external http(s) page = NETWORK, else (localhost, none) EXEC. */
        fun pageAccess(url: String?): ToolAccess = if (externalHost(url) != null) ToolAccess.NETWORK else ToolAccess.EXEC

        /**
         * 0.2.5 (Guest, ORDERS_025 item 3 « reads don't ask »): `open` of an http(s) page whose address carries no data
         * (no query, no fragment, no user info) is a READ; one that carries data could hand something out and still asks
         * (NETWORK); localhost stays EXEC; anything that is not http(s) is NETWORK (and refused by [normalize]).
         */
        fun openAccess(url: String): ToolAccess {
            val n = normalize(url) ?: return ToolAccess.NETWORK
            if (isLoopback(n)) return ToolAccess.EXEC
            val u = runCatching { URI(n) }.getOrNull() ?: return ToolAccess.NETWORK
            return if (u.rawQuery.isNullOrEmpty() && u.rawFragment.isNullOrEmpty() && u.rawUserInfo.isNullOrEmpty()) ToolAccess.READ else ToolAccess.NETWORK
        }

        /** The browser under any engine's name: `browser`, Claude's `mcp__outlaw__browser`, `outlaw.browser`, `outlaw_browser`. */
        fun isBrowser(tool: String?): Boolean {
            val t = tool?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
            if (t == NAME) return true
            val bare = t.removePrefix("mcp__").removePrefix("outlaw").trimStart('_', '.', ':', '/')
            return bare == NAME
        }

        /** localhost = EXEC, anything else that leaves the phone = NETWORK (« Règle de deux »). */
        fun urlAccess(url: String): ToolAccess {
            val n = normalize(url) ?: return ToolAccess.NETWORK
            return if (isLoopback(n)) ToolAccess.EXEC else ToolAccess.NETWORK
        }

        /** http(s) only; a bare host:port gets http://; 0.0.0.0 becomes 127.0.0.1 (the WebView cannot reach 0.0.0.0). */
        fun normalize(raw: String): String? {
            val t = raw.trim()
            if (t.isEmpty()) return null
            val withScheme = if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(t) && !Regex("^[^/:]+:\\d+").containsMatchIn(t)) t else "http://$t"
            val u = runCatching { URI(withScheme) }.getOrNull() ?: return null
            if (u.scheme?.lowercase() !in setOf("http", "https") || u.host.isNullOrBlank()) return null
            return if (u.host == "0.0.0.0") withScheme.replaceFirst("0.0.0.0", "127.0.0.1") else withScheme
        }

        fun render(s: PageState): String = buildString {
            append(if (s.loaded) "page: " else "page (not fully loaded): ")
            append(s.title.ifBlank { "(no title)" }).append("\nurl: ").append(s.url)
            if (s.controls.isNotEmpty()) append("\ncontrols:\n").append(s.controls.take(40).joinToString("\n") { "  $it" })
            if (s.text.isNotBlank()) append("\ntext:\n").append(OutputClip.clip(s.text, 2_000))
        }

        private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9._-]"), "_").take(60)

        /** Wraps console.* and window.onerror into window.__outlawLogs (for a WebView whose console we do not own). */
        const val CONSOLE_HOOK_JS = """(function(){if(window.__outlawLogs)return 'ok';window.__outlawLogs=[];var L=window.__outlawLogs;
['log','info','warn','error','debug'].forEach(function(k){var o=console[k];console[k]=function(){try{L.push({l:k,m:Array.prototype.map.call(arguments,function(a){try{return typeof a==='string'?a:JSON.stringify(a)}catch(e){return String(a)}}).join(' ').slice(0,2000)});if(L.length>500)L.shift()}catch(e){}return o&&o.apply(console,arguments)}});
window.addEventListener('error',function(e){L.push({l:'error',m:String(e.message),s:e.filename||'',n:e.lineno||0})});
window.addEventListener('unhandledrejection',function(e){L.push({l:'error',m:'unhandled rejection: '+String(e.reason&&e.reason.stack||e.reason)})});return 'ok'})()"""

        /** Finds one element: CSS, or text=Label (buttons, links, labels, inputs' placeholder/aria-label). */
        private const val FIND_JS = """function __outlawFind(sel){if(sel.indexOf('text=')===0){var t=sel.slice(5).trim().toLowerCase();
var c=document.querySelectorAll('button,a,[role=button],input[type=submit],input[type=button],label,summary,[onclick],li,span,div');var best=null;
for(var i=0;i<c.length;i++){var e=c[i];var s=((e.innerText||e.value||e.getAttribute('aria-label')||e.getAttribute('placeholder')||'')+'').trim().toLowerCase();
if(s===t)return e;if(!best&&s.indexOf(t)>=0&&s.length<t.length+40)best=e}
if(!best){var f=document.querySelectorAll('input,textarea,select');for(var j=0;j<f.length;j++){var p=((f[j].getAttribute('placeholder')||f[j].getAttribute('aria-label')||f[j].name||'')+'').toLowerCase();if(p.indexOf(t)>=0)return f[j]}}return best}
try{return document.querySelector(sel)}catch(e){return null}}"""

        fun clickJs(selector: String): String = "(function(){$FIND_JS;var e=__outlawFind(${JSONObject.quote(selector)});" +
            "if(!e)return 'error: no element matches '+${JSONObject.quote(selector)};e.scrollIntoView({block:'center'});" +
            "var r=e.getBoundingClientRect();if(r.width===0&&r.height===0)return 'error: the element is not visible';" +
            "if(e.disabled)return 'error: the element is disabled';e.focus&&e.focus();e.click();" +
            "return 'clicked <'+e.tagName.toLowerCase()+'> '+((e.innerText||e.value||'')+'').trim().slice(0,80)})()"

        fun typeJs(selector: String, text: String, submit: Boolean): String = "(function(){$FIND_JS;var e=__outlawFind(${JSONObject.quote(selector)});" +
            "if(!e)return 'error: no element matches '+${JSONObject.quote(selector)};e.scrollIntoView({block:'center'});e.focus();" +
            "var v=${JSONObject.quote(text)};if(e.isContentEditable){e.innerText=v}else{" +
            "var p=Object.getPrototypeOf(e);var d=Object.getOwnPropertyDescriptor(p,'value');if(d&&d.set){d.set.call(e,v)}else{e.value=v}}" +
            "e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));" +
            (if (submit) "var k={key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true};e.dispatchEvent(new KeyboardEvent('keydown',k));e.dispatchEvent(new KeyboardEvent('keyup',k));" +
                "if(e.form){if(e.form.requestSubmit)e.form.requestSubmit();else e.form.submit()}" else "") +
            "return 'typed '+v.length+' characters into <'+e.tagName.toLowerCase()+'>'+(${submit}?' and submitted':'')})()"

        /** Title, url, readyState, visible text and the clickable controls with a selector the model can reuse. */
        const val STATE_JS = """(function(){function sel(e){if(e.id)return '#'+e.id;var t=((e.innerText||(e.type==='password'?'':e.value)||e.getAttribute('aria-label')||'')+'').trim();
if(t&&t.length<40)return 'text='+t.replace(/\s+/g,' ');if(e.name)return e.tagName.toLowerCase()+'[name="'+e.name+'"]';
var p=e.getAttribute('placeholder');if(p)return e.tagName.toLowerCase()+'[placeholder="'+p+'"]';return e.tagName.toLowerCase()}
var out=[];var c=document.querySelectorAll('a[href],button,input,textarea,select,[role=button]');
for(var i=0;i<c.length&&out.length<40;i++){var e=c[i];var r=e.getBoundingClientRect();if(r.width===0&&r.height===0)continue;
var k=e.tagName.toLowerCase()+(e.type&&e.tagName!=='BUTTON'?'['+e.type+']':'');out.push(k+'  '+sel(e))}
return JSON.stringify({u:location.href,t:document.title,r:document.readyState,x:(document.body?document.body.innerText:'').slice(0,4000),c:out})})()"""

        fun inspectJs(selector: String?, x: Double?, y: Double?): String = "(function(){$FIND_JS;var e=" +
            (if (selector != null) "__outlawFind(${JSONObject.quote(selector)})" else "document.elementFromPoint(${x ?: 0.5}*innerWidth,${y ?: 0.5}*innerHeight)") +
            ";if(!e)return 'error: no element there';var s=getComputedStyle(e);var r=e.getBoundingClientRect();" +
            "var path=[];var n=e;while(n&&n.nodeType===1&&path.length<6){var p=n.tagName.toLowerCase()+(n.id?'#'+n.id:'')+(n.className&&typeof n.className==='string'?'.'+n.className.trim().split(/\\s+/).slice(0,2).join('.'):'');path.unshift(p);n=n.parentElement}" +
            "return JSON.stringify({path:path.join(' > '),html:e.outerHTML.slice(0,2000),box:[Math.round(r.left),Math.round(r.top),Math.round(r.width),Math.round(r.height)]," +
            "style:{color:s.color,background:s.backgroundColor,font:s.fontSize+' '+s.fontFamily,padding:s.padding,margin:s.margin,display:s.display}},null,1)})()"

        fun parseState(json: String?): PageState? = runCatching {
            val o = JSONObject(json ?: return null)
            val c = o.optJSONArray("c") ?: JSONArray()
            PageState(o.optString("u"), o.optString("t"), o.optString("x"), (0 until c.length()).map { c.getString(it) }, o.optString("r") == "complete")
        }.getOrNull()

        /** evaluateJavascript hands back a JSON value; a string result comes quoted. */
        fun unquote(raw: String?): String? = when {
            raw == null || raw == "null" -> null
            raw.startsWith("\"") -> runCatching { JSONArray("[$raw]").getString(0) }.getOrNull()
            else -> raw
        }
    }
}

/**
 * Where the Aperçu (ui/PreviewTab) registers its live WebView so the agent drives what the person sees. Weak: a
 * detached or destroyed WebView is never kept alive by the engine.
 */
object PreviewBrowserHost {
    @Volatile private var ref: java.lang.ref.WeakReference<WebView>? = null

    fun attach(webView: WebView) { ref = java.lang.ref.WeakReference(webView) }

    fun detach(webView: WebView) { if (ref?.get() === webView) ref = null }

    fun current(): WebView? = ref?.get()?.takeIf { it.isAttachedToWindow }
}

/**
 * The phone's driver: the Aperçu's WebView for localhost pages when it is on screen (the person watches the agent
 * test the app), else an offscreen WebView owned here (external sites always go offscreen, since the Aperçu only
 * shows loopback pages). All WebView calls run on the main thread.
 */
@SuppressLint("SetJavaScriptEnabled")
class WebViewBrowserDriver(
    private val appContext: Context,
    private val widthPx: Int = 1080,
    private val heightPx: Int = 2160,
) : BrowserDriver {
    @Volatile private var own: WebView? = null
    @Volatile private var active: WebView? = null
    private val ownLogs = ArrayDeque<ConsoleLine>()
    @Volatile private var lastUrl: String? = null
    private val guard = NavigationGuard()

    private fun ownView(): WebView = own ?: WebView(appContext).also { w ->
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.allowFileAccess = false
        w.settings.allowContentAccess = false
        w.webViewClient = GuardedWebViewClient(guard) { u -> if (own === w) lastUrl = u }
        w.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                synchronized(ownLogs) {
                    ownLogs.addLast(ConsoleLine(m.messageLevel().name.lowercase().replace("tip", "info"), m.message(), m.sourceId().orEmpty(), m.lineNumber()))
                    while (ownLogs.size > 500) ownLogs.removeFirst()
                }
                return true
            }
        }
        w.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY))
        w.layout(0, 0, widthPx, heightPx)
        own = w
    }

    private suspend fun eval(view: WebView, js: String): String? = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont -> view.evaluateJavascript(js) { r -> if (cont.isActive) cont.resume(r) } }
    }

    private suspend fun view(): WebView? = withContext(Dispatchers.Main) { active?.takeIf { it === own || it.isAttachedToWindow } }

    override suspend fun open(url: String, timeoutMs: Long): PageState {
        val w = withContext(Dispatchers.Main) {
            val preview = PreviewBrowserHost.current()
            val target = if (BrowserTool.isLoopback(url) && preview != null) preview else ownView()
            if (target === own) synchronized(ownLogs) { ownLogs.clear() }
            if (target === own && !guard.allowMainFrame(url)) return@withContext null
            target.loadUrl(url)
            active = target
            // 0.2.0 H2: only the browser's own page can be handed to the person (the Aperçu is already on their screen).
            LiveComputer.liveView = if (target === own) java.lang.ref.WeakReference(target) else null
            target
        } ?: return PageState(url, "", "error: the page was not opened (another site needs the person's approval)", emptyList(), false)
        lastUrl = url
        val loaded = withTimeoutOrNull(timeoutMs) {
            delay(150)
            while (true) {
                val ready = BrowserTool.unquote(eval(w, "document.readyState"))
                if (ready == "complete" && withContext(Dispatchers.Main) { w.progress } >= 100) break
                delay(150)
            }
            true
        } ?: false
        if (w !== own) eval(w, BrowserTool.CONSOLE_HOOK_JS)
        liveUrl()
        return (state() ?: PageState(lastUrl ?: url, "", "", emptyList(), false)).let { if (loaded) it else it.copy(loaded = false) }
    }

    override suspend fun click(selector: String, timeoutMs: Long): String {
        val w = view() ?: return "error: no page is open"
        val r = BrowserTool.unquote(eval(w, BrowserTool.clickJs(selector))) ?: "error: the page did not answer"
        settle(w, timeoutMs)
        return r
    }

    override suspend fun type(selector: String, text: String, submit: Boolean, timeoutMs: Long): String {
        val w = view() ?: return "error: no page is open"
        val r = BrowserTool.unquote(eval(w, BrowserTool.typeJs(selector, text, submit))) ?: "error: the page did not answer"
        if (submit) settle(w, timeoutMs)
        return r
    }

    /** After an action: give navigation / rendering a moment, then wait for readyState. */
    private suspend fun settle(w: WebView, timeoutMs: Long) {
        delay(300)
        withTimeoutOrNull(minOf(timeoutMs, 8_000)) {
            while (BrowserTool.unquote(eval(w, "document.readyState")) != "complete") delay(150)
        }
        withContext(Dispatchers.Main) { lastUrl = w.url ?: lastUrl }
        if (w !== own) eval(w, BrowserTool.CONSOLE_HOOK_JS)
    }

    override suspend fun screenshot(out: File, maxBytes: Int): Boolean {
        val w = view() ?: return false
        val bmp = withContext(Dispatchers.Main) {
            val width = w.width.takeIf { it > 0 } ?: return@withContext null
            val height = w.height.takeIf { it > 0 } ?: return@withContext null
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { w.draw(Canvas(it)) }
        } ?: return false
        return withContext(Dispatchers.IO) {
            try {
                val bytes = ImageBudget.jpeg(bmp, maxBytes) ?: return@withContext false
                out.parentFile?.mkdirs()
                out.writeBytes(bytes)
                true
            } finally {
                bmp.recycle()
            }
        }
    }

    override suspend fun runPrivate(script: String): String? {
        val w = view() ?: return null
        return BrowserTool.unquote(eval(w, script))
    }

    override suspend fun savePdf(out: File, maxPages: Int): Int {
        val w = view() ?: return 0
        return withContext(Dispatchers.Main) {
            val width = w.width.takeIf { it > 0 } ?: return@withContext 0
            val height = w.height.takeIf { it > 0 } ?: return@withContext 0
            val total = (w.contentHeight * w.scale).toInt().coerceAtLeast(height)
            val pages = ((total + height - 1) / height).coerceIn(1, maxPages)
            val startY = w.scrollY
            val doc = android.graphics.pdf.PdfDocument()
            try {
                for (k in 0 until pages) {
                    w.scrollTo(0, k * height)
                    delay(120)
                    val page = doc.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(width, height, k + 1).create())
                    w.draw(page.canvas)
                    doc.finishPage(page)
                }
                out.parentFile?.mkdirs()
                withContext(Dispatchers.IO) { out.outputStream().use { doc.writeTo(it) } }
                pages
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                0
            } finally {
                doc.close()
                w.scrollTo(0, startY)
            }
        }
    }

    override suspend fun consoleLogs(): List<ConsoleLine> {
        val w = view() ?: return emptyList()
        if (w === own) return synchronized(ownLogs) { ownLogs.toList() }
        val raw = BrowserTool.unquote(eval(w, "JSON.stringify(window.__outlawLogs||[])")) ?: return emptyList()
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { i -> a.getJSONObject(i).let { ConsoleLine(it.optString("l"), it.optString("m"), it.optString("s"), it.optInt("n")) } }
        }.getOrDefault(emptyList())
    }

    override suspend fun state(): PageState? {
        val w = view() ?: return null
        return BrowserTool.parseState(BrowserTool.unquote(eval(w, BrowserTool.STATE_JS)))?.also { lastUrl = it.url }
    }

    override suspend fun inspect(selector: String?, xFrac: Double?, yFrac: Double?): String {
        val w = view() ?: return "error: no page is open"
        return BrowserTool.unquote(eval(w, BrowserTool.inspectJs(selector, xFrac, yFrac))) ?: "error: the page did not answer"
    }

    override fun currentUrl(): String? = lastUrl

    override suspend fun liveUrl(): String? = withContext(Dispatchers.Main) {
        val w = active?.takeIf { it === own || it.isAttachedToWindow } ?: return@withContext lastUrl
        (w.url ?: lastUrl).also { lastUrl = it }
    }

    override fun allowExternalNavigation(allowed: Boolean, site: String?) { guard.allow(allowed, site) }

    override fun takeBlockedHost(): String? = guard.takeBlockedHost()

    /**
     * Frees the offscreen WebView (end of run, onTrimMemory, « Libérer »). Posted to the main looper: the view was never
     * attached, so View.post would only queue it until an attach that never comes. The Aperçu's WebView is never
     * destroyed here.
     */
    override fun close() {
        val w = own ?: return
        own = null
        active = null
        lastUrl = null
        guard.reset()
        mainHandler.post { runCatching { w.stopLoading(); w.destroy() } }
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
}
