package com.jarves.mh.ui.v021.viewer

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.delay

/** n°19: what the built-in browser shows about its page (the WebView feeds it; the tests set it by hand). */
class WebPageState(initialUrl: String) {
    var url: String by mutableStateOf(initialUrl)
    var title: String? by mutableStateOf(null)
    /** 0..1; 1 = loaded (no bar). */
    var progress: Float by mutableFloatStateOf(0f)
    var canGoBack: Boolean by mutableStateOf(false)
    var canGoForward: Boolean by mutableStateOf(false)

    internal var view: WebView? = null

    fun back() { view?.takeIf { it.canGoBack() }?.goBack() }
    fun forward() { view?.takeIf { it.canGoForward() }?.goForward() }
    fun reload() { view?.reload() }

    internal fun sync(v: WebView) {
        url = v.url ?: url
        title = v.title?.takeIf { it.isNotBlank() } ?: title
        canGoBack = v.canGoBack()
        canGoForward = v.canGoForward()
    }

    /** The passage the person selected on the page (« Citer »), or "" (read with one script call, no bridge into the app). */
    fun selection(onResult: (String) -> Unit) {
        val v = view ?: return onResult("")
        v.evaluateJavascript("(function(){return String(window.getSelection()||'')})()") { raw -> onResult(WebQuote.decode(raw)) }
    }
}

/** n°23 « Citer »: the selected passage as a short quote for the composer. */
object WebQuote {
    const val MAX = 600

    /** A JavaScript string result (JSON-quoted) as plain text, spaces folded, capped at [MAX] characters. */
    fun decode(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        val s = runCatching { org.json.JSONArray("[$raw]").optString(0, "") }.getOrDefault("")
        val folded = s.replace(Regex("\\s+"), " ").trim()
        return if (folded.length <= MAX) folded else folded.take(MAX - 1).trimEnd() + "…"
    }
}

const val V021V_WEB_SCREEN_TAG = "v021v_web_screen"
const val V021V_WEB_PROGRESS_TAG = "v021v_web_progress"

/**
 * The built-in browser's chrome, Antigravity's panel on a phone: close, the page's title over its site (a lock when the
 * connection is secure), share; a thin emerald bar while it loads; at the foot back, forward, reload, « Citer » (when a
 * composer can take it) and « Ouvrir dans le navigateur ». [page] is the WebView (a stand-in in the tests).
 */
@Composable
fun WebViewerScreen(
    state: WebPageState,
    onClose: () -> Unit,
    onShare: () -> Unit,
    onOpenOutside: () -> Unit,
    onCite: (() -> Unit)?,
    notice: String? = null,
    page: @Composable (Modifier) -> Unit,
) {
    val c = OutlawTheme.colors
    val host = ViewerLinks.host(state.url)
    val secure = ViewerLinks.isSecure(state.url)
    Column(Modifier.fillMaxSize().background(c.background).testTag(V021V_WEB_SCREEN_TAG)) {
        ViewerTopBar(
            title = state.title?.takeIf { it.isNotBlank() } ?: (if (state.progress < 1f) stringResource(R.string.v021v_web_loading) else host),
            onClose = onClose,
            subtitle = {
                val lockLabel = stringResource(if (secure) R.string.v021v_web_secure else R.string.v021v_web_not_secure)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = "$lockLabel, $host" }) {
                    if (secure) {
                        Icon(ViewerIcons.Lock, null, Modifier.size(11.dp), tint = c.textSecondary)
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(host, style = TextStyle(fontSize = 12.5.sp, lineHeight = 16.sp), color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
        ) {
            ViewerIconButton(OutlawIcons.Share, stringResource(R.string.v021v_share), onShare)
        }
        Box(Modifier.fillMaxWidth().height(2.dp)) {
            if (state.progress < 1f) {
                Box(Modifier.fillMaxWidth(state.progress.coerceIn(0.08f, 1f)).height(2.dp).background(c.accent).testTag(V021V_WEB_PROGRESS_TAG))
            } else {
                Box(Modifier.fillMaxWidth().height(1.dp).background(c.border))
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            page(Modifier.fillMaxSize())
            if (notice != null) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp)
                        .clip(RoundedCornerShape(50))
                        .background(c.textPrimary.copy(alpha = 0.88f))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) { Text(notice, style = TextStyle(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.W500), color = c.background) }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.border))
        Row(
            Modifier.fillMaxWidth().background(c.background).navigationBarsPadding().padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ViewerIconButton(OutlawIcons.ChevronLeft, stringResource(R.string.v021v_web_back), state::back, enabled = state.canGoBack)
            ViewerIconButton(OutlawIcons.ChevronRight, stringResource(R.string.v021v_web_forward), state::forward, enabled = state.canGoForward)
            ViewerIconButton(OutlawIcons.RefreshCw, stringResource(R.string.v021v_web_reload), state::reload)
            if (onCite != null) ViewerIconButton(ViewerIcons.Quote, stringResource(R.string.v021v_web_cite), onCite)
            ViewerIconButton(OutlawIcons.ExternalLink, stringResource(R.string.v021v_web_open_out), onOpenOutside)
        }
    }
}

