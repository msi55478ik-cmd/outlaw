package com.jarves.mh.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.UriHandler
import com.jarves.mh.ui.v021.viewer.CommentZones
import com.jarves.mh.ui.v021.viewer.ComposerQuotes
import com.jarves.mh.ui.v021.viewer.ViewerContent
import com.jarves.mh.ui.v021.viewer.ViewerLinks
import com.jarves.mh.ui.v021.viewer.ViewerRouting
import com.jarves.mh.ui.v021.viewer.ViewerUriHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** OUTLAW 0.2.1 n°19 and n°23, the pure rules: which links stay in the built-in browser, where a framed area sits. */
class V021VLinksTest {
    @Test fun onlyWebPagesWithAHostOpenInTheApp() {
        for (u in listOf("https://fr.wikipedia.org/wiki/Abidjan", "http://example.com", "  HTTPS://Example.com/a?b=1#c ", "https://[::1]:8080/")) {
            assertEquals(u, ViewerLinks.Route.IN_APP, ViewerLinks.route(u))
        }
        for (u in listOf("mailto:a@b.ci", "tel:+2250700000000", "intent://scan/#Intent;scheme=zxing;end", "file:///sdcard/x.html", "javascript:alert(1)",
            "content://media/1", "data:text/html,hi", "https://", "http:///path", "geo:5.3,-4.0", "outlaw://chat/1", "https://exa mple.com", "")) {
            assertEquals(u, ViewerLinks.Route.SYSTEM, ViewerLinks.route(u))
        }
    }

    @Test fun javaScriptRunsOnlyOnWebPages() {
        assertTrue(ViewerLinks.javaScriptAllowed("https://site.fr"))
        for (u in listOf("file:///data/data/ci.outlaw.harness/x.html", "javascript:void(0)", "data:text/html,<script>1</script>", "content://x/y", "about:blank")) {
            assertFalse(u, ViewerLinks.javaScriptAllowed(u))
            assertFalse(u, ViewerLinks.staysInBrowser(u))
        }
    }

    @Test fun fromTheBrowserOnlyMailPhoneMapAndStoreLeave() {
        for (u in listOf("mailto:a@b.ci", "tel:+225", "sms:+225", "geo:5.3,-4.0", "market://details?id=x")) assertTrue(u, ViewerLinks.leavesToSystem(u))
        for (u in listOf("intent://x#Intent;end", "file:///x", "content://x", "javascript:1", "https://a.ci", "outlaw://x")) assertFalse(u, ViewerLinks.leavesToSystem(u))
    }

    @Test fun theSiteNameIsReadable() {
        assertEquals("example.com", ViewerLinks.host("https://www.Example.com:8080/a?b"))
        assertEquals("site.fr", ViewerLinks.host("https://user:pw@site.fr/x"))
        assertEquals("fr.wikipedia.org", ViewerLinks.host("https://fr.wikipedia.org/wiki/Abidjan"))
        assertEquals("", ViewerLinks.host("mailto:a@b.ci"))
        assertTrue(ViewerLinks.isSecure("https://a.b"))
        assertFalse(ViewerLinks.isSecure("http://a.b"))
    }

    @Test fun theThreadsHandlerSendsWebPagesInAndTheRestToTheSystem() {
        val system = mutableListOf<String>()
        val inApp = mutableListOf<String>()
        val h = ViewerUriHandler(object : UriHandler { override fun openUri(uri: String) { system += uri } }) { inApp += it }
        h.openUri("https://docs.example.com/guide")
        h.openUri("mailto:hello@outlaw.ci")
        h.openUri("tel:+2250700000000")
        assertEquals(listOf("https://docs.example.com/guide"), inApp)
        assertEquals(listOf("mailto:hello@outlaw.ci", "tel:+2250700000000"), system)
    }

    @Test fun aQuoteJoinsTheDraftOnItsOwnParagraphWithoutSending() {
        assertEquals("Sur la capture : trop petit\n", ComposerQuotes.insert("", "Sur la capture : trop petit"))
        assertEquals("Corrige ça\n\nSur la capture : trop petit\n", ComposerQuotes.insert("Corrige ça  ", "Sur la capture : trop petit"))
        assertEquals("Corrige ça", ComposerQuotes.insert("Corrige ça", "   "))
    }

    @Test fun aFramedAreaIsNamedOnAThreeByThreeGrid() {
        assertEquals(CommentZones.Zone.TOP_LEFT, CommentZones.zone(Rect(0.05f, 0.05f, 0.3f, 0.25f)))
        assertEquals(CommentZones.Zone.CENTER, CommentZones.zone(Rect(0.4f, 0.4f, 0.6f, 0.6f)))
        assertEquals(CommentZones.Zone.BOTTOM_RIGHT, CommentZones.zone(Rect(0.7f, 0.8f, 0.95f, 0.98f)))
        assertEquals(CommentZones.Zone.TOP_CENTER, CommentZones.zone(Rect(0.3f, 0.0f, 0.7f, 0.2f)))
        assertEquals(CommentZones.Zone.WHOLE, CommentZones.zone(Rect(0.02f, 0.02f, 0.98f, 0.9f)))
    }

    @Test fun theFrameIsMeasuredOnTheImageNotOnTheScreen() {
        // A 1000 × 500 image in a 400 × 400 box: drawn 400 × 200, from y = 100 to 300.
        val drawn = CommentZones.fitted(1000, 500, 400f, 400f)
        assertEquals(Rect(0f, 100f, 400f, 300f), drawn)
        val r = CommentZones.normalize(Offset(0f, 50f), Offset(100f, 150f), drawn)!!
        assertEquals(0f, r.left, 1e-4f); assertEquals(0f, r.top, 1e-4f); assertEquals(0.25f, r.right, 1e-4f); assertEquals(0.25f, r.bottom, 1e-4f)
        // Dragged backwards, same frame.
        assertEquals(r, CommentZones.normalize(Offset(100f, 150f), Offset(0f, 50f), drawn))
        // A tap is not a frame.
        assertNull(CommentZones.normalize(Offset(10f, 150f), Offset(12f, 152f), drawn))
    }

    @Test fun pdfsOpenInTheReaderImagesKeepTheirLightboxOtherFilesAnotherApp() {
        assertTrue(ViewerRouting.forFile(File("/x/devis.PDF")) is ViewerContent.Pdf)
        assertNull(ViewerRouting.forFile(File("/x/capture.png")))
        assertNull(ViewerRouting.forFile(File("/x/archive.zip")))
    }
}
