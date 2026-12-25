package com.jarves.mh.ui.obsidian

import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.smartui.SmartUi
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 0.2.2 B3 (V22MediaRegistryGuardTest red after the merge): the local pictures of an « images » widget are planned by
 * the registry like every other media of the turn — never the person's own attachment, never decoded inside the widget.
 */
class V022B3WidgetImagesRegistryTest {
    private val photo = ChatAttachment(displayName = "photo.png", relativePath = "attachments/chat-1/photo.png", mimeType = "image/png", sizeBytes = 2048)
    private val ui = "```outlaw-ui\n" +
        "{\"v\":1,\"type\":\"images\",\"images\":[{\"src\":\"shots/home.png\",\"caption\":\"Accueil\"},{\"src\":\"attachments/chat-1/photo.png\"},\"https://example.com/a.jpg\"]}\n```"

    @Test fun theWidgetNamesItsLocalPicturesOnly() {
        assertEquals(listOf("shots/home.png", "attachments/chat-1/photo.png"), SmartUi.localImagesIn("Voici :\n$ui"))
        assertEquals(emptyList<String>(), SmartUi.localImagesIn("rien ici"))
    }

    @Test fun theRegistryPlansThemWithoutThePersonsOwnPicture() {
        val answer = ChatMessage(fromUser = false, text = "Voici les écrans :\n$ui")
        val messages = listOf(ChatMessage(fromUser = true, text = "Montre", attachments = listOf(photo)), answer)
        val plan = TurnMediaRegistry.plan(messages, ChatMediaB2.inputsOf(messages), { it })
        assertEquals(listOf("shots/home.png"), plan[answer.id].strip)
    }

    @Test fun theWidgetDecodesNoLocalFile() {
        val src = File("src/main/java/com/jarves/mh/ui/smartui/SmartUiMoreView.kt").readText()
        assertFalse(src.contains("decodeThumbnail("))
        assertFalse(src.contains("BitmapFactory"))
    }
}
