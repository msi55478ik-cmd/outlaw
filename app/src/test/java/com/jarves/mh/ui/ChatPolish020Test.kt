package com.jarves.mh.ui

import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.outlaw.agents.AgentCards
import com.jarves.mh.outlaw.devtools.BrowserTool
import com.jarves.mh.ui.obsidian.FileType
import com.jarves.mh.ui.obsidian.ProotBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.0 lot P: copy keeps the Markdown, tables copy and open full screen, file cards, path links, PDF, short replies. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ChatPolish020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun copyKeepsTitlesListsLinksButNotHiddenCards() {
        val md = "# Plan\n\n- **un**\n- [lien](https://ex.fr)\n\n```outlaw-task\n{\"title\":\"x\"}\n```\n\nFin."
        assertEquals("# Plan\n\n- **un**\n- [lien](https://ex.fr)\n\nFin.", CopyText.forClipboard(md))
        assertEquals("```kotlin\nval a = 1\n```", CopyText.forClipboard("```kotlin\nval a = 1\n```"))
    }

    @Test fun tableCopiesAsMarkdownAndOpensFullScreen() {
        var copied: String? = null
        val fake = object : ClipboardManager {
            override fun getText() = copied?.let { androidx.compose.ui.text.AnnotatedString(it) }
            override fun setText(annotatedString: androidx.compose.ui.text.AnnotatedString) { copied = annotatedString.text }
        }
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.runtime.CompositionLocalProvider(LocalClipboardManager provides fake) {
                    MarkdownText("| Ville | Prix |\n|---|---:|\n| Lyon | 12 € |\n| Nice | 9 € |")
                }
            }
        }
        compose.onNodeWithTag(TABLE_COPY_TAG).performClick()
        assertEquals("| Ville | Prix |\n| --- | ---: |\n| Lyon | 12 € |\n| Nice | 9 € |", copied)
        compose.onNodeWithTag(TABLE_CONTAINER_TAG).performClick()
        compose.onNodeWithTag(TABLE_FULLSCREEN_TAG).assertExists()
    }

    @Test fun fileCardsSayTheirType() {
        assertEquals(FileType.PDF, FileType.of("Rapport.PDF"))
        assertEquals(FileType.SHEET, FileType.of("ventes.xlsx"))
        assertEquals(FileType.ARCHIVE, FileType.of("site.zip"))
        assertEquals(FileType.TEXT, FileType.of("notes.md"))
        assertEquals(FileType.OTHER, FileType.of("Makefile"))
    }

    @Test fun projectPathsBecomeLinksOthersDoNot() {
        assertEquals("Écrit dans [out/rapport.pdf](/workspace/site/out/rapport.pdf).", ProotBridge.linkGuestPaths("Écrit dans /workspace/site/out/rapport.pdf."))
        assertEquals("`/workspace/site/a.txt`", ProotBridge.linkGuestPaths("`/workspace/site/a.txt`"))
        assertEquals("voir /root/.ssh/id_ed25519.pub", ProotBridge.linkGuestPaths("voir /root/.ssh/id_ed25519.pub"))
        assertEquals("[a](/workspace/site/a.md)", ProotBridge.linkGuestPaths("[a](/workspace/site/a.md)"))
        // The tap refuses anything outside the open project.
        assertEquals(null, workspaceRelativePath("/workspace/autre/secret.txt", "site"))
        assertEquals(null, workspaceRelativePath("/workspace/site/../autre/x.txt", "site"))
        assertEquals("out/rapport.pdf", workspaceRelativePath("/workspace/site/out/rapport.pdf", "site"))
    }

    @Test fun attachmentsReorderAndHeicBecomesJpeg() {
        val a = ChatAttachment(id = "a", displayName = "a", relativePath = "a", mimeType = "image/png", sizeBytes = 1)
        val b = a.copy(id = "b"); val c = a.copy(id = "c")
        assertEquals(listOf("c", "a", "b"), AttachmentOrder.move(listOf(a, b, c), "c", Int.MIN_VALUE).map { it.id })
        assertEquals(listOf("b", "a", "c"), AttachmentOrder.move(listOf(a, b, c), "a", 1).map { it.id })
        assertEquals(listOf("a", "b", "c"), AttachmentOrder.move(listOf(a, b, c), "c", 1).map { it.id })
        assertTrue(HeicConvert.isHeic("IMG_0001.HEIC", "application/octet-stream"))
        assertTrue(HeicConvert.isHeic("photo", "image/heif"))
        assertFalse(HeicConvert.isHeic("photo.jpg", "image/jpeg"))
        assertEquals("IMG_0001.jpg", HeicConvert.jpegName("IMG_0001.HEIC"))
    }

    @Test fun pdfOfAPageIsANewProjectFileBehindTheUsualApproval() {
        assertTrue("pdf" in BrowserTool.ACTIONS)
        assertEquals("meteo-a-paris-lundi.pdf", BrowserTool.pdfName("Météo à Paris — Lundi"))
        assertEquals("page.pdf", BrowserTool.pdfName("../../"))
        val src = listOf(java.io.File("src/main"), java.io.File("app/src/main")).first { it.isDirectory }
        val tool = java.io.File(src, "java/com/jarves/mh/outlaw/devtools/BrowserTool.kt").readText()
        // never a READ action: saving a page asks like any page action
        assertFalse(Regex("READ_ACTIONS = setOf\\([^)]*\"pdf\"").containsMatchIn(tool))
    }

    @Test fun agentsAnswerShort() {
        val hints = AgentCards.briefHints(emptyList())
        assertTrue(hints.startsWith(AgentCards.SHORT_REPLY))
        assertTrue(hints.contains("jamais de pavé"))
    }
}
