package com.jarves.mh.ui

import com.jarves.mh.model.ChatMessage
import androidx.compose.ui.graphics.toArgb
import com.jarves.mh.ui.obsidian.ObsidianFinesse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * Outlaw 0.1.1 final, items 1-7, 16, 17 (Guest after vc45, « comme WhatsApp »). RED on 8d521352: ChatTimeline, the emerald
 * person bubble, the long-press-only answer menu, the in-thread approval, the end-only step line and the MCP « Réessayer »
 * pill did not exist.
 */
class Outlaw011ChatLikeWhatsAppTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private fun code(p: String) = File(main, "java/com/jarves/mh/$p").readText()
    private val paris = ZoneId.of("Europe/Paris")

    @Test fun item1_theHourIsHHmm() {
        assertEquals("09:05", ChatTimeline.hour(Instant.parse("2026-10-31T08:05:00Z"), paris))
        assertEquals("23:59", ChatTimeline.hour(Instant.parse("2026-10-31T22:59:00Z"), paris))
    }

    @Test fun item2_todayYesterdayThenTheDate() {
        val now = Instant.parse("2026-10-31T15:00:00Z")
        assertEquals(ChatTimeline.Day.TODAY, ChatTimeline.dayOf(Instant.parse("2026-10-31T00:30:00Z"), now, paris))
        assertEquals(ChatTimeline.Day.YESTERDAY, ChatTimeline.dayOf(Instant.parse("2026-10-30T12:00:00Z"), now, paris))
        assertEquals(ChatTimeline.Day.OTHER, ChatTimeline.dayOf(Instant.parse("2026-10-28T12:00:00Z"), now, paris))
        assertEquals("mercredi 28 octobre", ChatTimeline.longDate(Instant.parse("2026-10-28T12:00:00Z"), now, java.util.Locale.FRENCH, paris))
        val a = ChatMessage(fromUser = true, text = "a", createdAt = Instant.parse("2026-10-30T10:00:00Z"))
        val b = ChatMessage(fromUser = false, text = "b", createdAt = Instant.parse("2026-10-30T10:01:00Z"))
        val c = ChatMessage(fromUser = true, text = "c", createdAt = Instant.parse("2026-10-31T09:00:00Z"))
        assertEquals(setOf(a.id, c.id), ChatTimeline.dayStarts(listOf(a, b, c), paris))
    }

    @Test fun item3_thePersonsBubbleIsPaleEmeraldWithDarkText_AA() {
        // 0.2.5 (Guest Nov 6): the pale bubble is the spatial tint (it was pale emerald #D1FAE5).
        assertEquals(com.jarves.mh.ui.theme.SpatialAccents.C.lightBubble.toArgb(), ObsidianFinesse.PERSON_BUBBLE_LIGHT.toArgb())
        fun lum(argb: Long): Double {
            fun ch(v: Long): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
            return 0.2126 * ch(argb shr 16 and 0xFF) + 0.7152 * ch(argb shr 8 and 0xFF) + 0.0722 * ch(argb and 0xFF)
        }
        fun ratio(a: Long, b: Long) = (maxOf(lum(a), lum(b)) + 0.05) / (minOf(lum(a), lum(b)) + 0.05)
        assertTrue("light text ≥ 4.5", ratio(0xFF1F2566, 0xFFE6E8FA) >= 4.5)
        assertTrue("light hour ≥ 4.5", ratio(0xFF4A55B8, 0xFFE6E8FA) >= 4.5)
        assertTrue("dark text ≥ 4.5", ratio(0xFFEEF0FF, 0xFF2B3170) >= 4.5)
        assertTrue("dark hour ≥ 4.5", ratio(0xFFB9BFF7, 0xFF2B3170) >= 4.5)
        val user = code("ui/ChatScreen.kt").substringAfter("private fun UserMessage(").substringBefore("private fun ")
        // 0.1.2 (Guest 2026-11-01): the emerald stays for chats with no agent (main, code, groups); an agent's chat takes the
        // agent's colour (Outlaw012AgentBubbleColourTest). Never the old neutral tonal fill.
        assertTrue("one ink for the person's bubble, emerald when no agent", user.contains("personBubbleInk(") && !user.contains("userBubbleFill()"))
    }

    @Test fun item4_noIconsUnderAnAnswer_actionsOnLongPress() {
        val body = code("ui/ChatScreen.kt").substringAfter("private fun AssistantMessageBody(").substringBefore("\nprivate fun Modifier.agentBubbleCap")
        assertFalse("no action row", body.contains("ASSISTANT_ACTIONS_TAG") || body.contains("MessageAction(") || body.contains("ReadAloudButton("))
        assertTrue("a long-press menu", body.contains("onLongPress") && body.contains("IosContextMenu("))
        listOf("R.string.chat_copy", "R.string.chat_retry", "R.string.v1_read_aloud", "R.string.copy_log").forEach { assertTrue(it, body.contains(it)) }
        val user = code("ui/ChatScreen.kt").substringAfter("private fun UserMessage(").substringBefore("\nprivate fun ")
        assertFalse("no icons under the person's bubble either", user.contains("MessageAction("))
    }

    @Test fun item6_and17_oneLiveLineCutAtItsEnd() {
        val src = code("ui/ChatScreen.kt")
        val live = src.substringAfter("private fun LiveWork(").substringBefore("\n}\n")
        assertTrue("collapsed while it runs", live.contains("rememberSaveable { mutableStateOf(false) }"))
        val disclosure = src.substringAfter("private fun WorkDisclosure(").substringBefore("\n}\n")
        assertFalse("never a middle ellipsis on the step line", disclosure.contains("MiddleEllipsisText("))
        assertTrue(disclosure.contains("overflow = TextOverflow.Ellipsis"))
    }

    @Test fun item7_theApprovalIsACardInTheThread() {
        val src = code("ui/ChatScreen.kt")
        assertTrue(src.contains("item(key = \"in-thread-approvals\")"))
        val slot = src.substringAfter("internal fun ChatApprovalSlot(").substringBefore("\n}\n")
        assertFalse("the composer no longer morphs into the card", slot.contains("PendingApprovals("))
    }

    @Test fun item16_anMcpServerInErrorHasAGreySwitchAndARetryPill() {
        val row = code("ui/tools/McpScreens.kt").substringAfter("private fun McpServerRow(").substringBefore("\n}\n")
        assertTrue(row.contains("neutral = alarm"))
        assertTrue(row.contains("MCP_RETRY_PILL_TAG") && row.contains("onTest(server)"))
    }
}
