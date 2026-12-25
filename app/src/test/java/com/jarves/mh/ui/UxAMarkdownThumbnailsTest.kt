package com.jarves.mh.ui

import android.graphics.Bitmap
import android.graphics.Color as AColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** UxA A3: image lines in answers — parser, the local-path guard, sampling, and the real composable. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UxAMarkdownThumbnailsTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun parserMakesImageOnlyLinesAnImageRowAndLeavesSentencesAlone() {
        assertEquals(
            listOf(
                MarkdownBlock.Paragraph("Avant"),
                MarkdownBlock.Images(listOf(MarkdownImage("a", "shots/a.png"), MarkdownImage("b", "https://x.dev/b.png"))),
                MarkdownBlock.Paragraph("Voir ![c](c.png) ici"),
            ),
            parseMarkdown("Avant\n![a](shots/a.png)  ![b](https://x.dev/b.png \"titre\")\nVoir ![c](c.png) ici"),
        )
        assertNull(parseImageLine("![a](shots/a.p"))
        assertNull(parseImageLine("![a](a.png) et du texte"))
        val text = "Intro\n\n![a](a.png)\n![b](b.png)\n\nFin"
        val parser = IncrementalMarkdownParser()
        for (i in 1..text.length) assertEquals("prefix $i", parseMarkdown(text.substring(0, i)), parser.parse(text.substring(0, i)))
    }

    @Test
    fun onlyImagesInsideTheProjectAreRead() {
        val root = tmp.newFolder("projet")
        File(root, "shots").mkdirs()
        val inside = File(root, "shots/a.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val outside = tmp.newFile("secret.png")
        File(root, "notes.txt").writeText("x")
        assertEquals(ImageSource.Local(inside.canonicalFile), resolveImageSource("shots/a.png", root))
        assertEquals(ImageSource.Local(inside.canonicalFile), resolveImageSource(inside.path, root))
        assertEquals(ImageSource.Local(inside.canonicalFile), resolveImageSource("file://" + inside.path, root))
        assertEquals(ImageSource.Unavailable, resolveImageSource("../secret.png", root))
        assertEquals(ImageSource.Unavailable, resolveImageSource(outside.path, root))
        assertEquals(ImageSource.Unavailable, resolveImageSource("notes.txt", root))
        assertEquals(ImageSource.Unavailable, resolveImageSource("missing.png", root))
        assertEquals(ImageSource.Unavailable, resolveImageSource("content://media/a.png", root))
        assertEquals(ImageSource.Unavailable, resolveImageSource("javascript:alert(1).png", root))
        assertEquals(ImageSource.Unavailable, resolveImageSource("shots/a.png", null))
        assertEquals(ImageSource.Web("https://x.dev/b.png"), resolveImageSource("https://x.dev/b.png", root))
        assertEquals(1, thumbnailSampleSize(100, 100, 480))
        assertEquals(8, thumbnailSampleSize(4000, 3000, 480))
    }

    private fun writePng(file: File) {
        file.parentFile?.mkdirs()
        val bmp = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).apply { eraseColor(AColor.rgb(30, 120, 200)) }
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun render(markdown: String, root: File) {
        compose.setContent {
            PocketTheme { CompositionLocalProvider(LocalMarkdownImageRoot provides root) { MarkdownText(markdown) } }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("ecran")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun aLocalProjectImageBecomesAThumbnail() {
        val root = tmp.newFolder("p1")
        writePng(File(root, "shots/ecran.png"))
        assertTrue(decodeThumbnail(File(root, "shots/ecran.png"), 320)!!.width <= 640)
        render("![ecran](shots/ecran.png)", root)
        assertEquals(0, compose.onAllNodesWithText("Image introuvable").fetchSemanticsNodes().size)
    }

    @Test
    fun anImageOutsideTheProjectIsNeverRead() {
        val root = tmp.newFolder("p2")
        writePng(File(tmp.root, "ecran.png"))
        render("![ecran](../ecran.png)", root)
        assertEquals(1, compose.onAllNodesWithText("Image introuvable").fetchSemanticsNodes().size)
    }
}
