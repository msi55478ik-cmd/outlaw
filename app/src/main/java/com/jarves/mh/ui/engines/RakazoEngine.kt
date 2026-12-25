package com.jarves.mh.ui.engines

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.graphics.Bitmap
import androidx.compose.foundation.text.KeyboardActions
import android.webkit.WebSettings
import android.webkit.WebStorage
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.ui.text.style.TextOverflow
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jarves.mh.R
import com.jarves.mh.outlaw.tool.mcp.McpDestination
import com.jarves.mh.ui.design.ButtonKind
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.SecondaryButton
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.OutlawSheet
import com.jarves.mh.ui.design.isLargeText
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme
import java.net.InetAddress
import java.net.URI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.jarves.mh.ui.design.ios.OutlawSwitch

/**
 * ENG-R « Rakazo (serveur distant) » (DECISION C125c): Rakazo needs Postgres, Docker sandboxes and several services, so it
 * cannot run on the phone. The person enters the https address of THEIR OWN Rakazo server (a PC or a VPS) and Outlaw opens
 * its web app in a hardened in-app WebView, like the OpenCode screen. Outlaw ships no Rakazo code and stores no Rakazo
 * password: a login is Rakazo's own web login inside the WebView. Off by default (« expérimental »).
 */
object RakazoPins {
    /** Rakazo's self-host guide (link only; Apache-2.0 project, nothing of it is bundled). */
    const val DOCS_URL = "https://github.com/elie222/rakazo/blob/main/docs/self-host.md"
    const val TIMEOUT_MS = 10_000
}

/** App settings, not the vault: the address is not a secret. */
object RakazoPrefs {
    private const val FILE = "outlaw_engr"
    private const val KEY_ENABLED = "rakazo_enabled"
    private const val KEY_URL = "rakazo_url"
    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)
    fun setEnabled(context: Context, value: Boolean) { prefs(context).edit().putBoolean(KEY_ENABLED, value).apply() }
    fun url(context: Context): String? = prefs(context).getString(KEY_URL, null)
    fun setUrl(context: Context, value: String?) {
        val e = prefs(context).edit()
        if (value == null) e.remove(KEY_URL) else e.putString(KEY_URL, value)
        e.apply()
    }
}

enum class RakazoRefusal { INVALID, NOT_HTTPS, UNRESOLVABLE, PRIVATE }

sealed interface RakazoCheck {
    data class Ok(val url: String, val origin: String, val pin: McpDestination.Pinned) : RakazoCheck
    data class Refused(val reason: RakazoRefusal) : RakazoCheck
}

/**
 * The address rules: https only, no user:password@ part, and the host judged by the SAME code as a remote MCP server
 * ([McpDestination.pin] with allowPrivate = false: « .invalid » and unresolvable names, loopback, link-local, private,
 * CGNAT, ULA and every IPv4 hidden in an IPv6 address are refused). Nothing is duplicated here.
 */
object RakazoUrl {
    /** Trims; a bare « rakazo.example.com » becomes « https://rakazo.example.com ». */
    fun normalize(raw: String): String {
        val t = raw.trim()
        return if (t.contains("://")) t else "https://$t"
    }

    private fun defaultPort(scheme: String) = when (scheme) { "https" -> 443; "http" -> 80; else -> -1 }

    /** scheme://host[:port], lower-case, default port dropped; null when the address has no scheme or host. */
    fun origin(url: String): String? = runCatching {
        val u = URI(url)
        val scheme = u.scheme?.lowercase() ?: return null
        val host = u.host?.lowercase() ?: return null
        val port = if (u.port == -1 || u.port == defaultPort(scheme)) "" else ":${u.port}"
        "$scheme://$host$port"
    }.getOrNull()

