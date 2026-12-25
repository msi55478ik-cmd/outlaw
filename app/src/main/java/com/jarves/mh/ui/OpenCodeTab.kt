package com.jarves.mh.ui

import com.jarves.mh.ui.design.OutlawIcons
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.HttpAuthHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.jarves.mh.R
import com.jarves.mh.runtime.OpenCodeServerState
import com.jarves.mh.runtime.OpenCodeServerStatus
import com.jarves.mh.ui.design.Space
import androidx.core.net.toUri
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import com.jarves.mh.ui.design.AdaptiveActionRow
import com.jarves.mh.ui.design.CodeTextStyle
import com.jarves.mh.ui.design.DetailsToggle
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * Workspace tab showing OpenCode's own web UI (`opencode web` on 127.0.0.1) for the active
 * project. Installs OpenCode on demand, starts the server when the tab opens and logs in with
 * the per-start basic-auth password. D7: every state (install, downloading, starting, failed,
 * stopped, running) on the kit and tokens, with "Ouvrir dans le navigateur" and "Redémarrer".
 */
@Composable
internal fun OpenCodeTab(
    installed: Boolean,
    installing: Boolean,
    installProgress: Float,
    installMessage: String?,
    installBytes: Pair<Long, Long>?,
    server: OpenCodeServerState,
    activeProjectId: String?,
    onInstall: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    // Start once when the tab is opened (or right after install); a server running for another
    // project is restarted for this one. A manual stop is respected until the user taps Start.
    LaunchedEffect(installed, activeProjectId) {
        val wrongProject = server.projectId != null && server.projectId != activeProjectId
        if (installed && (server.status == OpenCodeServerStatus.STOPPED || wrongProject)) onStart()
    }
    // "Redémarrer" on a running server: stop, then start again once it reports stopped (start on a
    // healthy server is a no-op, and the two calls run on their own coroutines).
    var restartPending by remember { mutableStateOf(false) }
    LaunchedEffect(server.status, restartPending) {
        if (restartPending && server.status != OpenCodeServerStatus.RUNNING) {
            restartPending = false
            onStart()
        }
    }
    val restart = { restartPending = true; onStop() }
    when {
        !installed -> OpenCodeInstallCard(installing, installProgress, installMessage, installBytes, onInstall)
        server.status == OpenCodeServerStatus.RUNNING && server.url != null && !restartPending ->
            OpenCodeWebView(server, onStop = onStop, onRestart = restart)
        server.status == OpenCodeServerStatus.FAILED && !restartPending -> {
            // The friendly reason (port in use, too slow, exited) is the body; the button says what it does.
            val portInUse = server.failure == com.jarves.mh.runtime.OpenCodeFailure.PORT_IN_USE
            OpenCodeStatePane(
                icon = Icons.Outlined.ErrorOutline,
                tone = OutlawTheme.colors.danger,
                title = stringResource(R.string.hci_opencode_start_failed),
                body = server.message?.substringAfter('\n', "")?.takeIf(String::isNotBlank),
                primary = stringResource(if (portInUse) R.string.d7_opencode_restart else R.string.action_retry) to onStart,
                detail = server.detail?.takeIf(String::isNotBlank),
                logFacts = { listOf("failure" to server.failure?.name, "message" to server.message, "detail" to server.detail) },
            )
        }
        server.status == OpenCodeServerStatus.STOPPED && !restartPending -> OpenCodeStatePane(
            icon = OutlawIcons.Globe,
            title = stringResource(R.string.hci_opencode_stopped),
            body = stringResource(R.string.d7_opencode_stopped_body),
            primary = stringResource(R.string.hci_opencode_start) to onStart,
        )
        else -> OpenCodeStatePane(
            icon = OutlawIcons.Globe,
            title = stringResource(R.string.hci_opencode_starting),
            body = null,
            loading = true,
        )
    }
}

