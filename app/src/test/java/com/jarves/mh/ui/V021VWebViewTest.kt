package com.jarves.mh.ui

import android.net.Uri
import android.webkit.WebResourceRequest
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.v021.viewer.BuiltInWebView
import com.jarves.mh.ui.v021.viewer.WebPageState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** OUTLAW 0.2.1 n°19: the built-in browser's real WebView is locked down (no files, no bridge), and other addresses leave. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021VWebViewTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun request(url: String, gesture: Boolean = true) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame(): Boolean = true
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = gesture
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
    }

    @Test fun thePageLoadsLockedDownAndOtherAddressesLeaveToTheSystem() {
        val state = WebPageState("https://fr.wikipedia.org/wiki/Abidjan")
        val left = mutableListOf<String>()
        compose.setContent { BuiltInWebView(state, onLeave = { left += it }) }
        compose.waitForIdle()
        val view = state.view
        assertNotNull(view)
        view!!
        assertEquals("https://fr.wikipedia.org/wiki/Abidjan", shadowOf(view).lastLoadedUrl)
        assertTrue(view.settings.javaScriptEnabled)
        assertFalse(view.settings.allowFileAccess)
        assertFalse(view.settings.allowContentAccess)
        val client = view.webViewClient
        assertFalse(client.shouldOverrideUrlLoading(view, request("https://fr.wikipedia.org/wiki/Yamoussoukro")))
        assertTrue(client.shouldOverrideUrlLoading(view, request("mailto:hello@outlaw.ci")))
        assertTrue(client.shouldOverrideUrlLoading(view, request("intent://x#Intent;end", gesture = false)))
        assertTrue(client.shouldOverrideUrlLoading(view, request("file:///data/data/ci.outlaw.harness/shared_prefs/x.xml")))
        // Only the person's own tap on a mail, phone or map address leaves the app; never a file or an intent:.
        assertEquals(listOf("mailto:hello@outlaw.ci"), left)
        client.onPageStarted(view, "javascript:alert(1)", null)
        assertFalse(view.settings.javaScriptEnabled)
    }
}