    fun check(raw: String, resolve: (String) -> List<InetAddress> = McpDestination.resolver): RakazoCheck {
        val url = normalize(raw)
        val u = runCatching { URI(url) }.getOrNull() ?: return RakazoCheck.Refused(RakazoRefusal.INVALID)
        val scheme = u.scheme?.lowercase()
        if (scheme != "https") return RakazoCheck.Refused(if (scheme == null) RakazoRefusal.INVALID else RakazoRefusal.NOT_HTTPS)
        if (u.host.isNullOrBlank() || u.rawUserInfo != null) return RakazoCheck.Refused(RakazoRefusal.INVALID)
        val origin = origin(url) ?: return RakazoCheck.Refused(RakazoRefusal.INVALID)
        return try {
            RakazoCheck.Ok(url, origin, McpDestination.pin(url, allowPrivate = false, resolve = resolve))
        } catch (e: McpDestination.Refused) {
            RakazoCheck.Refused(
                when (e.kind) {
                    McpDestination.Kind.UNRESOLVABLE -> RakazoRefusal.UNRESOLVABLE
                    McpDestination.Kind.PRIVATE, McpDestination.Kind.REBIND -> RakazoRefusal.PRIVATE
                    McpDestination.Kind.SCHEME -> RakazoRefusal.NOT_HTTPS
                    McpDestination.Kind.INVALID -> RakazoRefusal.INVALID
                },
            )
        }
    }
}

sealed interface RakazoTestResult {
    /** Reached. [login] = the server answered 401/403 (its own login page will show in the WebView). */
    data class Ok(val status: Int, val login: Boolean) : RakazoTestResult
    data class Refused(val reason: RakazoRefusal) : RakazoTestResult
    data class Http(val status: Int) : RakazoTestResult
    data object Tls : RakazoTestResult
    data object Unreachable : RakazoTestResult
}

/** One GET on the pinned address (same open path as MCP: pinned, no proxy, peer re-vetted before TLS), no redirect followed. */
object RakazoProbe {
    fun classify(status: Int): RakazoTestResult = when (status) {
        in 200..399 -> RakazoTestResult.Ok(status, login = false)
        401, 403 -> RakazoTestResult.Ok(status, login = true)
        else -> RakazoTestResult.Http(status)
    }

    fun run(raw: String): RakazoTestResult {
        val c = when (val r = RakazoUrl.check(raw)) {
            is RakazoCheck.Refused -> return RakazoTestResult.Refused(r.reason)
            is RakazoCheck.Ok -> r
        }
        return try {
            val conn = McpDestination.open(c.url, c.pin)
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = RakazoPins.TIMEOUT_MS
                conn.readTimeout = RakazoPins.TIMEOUT_MS
                conn.requestMethod = "GET"
                conn.setRequestProperty("Accept", "text/html")
                classify(conn.responseCode)
            } finally {
                conn.disconnect()
            }
        } catch (e: McpDestination.Refused) {
            RakazoTestResult.Refused(RakazoRefusal.PRIVATE)
        } catch (e: javax.net.ssl.SSLException) {
            RakazoTestResult.Tls
        } catch (e: java.io.IOException) {
            RakazoTestResult.Unreachable
        } catch (e: Exception) {
            // Anything else from the HTTP stack is reported, never thrown into the UI scope (blocking code: no CancellationException here).
            RakazoTestResult.Unreachable
        }
    }
}

data class RakazoTestState(val testing: Boolean = false, val result: RakazoTestResult? = null, val run: Int = 0)

/**
 * « Tester », the NET11 pattern: once at a time (a check-and-set; a second tap while a test runs starts nothing).
 * [cancel] (leaving the sheet) clears « testing » for its run AT ONCE: the real probe blocks in DNS/socket calls that
 * ignore cancellation, so waiting for the job to finish could leave the button greyed out for ~20 s (RV-ENGR MUST-1).
 * invokeOnCompletion stays as the backstop; a cancelled run's late result is dropped; a stale run never clears a newer one.
 */