/** The kit's state pane: a 56 dp tile, title, one-sentence body, one primary action, quiet details. */
@Composable
internal fun OpenCodeStatePane(
    icon: ImageVector,
    title: String,
    body: String?,
    tone: Color = OutlawTheme.colors.textSecondary,
    loading: Boolean = false,
    primary: Pair<String, () -> Unit>? = null,
    detail: String? = null,
    logFacts: (() -> List<Pair<String, String?>>)? = null,
    extra: (@Composable () -> Unit)? = null,
) {
    val c = OutlawTheme.colors
    var showDetail by remember(detail) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Space.s5), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Space.s2),
        ) {
            Box(Modifier.size(56.dp).background(c.surfaceRaised, CircleShape), contentAlignment = Alignment.Center) {
                if (loading) {
                    CircularProgressIndicator(Modifier.size(26.dp), color = c.accent, strokeWidth = 2.5.dp)
                } else {
                    Icon(icon, null, Modifier.size(26.dp), tint = tone)
                }
            }
            Spacer(Modifier.height(Space.s2))
            Text(title, style = MaterialTheme.typography.titleMedium, color = c.textPrimary, textAlign = TextAlign.Center)
            if (body != null) {
                Text(body, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, textAlign = TextAlign.Center, maxLines = 8)
            }
            extra?.invoke()
            if (primary != null) {
                Spacer(Modifier.height(Space.s3))
                PrimaryButton(primary.first, onClick = primary.second, icon = OutlawIcons.RefreshCw.takeIf { loading.not() && tone == c.danger })
            }
            if (detail != null || logFacts != null) {
                AdaptiveActionRow(spacing = 0.dp, stretchStacked = false) {
                    if (detail != null) {
                        DetailsToggle(
                            label = stringResource(R.string.l03_stop_details),
                            expanded = showDetail,
                            stateOpen = stringResource(R.string.d7_state_expanded),
                            stateClosed = stringResource(R.string.d7_state_collapsed),
                            onToggle = { showDetail = !showDetail },
                        )
                    }
                    if (logFacts != null) CopyLogButton("opencode", logFacts)
                }
            }
            if (detail != null && showDetail) {
                // The raw runtime line stays one tap away, never in the headline; code reads left to right.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        detail,
                        style = CodeTextStyle.copy(fontSize = MaterialTheme.typography.labelMedium.fontSize),
                        color = c.textSecondary,
                        maxLines = 12,
                        modifier = Modifier.fillMaxWidth().clip(Radius.shapeS).background(c.codeBackground).padding(Space.s3),
                    )
                }
            }
        }
    }
}

@Composable
private fun OpenCodeInstallCard(
    installing: Boolean,
    progress: Float,
    message: String?,
    bytes: Pair<Long, Long>?,
    onInstall: () -> Unit,
) {
    val c = OutlawTheme.colors
    OpenCodeStatePane(
        icon = OutlawIcons.Globe,
        tone = c.accent,
        title = stringResource(R.string.hci_opencode_install_title),
        body = null,
        primary = if (installing) null else stringResource(R.string.hci_opencode_install_action) to onInstall,
        extra = {
            if (installing) {
                Spacer(Modifier.height(Space.s3))
                com.jarves.mh.ui.design.OutlawProgressBar(progress, fill = c.accent) // DRFIX6 N2: the app's one bar
                Text(
                    listOfNotNull(
                        message,
                        bytes?.let { (done, total) -> stringResource(R.string.hci_size_progress, done / 1_048_576.0, total / 1_048_576.0) },
                    ).joinToString(com.jarves.mh.ui.design.joinSeparator()),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary,
                    textAlign = TextAlign.Center,
                )
            } else if (message != null) {
                Text(message, style = MaterialTheme.typography.bodyMedium, color = c.danger, textAlign = TextAlign.Center)
            }
        },
    )
}

/**
 * The running server's bar: name, a green dot with "Actif · 127.0.0.1:port", then Recharger,
 * Ouvrir dans le navigateur and a menu with Redémarrer / Arrêter. [content] is the web view.
 */
