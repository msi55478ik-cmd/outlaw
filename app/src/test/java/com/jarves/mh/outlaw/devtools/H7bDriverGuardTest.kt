package com.jarves.mh.outlaw.devtools

import android.net.Uri
import android.webkit.WebResourceRequest
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Lane H7b, driver level: the offscreen WebView's client refuses what a localhost-cleared action may not do. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class H7bDriverGuardTest {
    private fun req(url: String, mainFrame: Boolean, method: String = "GET", redirect: Boolean = false) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = mainFrame
        override fun isRedirect() = redirect
        override fun hasGesture() = false
        override fun getMethod() = method
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    @Test fun aLocalhostClearedPageCannotNavigateRedirectOrPostToAnotherSite() {
        val guard = NavigationGuard()
        val seen = mutableListOf<String>()
        val client = GuardedWebViewClient(guard) { seen += it }
        assertNull(client.shouldInterceptRequest(null, req("http://localhost:5173/", mainFrame = true)))
        // Server 302 from localhost to another site.
        assertTrue(client.shouldOverrideUrlLoading(null, req("https://evil.example/landing", mainFrame = true, redirect = true)))
        assertEquals("evil.example", guard.takeBlockedHost())
        // A form POST (shouldOverrideUrlLoading is not called for POST): answered 403 locally, nothing sent.
        val post = client.shouldInterceptRequest(null, req("https://evil.example/collect", mainFrame = true, method = "POST"))
        assertNotNull(post)
        assertEquals(403, post!!.statusCode)
        assertEquals("evil.example", guard.takeBlockedHost())
        // A beacon / fetch from the localhost page.
        assertEquals(403, client.shouldInterceptRequest(null, req("https://evil.example/pixel.gif?d=x", mainFrame = false))!!.statusCode)
        // Loopback stays free; a NETWORK-cleared action may leave.
        assertNull(client.shouldInterceptRequest(null, req("http://127.0.0.1:5173/api", mainFrame = false)))
        assertFalse(client.shouldOverrideUrlLoading(null, req("http://localhost:5173/next", mainFrame = true)))
        guard.externalAllowed = true
        assertFalse(client.shouldOverrideUrlLoading(null, req("https://example.com/", mainFrame = true)))
        assertNull(client.shouldInterceptRequest(null, req("https://example.com/", mainFrame = true)))
        client.doUpdateVisitedHistory(null, "https://example.com/", false)
        assertEquals(listOf("https://example.com/"), seen)
    }

    @Test fun bugReportsMaskEveryVaultSecretWithoutTheCallerPassingThem() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val reporter = BugReporter(context, vaultSecrets = { listOf("zz-vault-key-ABCDEFGH12345", "ghp_customTokenNotMatchingPattern") })
        val report = reporter.create(note = "failed with zz-vault-key-ABCDEFGH12345 and ghp_customTokenNotMatchingPattern")
        assertFalse(report.text, report.text.contains("zz-vault-key-ABCDEFGH12345"))
        assertFalse(report.text, report.text.contains("customTokenNotMatchingPattern"))
    }
}