class RakazoTester(
    private val probe: suspend (String) -> RakazoTestResult = { url -> withContext(Dispatchers.IO) { RakazoProbe.run(url) } },
) {
    private val _state = MutableStateFlow(RakazoTestState())
    val state: StateFlow<RakazoTestState> = _state.asStateFlow()
    private class Running(val job: Job, val run: Int)
    @Volatile private var running: Running? = null

    /** Starts a test of [url]; false (nothing started) when one is already running. [onOk] runs after a reachable answer. */
    fun test(scope: CoroutineScope, url: String, onOk: (String) -> Unit = {}): Boolean {
        var run: Int
        while (true) {
            val cur = _state.value
            if (cur.testing) return false
            run = cur.run + 1
            if (_state.compareAndSet(cur, cur.copy(testing = true, run = run))) break
        }
        val j = scope.launch {
            val r = probe(url)
            ensureActive()
            if (finish(run, r) && r is RakazoTestResult.Ok) onOk(url)
        }
        running = Running(j, run)
        j.invokeOnCompletion { release(run) }
        return true
    }

    /** Publishes [r] only if run [run] is still the one testing (a cancelled or stale run publishes nothing). */
    private fun finish(run: Int, r: RakazoTestResult): Boolean {
        while (true) {
            val cur = _state.value
            if (!cur.testing || cur.run != run) return false
            if (_state.compareAndSet(cur, RakazoTestState(testing = false, result = r, run = run))) return true
        }
    }

    private fun release(run: Int) {
        while (true) {
            val cur = _state.value
            if (!cur.testing || cur.run != run) return
            if (_state.compareAndSet(cur, cur.copy(testing = false))) return
        }
    }

    fun cancel() {
        val r = running ?: return
        running = null
        r.job.cancel()
        release(r.run)
    }

    fun clearResult() { _state.value = _state.value.copy(result = null) }
}

enum class RakazoNav { STAY, EXTERNAL, BLOCK }

/** WebView navigation: only the saved origin stays in the app; other web links open in the browser; any other scheme is blocked. */
object RakazoWebPolicy {
    fun decide(origin: String, url: String, mainFrame: Boolean = true): RakazoNav {
        val scheme = runCatching { URI(url).scheme?.lowercase() }.getOrNull()
        return when {
            scheme == "https" && RakazoUrl.origin(url) == origin -> RakazoNav.STAY
            !mainFrame -> RakazoNav.BLOCK
            scheme == "https" || scheme == "http" || scheme == "mailto" -> RakazoNav.EXTERNAL
            else -> RakazoNav.BLOCK
        }
    }
    /**
     * Main-frame backstop (onPageStarted): navigations shouldOverrideUrlLoading never sees — a form POST to another
     * host, some redirects — are caught here. about:blank is the teardown page, never bounced.
     */
    fun backstop(origin: String, url: String?): RakazoNav =
        if (url == null || url == "about:blank") RakazoNav.STAY else decide(origin, url, mainFrame = true)

    /**
     * Off-origin frame documents are answered with an empty 403 (shouldInterceptRequest). Best effort: it relies on the
     * Sec-Fetch-Dest request header, which the WebView may not expose for every request (DECISIONS ENG-R2-b).
     */
    fun blockFrame(origin: String, url: String, isMainFrame: Boolean, headers: Map<String, String>): Boolean {
        if (isMainFrame) return false
        val dest = headers.entries.firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }?.value?.trim()?.lowercase()
        return (dest == "iframe" || dest == "frame") && decide(origin, url, mainFrame = false) != RakazoNav.STAY
    }
}

/** What « Oublier ce serveur » wipes for one origin (an interface so the rule is testable off-device). */
interface RakazoSiteData { fun clear(origin: String) }

object AndroidRakazoSiteData : RakazoSiteData {
    override fun clear(origin: String) {
        runCatching {
            val cm = CookieManager.getInstance()
            RakazoForget.expiring(cm.getCookie(origin), URI(origin).host).forEach { cm.setCookie(origin, it) }
            cm.flush()
        }
        runCatching { WebStorage.getInstance().deleteOrigin(origin) }
    }
}