/**
 * The real page. Safety: JavaScript only on http(s) pages (re-checked at every navigation), no file or content access,
 * no script bridge into the app, no third-party cookies, mixed content refused, no pop-up windows, Safe Browsing on;
 * mail, phone, map and store addresses tapped by the person (and downloads) leave to the system through [onLeave];
 * a file, content:, intent: or script address is simply refused.
 */
@SuppressLint("SetJavaScriptEnabled") // only for http(s) pages, see ViewerLinks.javaScriptAllowed; no JS interface is ever added.
@Suppress("DEPRECATION") // allowFileAccessFromFileURLs / allowUniversalAccessFromFileURLs: set off explicitly all the same.
@Composable
fun BuiltInWebView(state: WebPageState, onLeave: (String) -> Unit, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                settings.apply {
                    javaScriptEnabled = ViewerLinks.javaScriptAllowed(state.url)
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    allowFileAccessFromFileURLs = false
                    allowUniversalAccessFromFileURLs = false
                    setGeolocationEnabled(false)
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    builtInZoomControls = true
                    displayZoomControls = false
                    setSupportMultipleWindows(false)
                    javaScriptCanOpenWindowsAutomatically = false
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) safeBrowsingEnabled = true
                }
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val u = request.url.toString()
                        if (ViewerLinks.staysInBrowser(u)) return false
                        if (request.isForMainFrame && request.hasGesture() && ViewerLinks.leavesToSystem(u)) onLeave(u)
                        return true
                    }

                    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                        view.settings.javaScriptEnabled = url != null && ViewerLinks.javaScriptAllowed(url)
                        state.progress = 0.1f
                        state.sync(view)
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        state.progress = 1f
                        state.sync(view)
                    }

                    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) { state.sync(view) }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView, newProgress: Int) { state.progress = (newProgress / 100f).coerceIn(0f, 1f) }
                    override fun onReceivedTitle(view: WebView, title: String?) { state.sync(view) }
                }
                setDownloadListener { url, _, _, _, _ -> onLeave(url) }
                state.view = this
                loadUrl(state.url)
            }
        },
        onRelease = { v ->
            v.stopLoading()
            state.view = null
            v.destroy()
        },
        modifier = modifier,
    )
}

/** Leaves to the phone's own browser or app for [url]; false when nothing on the phone takes it. */
fun openOutside(context: Context, url: String): Boolean = runCatching {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
}.getOrDefault(false)

/** Shares [text] (an address, a reply) through Android's share sheet. */
fun shareText(context: Context, text: String, chooserTitle: String) {
    runCatching {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** The built-in browser as a full-screen window over the conversation; Back goes back in the page's history first. */
@Composable
fun WebViewerDialog(url: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val state = remember(url) { WebPageState(url) }
    val quote = LocalComposerQuote.current
    var notice by remember { mutableStateOf<String?>(null) }
    val emptySelection = stringResource(R.string.v021v_web_cite_empty)
    val shareTitle = stringResource(R.string.v021v_share)
    val quoteTemplate = stringResource(R.string.v021v_quote_page)
    LaunchedEffect(notice) { if (notice != null) { delay(2_500); notice = null } }
    Dialog(onDismissRequest = { if (state.canGoBack) { state.back() } else { onClose() } }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        WebViewerScreen(
            state = state,
            onClose = onClose,
            onShare = { shareText(context, state.url, shareTitle) },
            onOpenOutside = { openOutside(context, state.url) },
            onCite = quote?.let { q ->
                {
                    state.selection { picked ->
                        if (picked.isBlank()) {
                            notice = emptySelection
                        } else {
                            q(String.format(quoteTemplate, ViewerLinks.host(state.url), picked))
                            onClose()
                        }
                    }
                }
            },
            notice = notice,
        ) { m -> BuiltInWebView(state, onLeave = { openOutside(context, it) }, modifier = m) }
    }
}
