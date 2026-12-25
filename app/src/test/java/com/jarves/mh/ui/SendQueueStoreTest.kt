package com.jarves.mh.ui

import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.ChatAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** N-M2: the send queue survives process death and stays in its own chat. */
class SendQueueStoreTest {
    private val a = QueuedFollowUp(projectId = "p1", chatId = "c1", prompt = "fix l'écran \"login\"", attachments = listOf(
        ChatAttachment(displayName = "shot.png", relativePath = ".outlaw/att/shot.png", mimeType = "image/png", sizeBytes = 1234),
    ), modeOverride = AgyMode.AUTO, historyPreamble = "earlier: x")
    private val b = QueuedFollowUp(projectId = "p1", chatId = "c2", prompt = "b", attachments = emptyList())
    private val legacy = QueuedFollowUp(projectId = "p2", prompt = "old", attachments = emptyList())

    @Test fun roundTripKeepsEverything() {
        val back = SendQueueStore.decode(SendQueueStore.encode(listOf(a, b, legacy)))
        assertEquals(listOf(a, b, legacy), back)
    }

    @Test fun garbageDecodesToEmpty() {
        assertTrue(SendQueueStore.decode("not json").isEmpty())
        assertTrue(SendQueueStore.decode("").isEmpty())
        assertTrue(SendQueueStore.decode(null).isEmpty())
    }

    @Test fun nextIsTheFirstItemOfTheChatOnScreen() {
        val q = listOf(a, b, legacy)
        assertEquals(b, SendQueueStore.next(q, "p1", "c2"))
        assertEquals(a, SendQueueStore.next(q, "p1", "c1"))
        assertEquals(legacy, SendQueueStore.next(q, "p2", "any"))
        assertNull(SendQueueStore.next(q, "p3", "c1"))
        assertNull(SendQueueStore.next(q, null, null))
    }
}
