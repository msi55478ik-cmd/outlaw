package com.jarves.mh.ui.webapp

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.io.File

/**
 * Outlaw 0.2 item 4: a web app made in Outlaw, full screen, opened from its home-screen shortcut. It reads only its own
 * folder (served under its own origin, so each app keeps its own localStorage) and never reaches the internet.
 */
class WebAppActivity : Activity() {
    private var webView: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val projectId = intent.getStringExtra(EXTRA_PROJECT).orEmpty()
        val root = WebAppShortcut.workspaceFor(this, projectId)
        if (root == null) {
            finish()
            return
        }
        val title = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }
        if (title != null) {
            @Suppress("DEPRECATION")
            setTaskDescription(ActivityManager.TaskDescription(title))
        }
        val host = "${projectId.lowercase()}.$HOST_SUFFIX"
        val view = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = AppFilesClient(root, host)
        }
        webView = view
        setContentView(view)
        if (savedInstanceState == null || !view.restoreStateCompat(savedInstanceState)) view.loadUrl("https://$host/")
    }

    private fun WebView.restoreStateCompat(state: Bundle): Boolean = runCatching { restoreState(state) != null }.getOrDefault(false)

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView?.saveState(outState)
    }

    @Deprecated("Activity back", ReplaceWith(""))
    override fun onBackPressed() {
        val view = webView
        if (view != null && view.canGoBack()) view.goBack() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onDestroy() {
        webView?.destroy()
        webView = null
        super.onDestroy()
    }

    private class AppFilesClient(private val root: File, private val host: String) : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.url.host != host

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val url = request.url
            if (url.scheme != "https" || url.host != host) return blocked()
            val file = WebAppFiles.resolve(root, url.path.orEmpty()) ?: return WebResourceResponse(
                "text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)),
            )
            val mime = WebAppFiles.mime(file.name)
            val charset = if (mime.startsWith("text/") || mime.endsWith("json") || mime.endsWith("javascript")) "utf-8" else null
            return WebResourceResponse(mime, charset, 200, "OK", mapOf("Cache-Control" to "no-store"), file.inputStream())
        }

        private fun blocked() = WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    companion object {
        const val EXTRA_PROJECT = "com.jarves.mh.webapp.PROJECT"
        const val EXTRA_TITLE = "com.jarves.mh.webapp.TITLE"
        private const val HOST_SUFFIX = "app.outlaw.local"
    }
}
