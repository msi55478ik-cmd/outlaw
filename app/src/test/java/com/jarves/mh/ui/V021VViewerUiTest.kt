package com.jarves.mh.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.v021.viewer.ImageCommentScreen
import com.jarves.mh.ui.v021.viewer.LocalComposerQuote
import com.jarves.mh.ui.v021.viewer.LocalResultViewer
import com.jarves.mh.ui.v021.viewer.PdfViewerScreen
import com.jarves.mh.ui.v021.viewer.ReplyViewerScreen
import com.jarves.mh.ui.v021.viewer.V021ViewerHost
import com.jarves.mh.ui.v021.viewer.V021V_COMMENT_ADD_TAG
import com.jarves.mh.ui.v021.viewer.V021V_EXPORT_PDF_TAG
import com.jarves.mh.ui.v021.viewer.V021V_PDF_UNREADABLE_TAG
import com.jarves.mh.ui.v021.viewer.V021V_WEB_PROGRESS_TAG
import com.jarves.mh.ui.v021.viewer.ViewerContent
import com.jarves.mh.ui.v021.viewer.WebPageState
import com.jarves.mh.ui.v021.viewer.WebQuote
import com.jarves.mh.ui.v021.viewer.WebViewerScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.1 n°18, 19, 23: the viewers' chrome and what each control does (the WebView itself is a stand-in here). */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021VViewerUiTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun aReplyFullScreenExportsItsPdfInOneTap() {
        var exported = 0; var closed = 0; var shared = 0
        compose.setContent { ScreenshotFrame(false) { ReplyViewerScreen(V021V_SAMPLE_REPLY, onClose = { closed++ }, onShare = { shared++ }, onExportPdf = { exported++ }) } }
        compose.onNodeWithText("Réponse").assertIsDisplayed()
        compose.onNodeWithText("Plus rapide au démarrage").assertIsDisplayed()
        compose.onNodeWithTag(V021V_EXPORT_PDF_TAG).assertIsDisplayed().performClick()
        compose.onNodeWithText("Exporter en PDF").assertIsDisplayed()
        compose.onNodeWithContentDescription("Partager").performClick()
        compose.onNodeWithContentDescription("Fermer").performClick()
        assertEquals(listOf(1, 1, 1), listOf(exported, shared, closed))
    }

    @Test fun theBrowsersChromeWorksAndBackWaitsForAHistory() {
        val state = WebPageState("https://www.sncf-connect.com/trains").apply { title = "Trains Paris → Lyon"; progress = 0.4f; canGoBack = false; canGoForward = false }
        var out = 0; var cite = 0
        compose.setContent {
            ScreenshotFrame(false) {
                WebViewerScreen(state, onClose = {}, onShare = {}, onOpenOutside = { out++ }, onCite = { cite++ }) { m -> Box(m.testTag("page")) }
            }
        }
        compose.onNodeWithText("Trains Paris → Lyon").assertIsDisplayed()
        compose.onNodeWithText("sncf-connect.com").assertIsDisplayed()
        compose.onNodeWithTag(V021V_WEB_PROGRESS_TAG).assertIsDisplayed()
        compose.onNodeWithContentDescription("Page précédente").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Recharger").assertIsEnabled()
        compose.onNodeWithContentDescription("Ouvrir dans le navigateur").performClick()
        compose.onNodeWithContentDescription("Citer").performClick()
        assertEquals(1, out); assertEquals(1, cite)
        compose.runOnIdle { state.progress = 1f; state.canGoBack = true }
        compose.onNodeWithTag(V021V_WEB_PROGRESS_TAG).assertDoesNotExist()
        compose.onNodeWithContentDescription("Page précédente").assertIsEnabled()
    }

    @Test fun withoutAComposerThereIsNoCite() {
        compose.setContent { ScreenshotFrame(false) { WebViewerScreen(WebPageState("https://a.ci"), onClose = {}, onShare = {}, onOpenOutside = {}, onCite = null) { m -> Box(m) } } }
        compose.onNodeWithContentDescription("Citer").assertDoesNotExist()
    }

    @Test fun aSelectedPassageIsReadBackCleanly() {
        assertEquals("deux mots", WebQuote.decode("\"  deux\\n  mots \""))
        assertEquals("", WebQuote.decode("null"))
        assertEquals("", WebQuote.decode(null))
        assertEquals(WebQuote.MAX, WebQuote.decode("\"" + "a".repeat(2000) + "\"").length)
    }

    @Test fun commentingAnAreaPutsAQuoteInTheComposerWithoutSending() {
        val bmp = android.graphics.Bitmap.createBitmap(400, 800, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
        val added = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) {
                ImageCommentScreen(bmp, "accueil.png", onCancel = {}, onAdd = { added += it }, initialFrame = Rect(0.05f, 0.05f, 0.3f, 0.2f), initialNote = "Le bouton est trop petit")
            }
        }
        compose.onNodeWithText("En haut à gauche").assertIsDisplayed()
        compose.onNodeWithTag(V021V_COMMENT_ADD_TAG).performClick()
        assertEquals(listOf("Sur la capture accueil.png, zone en haut à gauche\u202F: Le bouton est trop petit"), added)
    }

    @Test fun withoutANoteNothingIsAdded() {
        val bmp = android.graphics.Bitmap.createBitmap(400, 400, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
        val added = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) { ImageCommentScreen(bmp, "", onCancel = {}, onAdd = { added += it }, initialFrame = Rect(0f, 0f, 1f, 1f)) }
        }
        compose.onNodeWithTag(V021V_COMMENT_ADD_TAG).assertIsNotEnabled()
        compose.onNodeWithText("Fais glisser pour entourer une zone").assertDoesNotExist()
        assertTrue(added.isEmpty())
    }

    @Test fun aPdfAndroidCannotReadOffersAnotherApp() {
        var other = 0
        compose.setContent { ScreenshotFrame(false) { PdfViewerScreen("devis.pdf", null, onClose = {}, onShare = {}, onOpenWith = { other++ }) } }
        compose.onNodeWithTag(V021V_PDF_UNREADABLE_TAG).assertIsDisplayed()
        compose.onNodeWithText("Ce PDF ne s’ouvre pas ici.").assertIsDisplayed()
        compose.onNodeWithText("Ouvrir avec une autre app").performClick()
        assertEquals(1, other)
    }

    @Test fun insideTheHostWebLinksOpenInTheAppAndOtherLinksKeepTheSystem() {
        val system = mutableListOf<String>()
        var viewer: com.jarves.mh.ui.v021.viewer.ResultViewerState? = null
        var quote: ((String) -> Unit)? = null
        var handler: UriHandler? = null
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides object : UriHandler { override fun openUri(uri: String) { system += uri } }) {
                ScreenshotFrame(false) {
                    V021ViewerHost(onQuote = { }) {
                        viewer = LocalResultViewer.current
                        quote = LocalComposerQuote.current
                        handler = LocalUriHandler.current
                        Text("fil", Modifier.fillMaxSize())
                    }
                }
            }
        }
        compose.runOnIdle {
            handler!!.openUri("mailto:hello@outlaw.ci")
            assertEquals(listOf("mailto:hello@outlaw.ci"), system)
            assertNull(viewer!!.current)
            assertTrue(quote != null)
        }
        // The dialog itself is not driven here (the WebView); only where the link went.
        compose.runOnIdle { viewer!!.open(ViewerContent.Chart(com.jarves.mh.ui.v021.viewer.OutlawCharts.parse("""{"type":"bar","labels":["a"],"values":[1]}""")!!)) }
        compose.runOnIdle { assertTrue(viewer!!.current is ViewerContent.Chart); viewer!!.close() }
        compose.runOnIdle { handler!!.openUri("https://docs.example.com") ; assertEquals(ViewerContent.Web("https://docs.example.com"), viewer!!.current); viewer!!.close() }
    }
}
