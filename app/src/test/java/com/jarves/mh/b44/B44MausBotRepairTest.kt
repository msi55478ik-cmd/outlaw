package com.jarves.mh.b44

import com.jarves.mh.runtime.mausbot.MausBotServer
import com.jarves.mh.runtime.mausbot.MausBotSignIn
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B4.4 E (Guest's phone 2026-10-29 17:00): MausBot opened on its own « unauthorized: this browser is not signed in »
 * page. The one-time /pair link was used once and forgotten; a new WebView or a restarted server had no way back.
 * Now a new WebView signs in with a fresh single-use link minted with the owner token, and a « not signed in » page
 * of ours re-pairs (twice at most). The lock-down is untouched: no --no-pair, the link only goes to this WebView.
 */
class B44MausBotRepairTest {
    private val base = "http://127.0.0.1:8799/"
    private fun link(code: String) = "http://127.0.0.1:8799/pair#code=$code"

    @Test fun reopenAfterThePairLinkWasUsed_rePairs() = runBlocking {
        var minted = 0
        val signIn = MausBotSignIn(mint = { minted++; link("AB12-CD3$minted") })
        // The screen reopens: the server is still running, its first link was used → a fresh one, never the bare page.
        assertEquals(link("AB12-CD31"), signIn.firstUrl(held = null, base = base))
        // A cookie that did not stick: MausBot's own page says so → signed in again.
        assertEquals(link("AB12-CD32"), signIn.onPage(base, 200, "unauthorized: this browser is not signed in. Open the sign-in link that `openmausbot serve` prints"))
        assertEquals(2, minted)
    }

    @Test fun serverRestarted_rePairs() = runBlocking {
        var server = "old"
        val signIn = MausBotSignIn(mint = { if (server == "new") link("NEW1-CODE") else null })
        // The first open used the held link of the first server: no mint.
        assertEquals(link("OLD1-CODE"), signIn.firstUrl(held = link("OLD1-CODE"), base = base))
        // The server restarts (its sessions are gone): the open WebView gets 401 → a link from the new server.
        server = "new"
        assertEquals(link("NEW1-CODE"), signIn.onPage(base + "api/chats", 401, null))
    }

    @Test fun signedInPagesOtherSitesAndThePairPageAreLeftAlone_andItNeverLoops() = runBlocking {
        var minted = 0
        val signIn = MausBotSignIn(mint = { minted++; link("AB12-CD34") })
        assertNull(signIn.onPage(base, 200, "MausBot"))
        assertNull(signIn.onPage("https://example.com/", 401, "unauthorized"))
        assertNull(signIn.onPage("http://127.0.0.1:9000/", 401, null))
        assertNull(signIn.onPage(link("AB12-CD34"), 401, "unauthorized"))
        assertEquals(0, minted)
        assertTrue(signIn.onPage(base, 401, null) != null)
        assertTrue(signIn.onPage(base, 401, null) != null)
        assertNull("two repairs per screen, then it stops", signIn.onPage(base, 401, null))
        // No server of ours: no link to mint, the base page is what opens.
        assertEquals(base, MausBotSignIn(mint = { null }).firstUrl(null, base))
        assertEquals("unauthorized: x", MausBotSignIn.jsString("\"unauthorized: x\""))
    }

    /**
     * Code review SHOULD 8: one signed-out page reports twice (its 401, then its finished body); it is repaired once.
     * A page that loads signed in gives the next sign-out (a server restarted later) its tries back.
     */
    @Test fun oneSignedOutPageIsRepairedOnce_andASignedInPageResetsTheTries() = runBlocking {
        var minted = 0
        val signIn = MausBotSignIn(mint = { minted++; link("AB12-CD3$minted") })
        // The 401 of the page: handled, and its own finish is not read again.
        assertTrue(signIn.httpError(base, 401))
        assertEquals(link("AB12-CD31"), signIn.onPage(base, 401, null))
        assertFalse("the same load's finish is not a second report", signIn.bodyCheckWanted(base))
        assertEquals(1, minted)
        // A later load of the same page with no HTTP error is read as usual.
        assertTrue(signIn.bodyCheckWanted(base))
        // Neither another site, nor the /pair page, nor a signed-in answer count as an HTTP sign-out.
        assertFalse(signIn.httpError("https://example.com/", 401))
        assertFalse(signIn.httpError(link("X"), 401))
        assertFalse(signIn.httpError(base, 500))
        // Second try, then out of tries: the screen offers « Réessayer ».
        assertEquals(link("AB12-CD32"), signIn.onPage(base, 401, null))
        assertTrue(signIn.exhausted)
        assertNull(signIn.onPage(base, 401, null))
        // Signed in at last: a server restart an hour later is repaired again.
        signIn.signedIn(base)
        assertFalse(signIn.exhausted)
        assertEquals(link("AB12-CD33"), signIn.onPage(base, 401, null))
        // The /pair page itself never resets the tries.
        signIn.onPage(base, 401, null)
        signIn.signedIn(link("AB12-CD34"))
        assertTrue(signIn.exhausted)
    }

    @Test fun aFreshLinkNeedsTheOwnerTokenAndAValidCode() {
        val seen = mutableListOf<Triple<String, String, String?>>()
        val ok = MausBotServer.mintPairUrl(base.trimEnd('/'), "owner-token") { m, u, o -> seen += Triple(m, u, o); 201 to """{"code":"AB12-CD34"}""" }
        assertEquals(link("AB12-CD34"), ok)
        assertEquals(listOf(Triple("POST", "http://127.0.0.1:8799/api/auth/pairing", "owner-token")), seen)
        assertNull(MausBotServer.mintPairUrl(base, "o") { _, _, _ -> 403 to """{"code":"AB12-CD34"}""" })
        assertNull(MausBotServer.mintPairUrl(base, "o") { _, _, _ -> 200 to """{"code":"bad code; rm -rf /"}""" })
        assertNull(MausBotServer.mintPairUrl(base, "o") { _, _, _ -> 200 to "not json" })
    }

    @Test fun theScreenAndTheServerAreWired_andTheLockDownStays() {
        val server = File("src/main/java/com/jarves/mh/runtime/mausbot/MausBotServer.kt").readText()
        assertTrue("the owner token is kept for fresh links", "suspend fun freshPairUrl" in server)
        assertTrue("and forgotten when the server stops", Regex("ownerToken = null").containsMatchIn(server))
        val screen = File("src/main/java/com/jarves/mh/ui/engines/MausBotEngine.kt").readText()
        assertTrue("MausBotSignIn" in screen && "onReceivedHttpError" in screen && "onPageFinished" in screen)
        assertTrue("cookies are flushed once signed in", "CookieManager.getInstance().flush()" in screen)
        assertTrue("the flush runs off the main thread", Regex("Dispatchers\\.IO\\) \\{ runCatching \\{ CookieManager\\.getInstance\\(\\)\\.flush").containsMatchIn(screen))
        for (f in File("src/main/java/com/jarves/mh/runtime/mausbot").listFiles()!! + File("src/main/java/com/jarves/mh/ui/engines/MausBotEngine.kt")) {
            val t = f.readText()
            assertFalse("${f.name}: no logging near the pairing secrets", Regex("\\bLog\\.[a-z]\\(").containsMatchIn(t))
            if (f.name != "MausBotSpec.kt") assertFalse("${f.name}: never an open server", "\"--no-pair\"" in t)
        }
        // The lock-down check itself still refuses --no-pair, and the command we run passes it.
        assertTrue("it == \"--no-pair\"" in File("src/main/java/com/jarves/mh/runtime/mausbot/MausBotSpec.kt").readText())
        assertTrue(com.jarves.mh.runtime.mausbot.MausBotServeSpec.isLockedDown(com.jarves.mh.runtime.mausbot.MausBotServeSpec.create()))
    }
}
