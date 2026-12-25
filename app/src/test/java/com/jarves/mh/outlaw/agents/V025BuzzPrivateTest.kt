package com.jarves.mh.outlaw.agents

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.5 item 5 D (Guest 10:59 Nov 6, Buzz « private message »): a private chat with one member of a room, never a room's chat. */
class V025BuzzPrivateTest {
    private val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    @Test fun theMembersOwnChatNeverARoom() {
        val tasks = listOf(
            AgentTask("p", "room1", "salon", 30L),
            AgentTask("p", "own1", "à moi", 20L),
            AgentTask("p", "own0", "ancien", 10L),
        )
        assertEquals("own1", BuzzThreads.privateChat(tasks) { _, c -> c.startsWith("room") }?.chatId)
        assertNull(BuzzThreads.privateChat(tasks.take(1)) { _, c -> c.startsWith("room") })
    }

    @Test fun wired() {
        val chat = File(main, "com/jarves/mh/ui/ChatScreen.kt").readText()
        assertTrue("« Message privé » in a member's menu", chat.contains("R.string.v025_dm_menu") && chat.contains("privateChat"))
        val bridge = File(main, "com/jarves/mh/ui/myagents/AgentCardsBridge.kt").readText()
        assertTrue(bridge.contains("fun privateChatWith(") && bridge.contains("BuzzThreads.privateChat("))
    }
}
