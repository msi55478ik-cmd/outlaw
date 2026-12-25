package com.jarves.mh.ui.obsidian

import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.ChatMessage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v2f echo bug (Guest 2026-10-25 08:31Z « quand je donne une image à l’agent il la renvoie en fin de message »): the
 * person's attachment, named back by the answer, must not become a media card under the answer. Red before the fix:
 * [ChatMediaB2.stripPaths] returned [ProotBridge.mediaPathsIn] whole.
 */
class ChatMediaEchoTest {
    private val photo = ChatAttachment(displayName = "photo.png", relativePath = "attachments/chat-1/photo.png", mimeType = "image/png", sizeBytes = 2048)
    private val history = listOf(
        ChatMessage(fromUser = true, text = "Que vois-tu ?", attachments = listOf(photo)),
        ChatMessage(fromUser = false, text = ""),
    )

    // The prompt names the attachment as ChatSession builds <attached_files>; engines echo it in several shapes.
    private val answers = listOf(
        "J’ai regardé /workspace/mon-site/attachments/chat-1/photo.png : c’est un chat roux.",
        "Voici ton image : ![photo](/workspace/mon-site/attachments/chat-1/photo.png)",
        "Dans [photo.png](attachments/chat-1/photo.png) on voit un chat.",
    )

    @Test fun theAttachmentNamedBackIsNotShownAsTheAgentsMedia() {
        val inputs = ChatMediaB2.inputsOf(history)
        assertEquals(setOf("attachments/chat-1/photo.png"), inputs)
        answers.forEach { answer ->
            assertTrue("before the fix the bridge finds it: $answer", ProotBridge.mediaPathsIn(answer).isNotEmpty())
            assertEquals("echoed input shown under: $answer", emptyList<String>(), ChatMediaB2.stripPaths(answer, emptySet(), inputs))
        }
    }

    @Test fun whatTheAgentMadeIsStillShown() {
        val inputs = ChatMediaB2.inputsOf(history)
        val answer = "Recadrée : /workspace/mon-site/out/photo-crop.png, et l’original reste /workspace/mon-site/attachments/chat-1/photo.png"
        assertEquals(listOf("/workspace/mon-site/out/photo-crop.png"), ChatMediaB2.stripPaths(answer, emptySet(), inputs))
        // A file of the same name elsewhere is not the input.
        assertEquals(
            listOf("/workspace/mon-site/out/attachments/chat-2/photo.png"),
            ChatMediaB2.stripPaths("/workspace/mon-site/out/attachments/chat-2/photo.png", emptySet(), inputs),
        )
    }

    @Test fun theChatProvidesItsInputsToTheStrip() {
        val main = listOf(File("src/main/java/com/jarves/mh"), File("app/src/main/java/com/jarves/mh")).first { it.isDirectory }
        val chat = File(main, "ui/ChatScreen.kt").readText()
        assertTrue(chat.contains("LocalChatInputMedia provides") && chat.contains("ChatMediaB2.inputsOf(state.messages)"))
        // v22-dupimg: the strips draw the per-turn media plan; the plan is built from the chat's inputs and leaves them out.
        val plan = File(main, "ui/obsidian/ChatMediaB2Ui.kt").readText()
        assertTrue(plan.contains("LocalChatInputMedia.current") && plan.contains("TurnMediaRegistry.plan(messages, inputs,"))
        val registry = File(main, "ui/obsidian/TurnMediaRegistry.kt").readText()
        assertTrue(registry.contains("ChatMediaB2.isEchoedInput(p, inputs)") && registry.contains("ChatMediaB2.turnFiles(changes.forPerson(), inputs,"))
    }
}
