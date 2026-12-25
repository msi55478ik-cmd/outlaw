package com.jarves.mh.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** OUTLAW 0.2.0 F5: in a chat with agents the send slot is the mic when empty, the emerald arrow once there is text. */
class ComposerSendSlot020Test {
    @Test fun agentChatsSwapMicAndArrow() {
        assertEquals(SendSlot.MIC_ONLY, composerSendSlot(swap = true, running = false, canSend = false))
        assertEquals(SendSlot.SEND_ONLY, composerSendSlot(swap = true, running = false, canSend = true))
        assertEquals("a run keeps Stop, the mic beside it", SendSlot.MIC_AND_SEND, composerSendSlot(swap = true, running = true, canSend = false))
    }

    /** Design loop r7 (judges r6 + r6b): an empty main chat shows the mic alone, no grey disabled arrow. */
    @Test fun mainAndCodeChatsKeepTheirComposer() {
        assertEquals(SendSlot.MIC_ONLY, composerSendSlot(swap = false, running = false, canSend = false))
        assertEquals(SendSlot.MIC_AND_SEND, composerSendSlot(swap = false, running = false, canSend = true))
        for (c in listOf(false, true)) assertEquals(SendSlot.MIC_AND_SEND, composerSendSlot(swap = false, running = true, canSend = c))
    }

    @Test fun theComposerUsesTheSlotAndKeepsTheMessageHint() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val src = File(main, "java/com/jarves/mh/ui/ChatScreen.kt").readText()
        val branch = src.substringAfter("ComposerTrailing.SEND_OR_STOP -> {").substringBefore("\n                        }")
        assertTrue(branch.contains("composerSendSlot(swap, running = stopShown, canSend = canSend)"))
        assertTrue("no grey arrow when there is nothing to send", branch.contains("if (slot != com.jarves.mh.ui.voice.SendSlot.MIC_ONLY) SendStopButton("))
    }
}
