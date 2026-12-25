package com.jarves.mh.ui

import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** OUTLAW 0.2.0 F3: in an agent's chat the day reads « Aujourd’hui 9:41 » on the page — no pill (Dot / Muse refs). */
class DaySeparator020Test {
    @Test fun labelIsDayThenHourWithTheDaySemibold() {
        val l = ChatTimeline.softDayLabel("Aujourd’hui", "09:41")
        assertEquals("Aujourd’hui 09:41", l.text)
        val bold = l.spanStyles.single()
        assertEquals(FontWeight.W600, bold.item.fontWeight)
        assertEquals(0, bold.start)
        assertEquals("Aujourd’hui".length, bold.end)
    }

    @Test fun theAgentSideDrawsNoPill() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val body = File(main, "java/com/jarves/mh/ui/ChatTimeline.kt").readText().substringAfter("internal fun DaySeparator(")
        val soft = body.substringAfter("if (soft) {").substringBefore("return\n")
        assertFalse("no background behind the day in an agent's chat", soft.contains(".background("))
        assertTrue("the pinned hour sits next to the day", soft.contains("LocalBubbleHour.current(at)") && soft.contains("softDayLabel("))
        assertTrue("still a heading for TalkBack", soft.contains("heading()"))
        assertTrue("agent chats and groups only", body.contains("LocalChatAgent.current != null || com.jarves.mh.ui.myagents.LocalChatGroup.current != null"))
    }
}