object RakazoForget {
    /** Set-Cookie lines that expire every cookie the WebView sends to the origin (host-only and Domain= forms; Secure for __Host-/__Secure-). */
    fun expiring(cookieHeader: String?, host: String?): List<String> =
        cookieHeader.orEmpty().split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }.distinct().flatMap { name ->
            val base = "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/; Secure"
            if (host.isNullOrBlank() || name.startsWith("__Host-")) listOf(base) else listOf(base, "$base; Domain=$host")
        }

    /** Clears the saved address and that origin's cookies and web storage. The person's data on their server is untouched. */
    fun forget(context: Context, data: RakazoSiteData = AndroidRakazoSiteData) {
        val url = RakazoPrefs.url(context)
        RakazoPrefs.setUrl(context, null)
        url?.let { RakazoUrl.origin(it) }?.let { data.clear(it) }
    }
}

internal object RakazoGates {
    fun canTest(enabled: Boolean, draft: String, testing: Boolean) = enabled && !testing && draft.isNotBlank()
    /** [draft] (the field): « Ouvrir » opens the saved server only while the field still shows it (DR-ENGR S1). */
    fun canOpen(enabled: Boolean, savedUrl: String?, testing: Boolean, draft: String? = null) =
        enabled && !testing && savedUrl != null && savedUrl.startsWith("https://", ignoreCase = true) &&
            (draft == null || RakazoUrl.normalize(draft) == savedUrl)
}

data class RakazoUi(
    val enabled: Boolean = false,
    val savedUrl: String? = null,
    val draft: String = "",
    val testing: Boolean = false,
    val result: RakazoTestResult? = null,
    val onSetEnabled: (Boolean) -> Unit = {},
    val onDraftChange: (String) -> Unit = {},
    val onTest: () -> Unit = {},
    val onOpen: () -> Unit = {},
    val onForget: () -> Unit = {},
    val onOpenDocs: () -> Unit = {},
    val onLeaveSheet: () -> Unit = {},
)

@Composable
fun rememberRakazoUi(): RakazoUi {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tester = remember { RakazoTester() }
    val test by tester.state.collectAsState()
    var enabled by remember { mutableStateOf(RakazoPrefs.enabled(context)) }
    var saved by remember { mutableStateOf(RakazoPrefs.url(context)) }
    var draft by rememberSaveable { mutableStateOf(RakazoPrefs.url(context).orEmpty()) }
    // Not saveable: after a rotation or process restore the screen closes instead of loading without the re-test (ENG-R2-c).
    var open by remember { mutableStateOf(false) }
    val current = saved
    if (open && current != null) {
        Dialog(
            onDismissRequest = { open = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            RakazoRoute(url = current, onClose = { open = false })
        }
    }
    return RakazoUi(
        enabled = enabled,
        savedUrl = saved,
        draft = draft,
        testing = test.testing,
        result = test.result,
        onSetEnabled = { enabled = it; RakazoPrefs.setEnabled(context, it); if (!it) { tester.cancel(); open = false } },
        // An edited address drops the old result: it was about another address (DR-ENGR S1).
        onDraftChange = { if (RakazoUrl.normalize(it) != RakazoUrl.normalize(draft)) tester.clearResult(); draft = it },
        onTest = {
            if (RakazoGates.canTest(enabled, draft, test.testing)) {
                val url = RakazoUrl.normalize(draft)
                tester.test(scope, url) { ok -> RakazoPrefs.setUrl(context, ok); saved = ok; draft = ok }
            }
        },
        // The saved address is checked again (same rules) right before the WebView loads it.
        onOpen = { val s = saved; if (s != null && RakazoGates.canOpen(enabled, s, test.testing, draft)) tester.test(scope, s) { open = true } },
        onForget = { tester.cancel(); RakazoForget.forget(context); saved = null; draft = ""; tester.clearResult() },
        onOpenDocs = {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RakazoPins.DOCS_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        },
        onLeaveSheet = { tester.cancel() },
    )
}

/** The Rakazo mark: no official logo is bundled, a neutral server glyph in the app's tile shape. */
@Composable
internal fun RakazoTile(size: androidx.compose.ui.unit.Dp = 29.dp) {
    val c = OutlawTheme.colors
    Box(
        Modifier.size(size).background(c.surfaceOverlay, ContinuousCornerShape(size * 0.24f)),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Outlined.Dns, null, Modifier.size(size * 0.62f), tint = c.textPrimary) }
}

