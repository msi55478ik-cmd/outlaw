package com.jarves.mh.ui

import com.jarves.mh.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** OUTLAW 0.2.0 F4: one small « vu » mark, on the person's last message, once the agent took it (its turn started). */
class SeenMark020Test {
    private fun me(id: String) = ChatMessage(id = id, fromUser = true, text = "salut")
    private fun agent(id: String) = ChatMessage(id = id, fromUser = false, text = "ok")

    @Test fun onTheLastMessageOnceTheTurnStarted() {
        assertEquals("m3", ChatPolish.seenMarkId(listOf(me("m1"), agent("a1"), me("m3"), agent("a3")), running = false))
        assertEquals("m3", ChatPolish.seenMarkId(listOf(me("m1"), agent("a1"), me("m3")), running = true))
    }

    @Test fun neverBeforeTheTurnStartsNorOnOlderMessages() {
        assertNull("not taken yet", ChatPolish.seenMarkId(listOf(me("m1"), agent("a1"), me("m3")), running = false))
        assertNull("nothing typed", ChatPolish.seenMarkId(listOf(agent("a0")), running = true))
        assertNull("the greeting is not an answer", ChatPolish.seenMarkId(listOf(agent("w").copy(welcome = true), me("m1")), running = false))
        assertEquals("an auto line is not the person's", "m1", ChatPolish.seenMarkId(listOf(me("m1"), agent("a1"), me("x").copy(auto = true)), running = false))
    }

    @Test fun drawnInTheAgentColourWithALabelAndMirrored() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val src = File(main, "java/com/jarves/mh/ui/ChatScreen.kt").readText()
        val mark = src.substringAfter("internal fun Modifier.seenMark(").substringBefore("\n}\n")
        assertTrue("TalkBack hears who saw it", mark.contains("stateDescription = label"))
        assertTrue("start corner mirrors in RTL", mark.contains("if (rtl) size.width - inset else inset"))
        assertTrue("a Lucide glyph, never an emoji", mark.contains("OutlawIcons.ThumbsUp"))
        // 0.2.7 item 2 (Guest's Nov 9 capture): the Buzz lifecycle reaction (👀 → 💬 → ✅) replaced the « vu » 👍 in the
        // thread; the mark stays available (TalkBack label, mirroring) but no bubble draws it now.
        assertTrue("replaced by the lifecycle reaction", src.contains("val seenMarkId: String? = null"))
        val res = File(main, "res")
        for (dir in listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")) {
            assertTrue(dir, File(res, "$dir/strings_v020.xml").readText().contains("name=\"v020_seen\""))
        }
    }
}
