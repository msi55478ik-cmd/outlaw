package com.jarves.mh.ui.engines

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jarves.mh.outlaw.tool.mcp.McpDestination
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** ENG-R: Rakazo (serveur distant) — address rules via the shared MCP validator, WebView navigation, forget, default off, « Tester ». */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RakazoEngineTest {
    private val public = { _: String -> listOf(InetAddress.getByName("93.184.215.14")) }
    private val never = { h: String -> throw AssertionError("no lookup expected for $h") }
    private fun at(ip: String) = { _: String -> listOf(InetAddress.getByName(ip)) }
    private val url = "https://rakazo.example.com"

    @Test fun httpRefusedWithoutLookup() {
        assertEquals(RakazoCheck.Refused(RakazoRefusal.NOT_HTTPS), RakazoUrl.check("http://rakazo.example.com", never))
        assertEquals(RakazoCheck.Refused(RakazoRefusal.NOT_HTTPS), RakazoUrl.check("ftp://rakazo.example.com", never))
        assertEquals(RakazoCheck.Refused(RakazoRefusal.INVALID), RakazoUrl.check("https://user:pw@rakazo.example.com", never))
    }

    @Test fun privateLoopbackAndInvalidRefused() {
        for (ip in listOf("10.0.0.5", "192.168.1.20", "127.0.0.1", "169.254.1.1", "100.64.0.1", "::1", "fd00::1", "64:ff9b::a00:5")) {
            assertEquals(ip, RakazoCheck.Refused(RakazoRefusal.PRIVATE), RakazoUrl.check(url, at(ip)))
        }
        assertEquals(RakazoCheck.Refused(RakazoRefusal.UNRESOLVABLE), RakazoUrl.check("https://rakazo.invalid", never))
        assertEquals(RakazoCheck.Refused(RakazoRefusal.UNRESOLVABLE), RakazoUrl.check(url) { throw UnknownHostException(it) })
    }

    @Test fun publicAcceptedAndBareHostGetsHttps() {
        val ok = RakazoUrl.check("  rakazo.example.com:8443/app ", public) as RakazoCheck.Ok
        assertEquals("https://rakazo.example.com:8443/app", ok.url)
        assertEquals("https://rakazo.example.com:8443", ok.origin)
        assertEquals("https://rakazo.example.com", RakazoUrl.origin("https://Rakazo.Example.com:443/x?y#z"))
    }

    /** The default resolver IS McpDestination's: the same validator as a remote MCP server, not a copy. */
    @Test fun usesTheSharedMcpValidator() {
        val saved = McpDestination.resolver
        try {
            McpDestination.resolver = { listOf(InetAddress.getByName("10.1.2.3")) }
            assertEquals(RakazoCheck.Refused(RakazoRefusal.PRIVATE), RakazoUrl.check(url))
        } finally {
            McpDestination.resolver = saved
        }
    }

    @Test fun offOriginNavigationGoesExternal() {
        val o = "https://rakazo.example.com"
        assertEquals(RakazoNav.STAY, RakazoWebPolicy.decide(o, "https://rakazo.example.com/projects/1"))
        assertEquals(RakazoNav.STAY, RakazoWebPolicy.decide(o, "https://rakazo.example.com:443/"))
        assertEquals(RakazoNav.EXTERNAL, RakazoWebPolicy.decide(o, "https://github.com/elie222/rakazo"))
        assertEquals(RakazoNav.EXTERNAL, RakazoWebPolicy.decide(o, "http://rakazo.example.com/"))
        assertEquals(RakazoNav.EXTERNAL, RakazoWebPolicy.decide(o, "https://rakazo.example.com:8443/"))
        assertEquals(RakazoNav.EXTERNAL, RakazoWebPolicy.decide(o, "https://evil.rakazo.example.com/"))
        assertEquals(RakazoNav.BLOCK, RakazoWebPolicy.decide(o, "https://github.com/", mainFrame = false))
        for (u in listOf("file:///sdcard/x", "content://x/y", "javascript:alert(1)", "intent://x#Intent;end", "data:text/html,hi")) {
            assertEquals(u, RakazoNav.BLOCK, RakazoWebPolicy.decide(o, u))
        }
    }

    @Test fun forgetClearsUrlAndThatOriginsData() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        RakazoPrefs.setUrl(context, "https://rakazo.example.com:8443/app")
        val cleared = mutableListOf<String>()
        RakazoForget.forget(context, object : RakazoSiteData { override fun clear(origin: String) { cleared += origin } })
        assertNull(RakazoPrefs.url(context))
        assertEquals(listOf("https://rakazo.example.com:8443"), cleared)
        val lines = RakazoForget.expiring("sid=1; __Host-csrf=2", "rakazo.example.com")
        assertEquals(3, lines.size)
        assertTrue(lines.all { it.contains("Max-Age=0") && it.contains("Secure") && it.contains("Path=/") })
        assertTrue(lines.none { it.startsWith("__Host-") && it.contains("Domain=") })
    }

    @Test fun offByDefault() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(RakazoPrefs.enabled(context))
        assertFalse(RakazoUi().enabled)
        assertFalse(RakazoGates.canTest(false, url, testing = false))
        assertFalse(RakazoGates.canOpen(false, url, testing = false))
        assertTrue(RakazoGates.canOpen(true, url, testing = false))
        assertFalse(RakazoGates.canOpen(true, "http://rakazo.example.com", testing = false))
    }

    @Test fun testerOnceAtATime() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val t = RakazoTester { calls.incrementAndGet(); gate.await(); RakazoTestResult.Ok(200, login = false) }
        val scope = CoroutineScope(Dispatchers.Default)
        assertTrue(t.test(scope, url))
        assertFalse("a second tap while testing starts nothing", t.test(scope, url))
        assertTrue(t.state.value.testing)
        gate.complete(Unit)
        withTimeout(5_000) { t.state.first { !it.testing } }
        assertEquals(1, calls.get())
        assertEquals(RakazoTestResult.Ok(200, login = false), t.state.value.result)
    }

    @Test fun cancelOnLeaveClearsTesting() = runBlocking {
        val t = RakazoTester { awaitCancellation() }
        val scope = CoroutineScope(Dispatchers.Default)
        assertTrue(t.test(scope, url))
        t.cancel()
        withTimeout(5_000) { t.state.first { !it.testing } }
        assertNull(t.state.value.result)
        assertTrue("a new test can start after leaving", t.test(scope, url))
        t.cancel()
    }

    @Test fun cancelBeforeDispatchStillClearsTesting() {
        val stuck = Executor { }.asCoroutineDispatcher()
        val t = RakazoTester { RakazoTestResult.Unreachable }
        assertTrue(t.test(CoroutineScope(stuck), url))
        t.cancel()
        assertFalse(t.state.value.testing)
    }

    @Test fun probeClassifies() {
        assertEquals(RakazoTestResult.Ok(200, false), RakazoProbe.classify(200))
        assertEquals(RakazoTestResult.Ok(302, false), RakazoProbe.classify(302))
        assertEquals(RakazoTestResult.Ok(401, true), RakazoProbe.classify(401))
        assertEquals(RakazoTestResult.Http(502), RakazoProbe.classify(502))
        assertEquals(RakazoTestResult.Refused(RakazoRefusal.NOT_HTTPS), RakazoProbe.run("http://rakazo.example.com"))
    }

    /** RV-ENGR MUST-1: the real probe blocks (DNS/sockets ignore cancellation); leaving must free « Tester » at once. */
    @Test fun cancelWhileBlockingProbeClearsTestingAtOnce() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val tester = RakazoTester { withContext(Dispatchers.IO) { entered.countDown(); release.await(10, TimeUnit.SECONDS); RakazoTestResult.Ok(200, login = false) } }
        val scope = CoroutineScope(Dispatchers.Default)
        var okCalled = false
        try {
            assertTrue(tester.test(scope, "https://rakazo.example.com") { okCalled = true })
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            tester.cancel()
            assertFalse("« testing » must clear before the blocking probe returns", tester.state.value.testing)
        } finally {
            release.countDown()
        }
        Thread.sleep(300)
        assertNull("a cancelled run's late result is dropped", tester.state.value.result)
        assertFalse(okCalled)
        assertFalse(tester.state.value.testing)
        scope.cancel()
    }

    /** DR-ENGR S1: after editing the field, « Ouvrir » does not open the old saved server. */
    @Test fun openNeedsTheFieldToShowTheSavedServer() {
        val url = "https://rakazo.example.com"
        assertTrue(RakazoGates.canOpen(true, url, testing = false, draft = url))
        assertTrue(RakazoGates.canOpen(true, url, testing = false, draft = "  rakazo.example.com "))
        assertFalse(RakazoGates.canOpen(true, url, testing = false, draft = "https://autre.example.com"))
        assertFalse(RakazoGates.canOpen(true, url, testing = false, draft = ""))
    }

    /** RV-ENGR SHOULD-1: main-frame loads that skip shouldOverrideUrlLoading (form POST, redirects) are bounced too. */
    @Test fun mainFrameBackstopAndFrameBlock() {
        val o = "https://rakazo.example.com"
        assertEquals(RakazoNav.STAY, RakazoWebPolicy.backstop(o, "https://rakazo.example.com/login"))
        assertEquals(RakazoNav.STAY, RakazoWebPolicy.backstop(o, "about:blank"))
        assertEquals(RakazoNav.EXTERNAL, RakazoWebPolicy.backstop(o, "https://evil.example.net/post"))
        assertEquals(RakazoNav.BLOCK, RakazoWebPolicy.backstop(o, "data:text/html,hi"))
        assertEquals(RakazoNav.BLOCK, RakazoWebPolicy.backstop(o, "file:///sdcard/x.html"))
        assertTrue(RakazoWebPolicy.blockFrame(o, "https://evil.example.net/f", false, mapOf("sec-fetch-dest" to "iframe")))
        assertFalse(RakazoWebPolicy.blockFrame(o, "https://rakazo.example.com/f", false, mapOf("Sec-Fetch-Dest" to "iframe")))
        assertFalse(RakazoWebPolicy.blockFrame(o, "https://cdn.example.net/app.js", false, mapOf("Sec-Fetch-Dest" to "script")))
        assertFalse(RakazoWebPolicy.blockFrame(o, "https://evil.example.net/", true, mapOf("Sec-Fetch-Dest" to "document")))
    }
}