private fun hostOf(url: String?): String? = url?.let { runCatching { URI(it).host }.getOrNull() }

@Composable
internal fun rakazoSubtitle(ui: RakazoUi): String = when {
    !ui.enabled -> stringResource(R.string.engr_off)
    ui.savedUrl != null -> hostOf(ui.savedUrl) ?: ui.savedUrl
    else -> stringResource(R.string.engr_no_server)
}

/** The Rakazo row of « Moteurs expérimentaux »; the sheet opens from it. */
@Composable
internal fun RakazoRow(ui: RakazoUi, large: Boolean, initiallySheetOpen: Boolean = false) {
    var sheet by remember { mutableStateOf(initiallySheetOpen) }
    InsetGroupedRow(
        title = "Rakazo",
        // ENG-R3: the status/host line stays on ONE line with an ellipsis — a host name must never break mid-word
        // (fr engines_rows wrapped « rakazo.example.c » / « om »). 2.2 fix 3: no per-row « expérimental » pill.
        below = {
            val c = OutlawTheme.colors
            Text(
                rakazoSubtitle(ui),
                style = IosType.footnote, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("rakazo_row_status"),
            )
        },
        leading = { RakazoTile() },
        chevron = true,
        onClick = { sheet = true },
        modifier = Modifier.testTag("engine_RAKAZO"),
    )
    // IH25 (DEV12-M1): full height, like the other engine sheets — the last row must clear the navigation bar.
    if (sheet) OutlawSheet(onDismiss = { sheet = false; ui.onLeaveSheet() }, mediumDetent = false) { RakazoSheetContent(ui) }
}

/** The sheet: what Rakazo is here, the on switch, the address + « Tester » with a result slot that never shrinks, open / forget. */
@Composable
fun RakazoSheetContent(ui: RakazoUi) {
    val c = OutlawTheme.colors
    val focus = LocalFocusManager.current
    DisposableEffect(Unit) { onDispose { ui.onLeaveSheet() } }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = IosMetrics.layoutMargin, vertical = Space.s3),
        verticalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s2)) {
            RakazoTile()
            Text("Rakazo", style = MaterialTheme.typography.titleLarge, color = c.textPrimary, modifier = Modifier.weight(1f, fill = false))
            ExperimentalPill()
        }
        Row(Modifier.fillMaxWidth().heightIn(min = IosMetrics.minTouch), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.engr_enable), style = MaterialTheme.typography.bodyLarge, color = c.textPrimary, modifier = Modifier.weight(1f))
            OutlawSwitch(checked = ui.enabled, onCheckedChange = ui.onSetEnabled, modifier = Modifier.testTag("rakazo_enable"))
        }
        OutlinedTextField(
            value = ui.draft,
            onValueChange = ui.onDraftChange,
            enabled = ui.enabled && !ui.testing,
            singleLine = true,
            label = { Text(stringResource(R.string.engr_url_label)) },
            placeholder = { Text("https://rakazo.example.com") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            // IH24 (RV-ENGR2 SHOULD-1): Done keeps its default (hide the keyboard) and drops focus, so the keyboard no longer
            // covers the result slot once « Tester » starts.
            keyboardActions = KeyboardActions(onDone = {
                if (RakazoGates.canTest(ui.enabled, ui.draft, ui.testing)) ui.onTest()
                defaultKeyboardAction(ImeAction.Done)
                focus.clearFocus()
            }),
            modifier = Modifier.fillMaxWidth().testTag("rakazo_url"),
        )
        SecondaryButton(
            text = stringResource(R.string.engr_test),
            onClick = ui.onTest,
            enabled = RakazoGates.canTest(ui.enabled, ui.draft, ui.testing),
            modifier = Modifier.fillMaxWidth().testTag("rakazo_test"),
        )
        RakazoResultSlot(ui)
        PrimaryButton(
            text = stringResource(R.string.engr_open),
            onClick = ui.onOpen,
            enabled = RakazoGates.canOpen(ui.enabled, ui.savedUrl, ui.testing, ui.draft),
            modifier = Modifier.fillMaxWidth().testTag("rakazo_open"),
        )
        if (ui.savedUrl != null) {
            OutlawButton(text = stringResource(R.string.engr_forget), onClick = ui.onForget, kind = ButtonKind.Danger, modifier = Modifier.fillMaxWidth().testTag("rakazo_forget"))
            Text(stringResource(R.string.engr_forget_note), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = IosMetrics.minTouch).clickable(onClick = ui.onOpenDocs).testTag("rakazo_docs"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.s2),
        ) {
            Text(stringResource(R.string.engr_docs), style = MaterialTheme.typography.bodyMedium, color = c.accentText, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp), tint = c.accentText)
        }
    }
}

