package com.jarves.mh.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Outlaw 0.1.1 R11 (Guest's phone, an agent's reply): « ([`fr_light_b44_ui_ask.png`](file:///workspace/quiet-lovelace/ecrans/fr_light_b44_ui_ask.png)) »
 * showed raw — brackets, backticks, the whole file:/// path. A link whose label is inline code is a link; a file link
 * shows the file's name only (tap opens it in Fichiers), never the path.
 */
class Outlaw011CodeLinkTest {
    private fun md(s: String, open: ((String) -> Unit)? = null) =
        buildInlineMarkdown(s, Color.Gray, Color.Black, Color.Blue, rtl = false, onOpenFile = open)

    @Test fun aFileLinkShowsItsNameOnly() {
        val out = md("Voir ([`fr_light_b44_ui_ask.png`](file:///workspace/quiet-lovelace/ecrans/fr_light_b44_ui_ask.png)).")
        val text = out.text.replace("\u2009", "").replace("\u2060", "")
        assertTrue(text, "fr_light_b44_ui_ask.png" in text)
        for (bad in listOf("file:", "/workspace", "`", "[", "]", "quiet-lovelace")) assertFalse("« $bad » in « $text »", bad in text)
        assertEquals("Voir (fr_light_b44_ui_ask.png).", text)
    }

    @Test fun aWorkspacePathLinkOpensInFichiers() {
        val opened = mutableListOf<String>()
        val out = md("Le fichier [rapport](/workspace/demo/docs/rapport.md) est prêt.", open = { opened += it })
        val text = out.text
        assertEquals("Le fichier rapport est prêt.", text)
        val link = out.getLinkAnnotations(0, text.length).single()
        val clickable = link.item as LinkAnnotation.Clickable
        clickable.linkInteractionListener!!.onClick(clickable)
        assertEquals(listOf("/workspace/demo/docs/rapport.md"), opened)
    }

    @Test fun aWebLinkWithACodeLabelIsStillALink() {
        val out = md("Doc : [`npm ci`](https://docs.npmjs.com/cli/ci).")
        val text = out.text.replace("\u2009", "").replace("\u2060", "")
        assertEquals("Doc : npm ci.", text)
        assertTrue(out.getLinkAnnotations(0, out.length).any { (it.item as? LinkAnnotation.Url)?.url == "https://docs.npmjs.com/cli/ci" })
    }
}
