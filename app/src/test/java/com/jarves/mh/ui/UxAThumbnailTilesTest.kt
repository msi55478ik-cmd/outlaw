package com.jarves.mh.ui

import android.graphics.Bitmap
import android.graphics.Color as AColor
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.theme.PocketTheme
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** DR-UXA MUST 6: the real tiles — site on web tiles, an inert missing tile, a real decoded thumbnail. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UxAThumbnailTilesTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun siteOfAWebImage() {
        assertEquals("outlaw.sites.tab.bot", webImageDomain("https://www.outlaw.sites.tab.bot/shots/home.png"))
        assertEquals("x.dev", webImageDomain("http://x.dev/b.png"))
        assertEquals("", webImageDomain("pas une url"))
    }

    @Test
    fun onlyTheWebTileIsTappableAndTheMissingTileIsInert() {
        val web = thumbnailLook(ThumbnailKind.Web)
        val missing = thumbnailLook(ThumbnailKind.Missing)
        assertTrue(web.tappable && web.filled)
        assertEquals(com.jarves.mh.ui.design.OutlawIcons.Globe, web.glyph)
        assertFalse(missing.tappable || missing.filled)
        assertEquals(Icons.Outlined.BrokenImage, missing.glyph)
        assertFalse(thumbnailLook(ThumbnailKind.Loading).tappable)
    }

    @Test
    fun theMissingTileHasNoClickAndTheWebTileHasOne() {
        val root = tmp.newFolder("p")
        compose.setContent {
            PocketTheme {
                CompositionLocalProvider(LocalMarkdownImageRoot provides root, LocalThumbnailDecodeContext provides Dispatchers.Unconfined) {
                    MarkdownText("![absent](captures/absent.png) ![web](https://x.dev/w.png)")
                }
            }
        }
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithText("Image introuvable").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodes(hasContentDescription("absent").and(hasClickAction())).fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodes(hasContentDescription("web").and(hasClickAction())).fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithText("x.dev").fetchSemanticsNodes().size)
    }

    @Test
    fun aLocalImageIsDecodedInTheGivenContext() {
        val root = tmp.newFolder("q")
        val file = File(root, "captures/ecran.png").apply { parentFile?.mkdirs() }
        val bmp = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).apply { eraseColor(AColor.rgb(30, 120, 200)) }
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        compose.setContent {
            PocketTheme {
                CompositionLocalProvider(LocalMarkdownImageRoot provides root, LocalThumbnailDecodeContext provides Dispatchers.Unconfined) {
                    MarkdownText("![ecran](captures/ecran.png)")
                }
            }
        }
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodes(hasContentDescription("ecran")).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Image introuvable").fetchSemanticsNodes().size)
    }
}
