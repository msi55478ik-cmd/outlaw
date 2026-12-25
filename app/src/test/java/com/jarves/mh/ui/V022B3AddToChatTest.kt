package com.jarves.mh.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.TextToolbarStatus
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.2 B3 item 4 (Grok): a selection in a message offers « Ajouter au chat », which quotes those words. */
class V022B3AddToChatTest {
    @Test fun theSelectionIsReadThroughCopyAndTheClipboardIsPutBack() {
        var clip: String? = "ce que la personne avait copié"
        val bar = AddToChatToolbar()
        bar.showMenu(Rect(0f, 0f, 10f, 10f), onCopyRequested = { clip = "  la phrase choisie " }, onPasteRequested = null, onCutRequested = null, onSelectAllRequested = null)
        assertEquals(TextToolbarStatus.Shown, bar.status)
        assertEquals("la phrase choisie", bar.takeSelection(read = { clip }, write = { clip = it }))
        assertEquals("ce que la personne avait copié", clip)
        bar.hide()
        assertEquals(TextToolbarStatus.Hidden, bar.status)
        assertNull(bar.takeSelection(read = { clip }, write = { clip = it }))
    }

    @Test fun nothingToCopyShowsNoPill() {
        val bar = AddToChatToolbar()
        bar.showMenu(Rect(0f, 0f, 10f, 10f), onCopyRequested = null, onPasteRequested = null, onCutRequested = null, onSelectAllRequested = null)
        assertEquals(TextToolbarStatus.Hidden, bar.status)
    }

    @Test fun finishedMessagesUseItAndTheChatQuotesTheWords() {
        val chat = File("src/main/java/com/jarves/mh/ui/ChatScreen.kt").readText()
        assertTrue(chat.contains("if (streaming) content() else AddToChatSelection { content() }"))
        assertTrue(chat.contains("LocalAddToChat provides addToChat"))
    }
}