@Composable
internal fun OpenCodeRunningChrome(
    address: String,
    loading: Boolean,
    onReload: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onRestart: () -> Unit,
    onStop: () -> Unit,
    content: @Composable () -> Unit,
) {
    val c = OutlawTheme.colors
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().imePadding()) {
        Surface(color = c.surface) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = Space.s4, end = Space.s1, top = Space.s1, bottom = Space.s1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.hci_opencode_title), style = MaterialTheme.typography.titleSmall, color = c.textPrimary, maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(c.success, CircleShape))
                        Spacer(Modifier.width(Space.s1 + 2.dp))
                        Text(
                            stringResource(R.string.d7_opencode_running_status, address),
                            style = MaterialTheme.typography.labelMedium,
                            color = c.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onReload, modifier = Modifier.size(48.dp)) {
                    Icon(OutlawIcons.RefreshCw, stringResource(R.string.hci_opencode_reload), tint = c.textSecondary)
                }
                IconButton(onClick = onOpenInBrowser, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(R.string.d7_opencode_open_browser), tint = c.textSecondary)
                }
                Box {
                    IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Outlined.MoreVert, stringResource(R.string.d7_opencode_more), tint = c.textSecondary)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = c.surfaceRaised) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.d7_opencode_open_browser), color = c.textPrimary) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = c.textSecondary) },
                            onClick = { menu = false; onOpenInBrowser() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.d7_opencode_restart), color = c.textPrimary) },
                            leadingIcon = { Icon(Icons.Outlined.RestartAlt, null, tint = c.textSecondary) },
                            onClick = { menu = false; onRestart() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.hci_opencode_stop), color = c.danger) },
                            leadingIcon = { Icon(Icons.Default.Stop, null, tint = c.danger) },
                            onClick = { menu = false; onStop() },
                        )
                    }
                }
            }
        }
        if (loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = c.accent, trackColor = c.surface)
        } else {
            HorizontalDivider(color = c.border)
        }
        Box(Modifier.fillMaxSize()) { content() }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OpenCodeWebView(server: OpenCodeServerState, onStop: () -> Unit, onRestart: () -> Unit) {
    val context = LocalContext.current
    var loading by remember { mutableStateOf(true) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        pendingFileCallback?.onReceiveValue(uris.toTypedArray())
        pendingFileCallback = null
    }
    val url = server.url ?: return
    val password = server.password
    DisposableEffect(url) {
        onDispose {
            pendingFileCallback?.onReceiveValue(null)
            pendingFileCallback = null
        }
    }
    val browserUrl = com.jarves.mh.runtime.OpenCodeWebServer.authenticatedUrl(url, server.username, password)
    OpenCodeRunningChrome(
        address = url.removePrefix("http://").trimEnd('/'),
        loading = loading,
        onReload = { webView?.reload() },
        onOpenInBrowser = {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, browserUrl.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        },
        onRestart = onRestart,
        onStop = onStop,
    ) {
        key(url) { AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    webView = this
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.setSupportMultipleWindows(false)
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            loading = newProgress < 100
                        }

                        override fun onShowFileChooser(
                            view: WebView?,
                            callback: ValueCallback<Array<Uri>>?,
                            params: FileChooserParams?,
                        ): Boolean {
                            pendingFileCallback?.onReceiveValue(null)
                            pendingFileCallback = callback
                            val type = params?.acceptTypes?.firstOrNull { it.isNotBlank() } ?: "*/*"
                            return runCatching { filePicker.launch(type); true }.getOrElse {
                                pendingFileCallback = null
                                false
                            }
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onReceivedHttpAuthRequest(
                            view: WebView?,
                            handler: HttpAuthHandler?,
                            host: String?,
                            realm: String?,
                        ) {
                            if (password != null && (host == "127.0.0.1" || host == "localhost")) {
                                handler?.proceed(server.username, password)
                            } else {
                                handler?.cancel()
                            }
                        }

                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val target = request?.url ?: return true
                            if (target.host == "127.0.0.1" || target.host == "localhost") return false
                            // External links (docs, provider sign-in pages) open in the browser, but only
                            // web links the person actually tapped (AUDIT 07): model output rendered in this
                            // page must not launch intent:/market:/tel: targets or redirect without a gesture.
                            if (target.scheme !in setOf("http", "https") || !request.hasGesture()) return true
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                            return true
                        }
                    }
                    // The UI reads ?auth_token= (base64 "user:password") at boot, strips it from the
                    // address bar and authenticates its own fetch/SSE/WebSocket calls with it. Asset
                    // requests still get a Basic challenge, answered by onReceivedHttpAuthRequest.
                    loadUrl(browserUrl)
                }
            },
            onRelease = { view ->
                view.stopLoading()
                view.destroy()
                webView = null
            },
        ) }
    }
}