/** DBL-1 lesson: the slot keeps the tallest height it has had, so a test starting never pulls the buttons under the finger. */
@Composable
internal fun RakazoResultSlot(ui: RakazoUi) {
    val c = OutlawTheme.colors
    val density = LocalDensity.current
    var tallest by remember { mutableIntStateOf(0) }
    Box(
        Modifier.fillMaxWidth()
            .heightIn(min = maxOf(IosMetrics.minTouch, with(density) { tallest.toDp() }))
            .onSizeChanged { if (it.height > tallest) tallest = it.height }
            .testTag("rakazo_result_slot"),
        contentAlignment = Alignment.CenterStart,
    ) {
        val r = ui.result
        when {
            ui.testing -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s2)) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = c.accent)
                Text(stringResource(R.string.engr_testing), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
            r == null -> Unit
            r is RakazoTestResult.Ok -> Row(horizontalArrangement = Arrangement.spacedBy(Space.s2), modifier = Modifier.testTag("rakazo_result_ok")) {
                Icon(Icons.Outlined.CheckCircle, null, Modifier.padding(top = 1.dp).size(18.dp), tint = c.accent)
                Text(
                    if (r.login) stringResource(R.string.engr_ok_login, r.status) else stringResource(R.string.engr_ok, r.status),
                    style = MaterialTheme.typography.bodySmall, color = c.textPrimary,
                )
            }
            else -> Row(horizontalArrangement = Arrangement.spacedBy(Space.s2), modifier = Modifier.testTag("rakazo_result_error")) {
                Icon(Icons.Outlined.WarningAmber, null, Modifier.padding(top = 1.dp).size(18.dp), tint = c.warning)
                Text(rakazoErrorText(r), style = MaterialTheme.typography.bodySmall, color = c.warning)
            }
        }
    }
}

@Composable
private fun rakazoErrorText(r: RakazoTestResult): String = when (r) {
    is RakazoTestResult.Refused -> when (r.reason) {
        RakazoRefusal.NOT_HTTPS -> stringResource(R.string.engr_err_https)
        RakazoRefusal.INVALID -> stringResource(R.string.engr_err_invalid)
        RakazoRefusal.UNRESOLVABLE -> stringResource(R.string.engr_err_unresolvable)
        RakazoRefusal.PRIVATE -> stringResource(R.string.engr_err_private)
    }
    is RakazoTestResult.Http -> stringResource(R.string.engr_err_http, r.status)
    RakazoTestResult.Tls -> stringResource(R.string.engr_err_tls)
    RakazoTestResult.Unreachable -> stringResource(R.string.engr_err_unreachable)
    is RakazoTestResult.Ok -> ""
}

