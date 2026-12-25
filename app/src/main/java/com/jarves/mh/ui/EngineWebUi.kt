package com.jarves.mh.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.jarves.mh.R
import com.jarves.mh.runtime.DshWebFailure
import com.jarves.mh.runtime.DshWebState
import com.jarves.mh.runtime.DshWebStatus
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * UXV1 (D-UXV1-2): an engine's own interface, full height, one tap from the Agents tab — OpenCode's (the existing
 * [OpenCodeTab]) or DeepSeek Harness's ([DshWebTab]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EngineWebUiSheet(
    state: AppUiState,
    viewModel: MainViewModel,
    engine: EngineId,
    projectId: String?,
    onDismiss: () -> Unit,
    onOpenProjectMode: ((String) -> Unit)? = null,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().fillMaxHeight(0.94f)) {
            if (engine == EngineId.DEEPSEEK) {
                val dsh by com.jarves.mh.runtime.DshWebServer.state.collectAsState()
                DshWebTab(
                    state = dsh,
                    projectId = projectId,
                    onStart = { viewModel.tools.startDshWeb(projectId) },
                    onStop = { viewModel.tools.stopDshWeb() },
                    onOpenProjectMode = onOpenProjectMode?.let { open -> { id: String -> onDismiss(); open(id) } },
                )
            } else if (state.activeProject == null) {
                OpenCodeStatePane(
                    icon = OutlawIcons.Globe,
                    title = stringResource(R.string.uxv1_web_need_project_title),
                    body = stringResource(R.string.uxv1_web_need_project_body),
                )
            } else {
                OpenCodeTab(
                    installed = state.openCodeInstalled,
                    installing = state.openCodeInstalling,
                    installProgress = state.openCodeInstallProgress,
                    installMessage = state.openCodeInstallMessage,
                    installBytes = state.openCodeInstallBytes,
                    server = state.openCodeServer,
                    activeProjectId = state.activeProject.id,
                    onInstall = viewModel.tools::installOpenCode,
                    onStart = viewModel.tools::startOpenCodeServer,
                    onStop = viewModel.tools::stopOpenCodeServer,
                )
            }
        }
    }
}

internal const val DSH_WEB_TAG = "dsh-web"

/** Every state of DeepSeek Harness's interface: refused (with the reason), starting, running (its web app), failed. */
@Composable
internal fun DshWebTab(
    state: DshWebState,
    projectId: String?,
    onStart: () -> Unit,
    onStop: () -> Unit,
    /** v23-int (decision 3c): opens this project's level in Réglages › Approbations; null = no way there, no button. */
    onOpenProjectMode: ((String) -> Unit)? = null,
) {
    // Start once when the sheet opens for this project; a refusal or a manual stop waits for « Réessayer ».
    LaunchedEffect(projectId) {
        com.jarves.mh.runtime.DshWebServer.checkAlive()
        if (state.status == DshWebStatus.STOPPED || state.projectId != projectId) onStart()
    }
    val c = OutlawTheme.colors
    when {
        state.status == DshWebStatus.RUNNING && state.url != null && state.projectId == projectId -> DshWebView(state.url, onStop)
        state.status == DshWebStatus.FAILED -> {
            val (title, body) = when (state.failure) {
                DshWebFailure.NOT_INSTALLED -> R.string.uxv1_dsh_not_installed_title to R.string.uxv1_dsh_not_installed_body
                DshWebFailure.NO_PROJECT -> R.string.uxv1_web_need_project_title to null // one line, like NOT_AUTO (critic F1 R3 S-R3-1)
                DshWebFailure.NOT_AUTO -> R.string.uxv1_dsh_not_auto_title to null // one line, the level to pick (critic F1 S-R2-3)
                else -> R.string.uxv1_dsh_failed_title to R.string.uxv1_dsh_failed_body
            }
            OpenCodeStatePane(
                icon = Icons.Outlined.ErrorOutline,
                tone = if (state.failure == DshWebFailure.NOT_AUTO || state.failure == DshWebFailure.NO_PROJECT) c.textSecondary else c.danger,
                title = stringResource(title),
                body = body?.let { stringResource(it) },
                // v23-int (decision 3c, F3 S-R2-1): retrying cannot change the project's level, so the wrong-level pane's one
                // button opens that level — or, with no way there, the pane has no button (no dead affordance).
                primary = if (state.failure == DshWebFailure.NOT_AUTO) {
                    if (onOpenProjectMode != null && projectId != null) stringResource(R.string.v23_dsh_project_mode) to { onOpenProjectMode(projectId) } else null
                } else {
                    stringResource(R.string.action_retry) to onStart
                },
                detail = state.detail,
            )
        }
        else -> OpenCodeStatePane(
            icon = OutlawIcons.Globe,
            title = stringResource(R.string.uxv1_dsh_starting),
            body = stringResource(R.string.uxv1_dsh_starting_body),
            loading = true,
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun DshWebView(url: String, onStop: () -> Unit) {
    val context = LocalContext.current
    val c = OutlawTheme.colors
    var loading by remember { mutableStateOf(true) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    val address = url.removePrefix("http://").substringBefore('/')
    Column(Modifier.fillMaxSize().imePadding().testTag(DSH_WEB_TAG)) {
        Surface(color = c.surface) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = Space.s4, end = Space.s1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.uxv1_hub_dsh_web), style = MaterialTheme.typography.titleSmall, color = c.textPrimary, maxLines = 1)
                    Text(stringResource(R.string.uxv1_dsh_running, address), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1)
                }
                IconButton(onClick = { webView?.reload() }) { Icon(OutlawIcons.RefreshCw, stringResource(R.string.uxv1_web_reload), tint = c.textPrimary) }
                IconButton(onClick = onStop) { Icon(Icons.Outlined.StopCircle, stringResource(R.string.uxv1_web_stop), tint = c.textPrimary) }
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.accent, trackColor = c.border)
        key(url) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    CookieManager.getInstance().setAcceptCookie(true)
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
                            override fun onProgressChanged(view: WebView?, newProgress: Int) { loading = newProgress < 100 }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val target = request?.url ?: return true
                                if (target.host == "127.0.0.1" || target.host == "localhost") return false
                                // Same rule as OpenCode (AUDIT 07): only a tapped web link leaves, to the browser.
                                if (target.scheme !in setOf("http", "https") || !request.hasGesture()) return true
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                return true
                            }
                        }
                        loadUrl(url)
                    }
                },
            )
        }
    }
}
