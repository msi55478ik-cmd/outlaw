package com.jarves.mh.b44

import com.jarves.mh.model.ChatMessage
import com.jarves.mh.ui.share.ConversationExport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B4.4 gap #10 (GAPS.md: « CLI chats cannot be exported »): « Partager » on any chat, any engine, gives readable text,
 * Markdown or a PDF through Android's share sheet. Keys and secret-looking values are masked; the welcome line,
 * Outlaw's own automatic lines and empty answers are left out; who spoke is said on every turn.
 */
class B44ShareConversationTest {
    private val labels = ConversationExport.Labels(you = "Toi", agent = "Jules")
    private val messages = listOf(
        ChatMessage(fromUser = false, text = "Bonjour", welcome = true),
        ChatMessage(fromUser = true, text = "Ajoute le panier, ma clé est sk-ant-api03-ABCDEFGHIJKLMNOPQRSTUVWXYZ012345"),
        ChatMessage(fromUser = false, text = "C’est fait :\n\n```kotlin\nval panier = Panier()\n```"),
        ChatMessage(fromUser = true, text = "Vérification automatique", auto = true),
        ChatMessage(fromUser = false, text = "   "),
        ChatMessage(fromUser = true, text = "token=abc123secretvalue merci"),
    )

    @Test fun markdownSaysWhoSpokeAndKeepsCode() {
        val md = ConversationExport.markdown("Boutique", ConversationExport.lines(messages, labels))
        assertTrue(md, md.startsWith("# Boutique\n"))
        assertTrue(md, "**Toi**" in md && "**Jules**" in md)
        assertTrue("code blocks survive", "```kotlin\nval panier = Panier()\n```" in md)
        assertFalse("no welcome line", "Bonjour" in md)
        assertFalse("no automatic line", "Vérification automatique" in md)
    }

    @Test fun secretsAreMaskedInEveryFormat() {
        val lines = ConversationExport.lines(messages, labels)
        for (out in listOf(ConversationExport.markdown("t", lines), ConversationExport.text("t", lines))) {
            assertFalse(out, "ABCDEFGHIJKLMNOPQRSTUVWXYZ" in out)
            assertFalse(out, "abc123secretvalue" in out)
        }
    }

    @Test fun plainTextHasNoMarkdownMarks() {
        val txt = ConversationExport.text("Boutique", ConversationExport.lines(messages, labels))
        assertTrue(txt, txt.startsWith("Boutique\n"))
        assertTrue(txt, "Toi :" in txt.replace('\u202F', ' ').replace('\u00A0', ' ') || "Toi:" in txt)
        assertFalse(txt, "**" in txt)
    }

    @Test fun theOrderAndTheTurnsAreKept() {
        val lines = ConversationExport.lines(messages, labels)
        assertEquals(listOf(true, false, true), lines.map { it.fromUser })
    }

    @Test fun fileNamesAreSafe() {
        assertEquals("Boutique-Wave.md", ConversationExport.fileName("Boutique / Wave", ConversationExport.Format.MARKDOWN))
        assertEquals("conversation.pdf", ConversationExport.fileName("   ", ConversationExport.Format.PDF))
        assertEquals("a.txt", ConversationExport.fileName("a", ConversationExport.Format.TEXT))
    }

    @Test fun everyChatHasAShareEntry() {
        val ws = File("src/main/java/com/jarves/mh/ui/WorkspaceScreen.kt").readText()
        assertTrue("the chat menu offers Partager", "ConversationShare" in ws)
        val paths = File("src/main/res/xml/file_paths.xml").readText()
        assertTrue("the export folder is shared through the FileProvider", "conversation-export" in paths)
    }
}