/** The Rakazo screen: the person's server's own web app, in a WebView held to that origin. Back goes back in the page first. */
@Composable
internal fun RakazoRoute(url: String, onClose: () -> Unit) {
    val origin = remember(url) { RakazoUrl.origin(url) }
    var web by remember { mutableStateOf<WebView?>(null) }
    BackHandler { val w = web; if (w != null && w.canGoBack()) w.goBack() else onClose() }
    RakazoScreen(host = hostOf(url) ?: url, onBack = onClose) {
        if (origin != null) RakazoWebView(url, origin, onWeb = { web = it })
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun RakazoWebView(url: String, origin: String, onWeb: (WebView?) -> Unit) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            fun external(u: Uri) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(false)
                settings.setGeolocationEnabled(false)
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                // No addJavascriptInterface: the page gets no bridge into the app.
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        when (RakazoWebPolicy.decide(origin, request.url.toString(), request.isForMainFrame)) {
                            RakazoNav.STAY -> false
                            RakazoNav.EXTERNAL -> { external(request.url); true }
                            RakazoNav.BLOCK -> true
                        }

                    // Backstop for main-frame loads shouldOverrideUrlLoading never sees (form POST to another host…).
                    override fun onPageStarted(view: WebView, pageUrl: String?, favicon: Bitmap?) {
                        when (RakazoWebPolicy.backstop(origin, pageUrl)) {
                            RakazoNav.STAY -> super.onPageStarted(view, pageUrl, favicon)
                            RakazoNav.EXTERNAL, RakazoNav.BLOCK -> {
                                view.stopLoading()
                                if (RakazoWebPolicy.backstop(origin, pageUrl) == RakazoNav.EXTERNAL && pageUrl != null) external(Uri.parse(pageUrl))
                                // Never reload the saved address here (a redirect loop would reopen the browser again and again).
                                if (view.canGoBack()) view.goBack() else view.loadUrl("about:blank")
                            }
                        }
                    }

                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                        if (RakazoWebPolicy.blockFrame(origin, request.url.toString(), request.isForMainFrame, request.requestHeaders.orEmpty())) {
                            WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
                        } else {
                            null
                        }

                    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) { handler.cancel() }
                }
                loadUrl(url)
                onWeb(this)
            }
        },
        // Torn down when the screen closes: no page, timers or sockets left running (RV-ENGR SHOULD-2).
        onRelease = { view ->
            onWeb(null)
            view.webViewClient = WebViewClient()
            view.stopLoading()
            view.loadUrl("about:blank")
            view.destroy()
        },
    )
}

/** Chrome of the Rakazo screen (the golden renders it with a placeholder in place of the WebView). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RakazoScreen(host: String, onBack: () -> Unit, web: @Composable () -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = IosMetrics.minTouch).padding(horizontal = Space.s2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // « Oublier » lives only in the sheet, with its note (DR-ENGR S2): no one-tap destructive action here.
            IosBackLink(stringResource(R.string.engines_title), onBack = onBack)
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = IosMetrics.layoutMargin, vertical = Space.s1),
            horizontalArrangement = Arrangement.spacedBy(Space.s2),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Rakazo", style = MaterialTheme.typography.titleLarge, color = c.textPrimary, maxLines = 1, modifier = Modifier.align(Alignment.CenterVertically))
            Box(Modifier.align(Alignment.CenterVertically)) { ExperimentalPill() }
        }
        Text(
            host,
            style = MaterialTheme.typography.bodySmall,
            color = c.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = IosMetrics.layoutMargin).padding(bottom = Space.s2).testTag("rakazo_screen_host"),
        )
        Box(Modifier.fillMaxWidth().weight(1f)) { web() }
    }
}
