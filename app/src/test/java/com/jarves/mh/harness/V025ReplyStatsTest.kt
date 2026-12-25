package com.jarves.mh.harness

import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ReplyUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 0.2.5 item 6 (Hermes): the model and the tokens of each answer, stamped on the answer the run ended with. */
class V025ReplyStatsTest {
    @Test fun sumsThenStampsTheTurnsAnswer() {
        ReplyStats.start("r1", "anthropic/claude-sonnet-4-6")
        ReplyStats.add("r1", 12_000, 300)
        ReplyStats.add("r1", 340, 540)
        val u = ReplyStats.take("r1")!!
        assertEquals(ReplyUsage("anthropic/claude-sonnet-4-6", 12_340, 840), u)
        assertNull("once", ReplyStats.take("r1"))
        ReplyStats.start("r2", "m"); assertNull("nothing reported", ReplyStats.take("r2"))
        ReplyStats.add("never", 5, 5); assertNull(ReplyStats.take("never"))

        val msgs = listOf(
            ChatMessage(id = "a", fromUser = false, text = "avant"),
            ChatMessage(id = "u", fromUser = true, text = "fais-le"),
            ChatMessage(id = "b", fromUser = false, text = "c’est fait"),
            ChatMessage(id = "c", fromUser = false, text = "", workItems = emptyList()),
        )
        val out = ReplyStats.stamp(msgs, u)
        assertEquals(u, out.first { it.id == "b" }.usage)
        assertNull(out.first { it.id == "a" }.usage)
        // No answer after the person's last message: nothing is stamped.
        assertEquals(msgs.take(2), ReplyStats.stamp(msgs.take(2), u))
        // Saved and read back with the chat.
        assertEquals(u, ReplyUsage.fromJson(u.toJson()))
        assertNull(ReplyUsage.fromJson(null))
    }

    @Test fun shortWords() {
        assertEquals("12,3\u202fk", ReplyStats.compact(12_340))
        assertEquals("12.3\u202fk", ReplyStats.compact(12_340, decimalComma = false))
        assertEquals("840", ReplyStats.compact(840))
        assertEquals("1,2\u202fM", ReplyStats.compact(1_234_567))
        assertEquals("128\u202fk", ReplyStats.compact(128_000))
        assertEquals("3\u202fk", ReplyStats.compact(3_000))
        assertEquals("claude-sonnet-4-6", ReplyStats.shortModel("anthropic/claude-sonnet-4-6"))
    }
}
