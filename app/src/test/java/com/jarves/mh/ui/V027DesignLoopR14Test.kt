package com.jarves.mh.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Design loop round 14 (judges r13 + r13b). Each test fails on 4f2db6582. */
class V027DesignLoopR14Test {
    private val main = File("src/main/java/com/jarves/mh").let { if (it.exists()) it else File("app/src/main/java/com/jarves/mh") }
    private fun src(p: String) = File(main, p).readText()

    /** Judges r13 + r13b: text glued to the hairline (0 dp) in chat_done, a bubble slice in chat_error. The bar's edge sits
     *  ABOVE the list's top padding (offsets count from the padding, ≥ 76 dp; the bar ends at 56): r13 tested against 0. */
    @Test fun theSettleFindsTheBarsEdge() {
        // A bubble ending 4 px under the edge (-40 → -36 with edge -40): scrolled 4 px, the next item then starts 12 px clear.
        assertEquals(4, chatSettleShift(listOf(-60 to 24, -20 to 100), edge = -40, clear = 12, max = 80))
        // Already clear: no shift.
        assertEquals(0, chatSettleShift(listOf(-90 to 40, -20 to 100), edge = -40, clear = 12, max = 80))
        // A long answer showing 300 px under the edge: out of reach, no shift.
        assertEquals(null, chatSettleShift(listOf(-100 to 360, 276 to 40), edge = -40, clear = 12, max = 80))
        // Items glued 2 px apart: both go under, the third lands clear.
        assertEquals(26, chatSettleShift(listOf(-50 to 20, -28 to 14, 0 to 40), edge = -40, clear = 12, max = 80))
        // A few px hidden: given back (− = the list's end moves down, the item shows whole 12 px under the edge).
        assertEquals(-15, chatSettleShift(listOf(-43 to 160, 133 to 40), edge = -40, clear = 12, max = 80, back = 16))
        assertEquals(null, chatSettleShift(listOf(-60 to 160, 116 to 40), edge = -40, clear = 12, max = 80, back = 16))
        assertEquals(40.dp, CHAT_SETTLE_MAX)
        assertEquals(32.dp, CHAT_SETTLE_BACK)
        assertTrue(src("ui/ChatScreen.kt").contains("(com.jarves.mh.ui.motion.ChatEdgeToEdge.bottom(footerHeight) - footerHeight - 8.dp).coerceIn(0.dp, CHAT_SETTLE_BACK)"))
        assertEquals(12.dp, CHAT_TOP_CLEAR)
        val s = src("ui/ChatScreen.kt")
        assertTrue(s.contains("(chatTopInset - com.jarves.mh.ui.motion.ChatEdgeToEdge.top(chatTopInset)).roundToPx()"))
        assertFalse("a running chat settles too", s.contains("if (isRunning && !approvalWaiting) return@LaunchedEffect"))
    }

    /** Judges r13 + r13b: the agent chat and the room fade their header out over 12 dp — one opaque top edge everywhere. */
    @Test fun identityHeadersAreOpaque() {
        val b = src("ui/ChatPolishB2.kt")
        assertFalse(b.contains("Brush.verticalGradient(0f to pageBg, 0.8f to pageBg, 1f to pageBg.copy(alpha = 0f))"))
        assertEquals(2, b.split(".background(pageBg)\n            .testTag(AGENT_HEADER_VEIL_TAG)").size - 1)
    }

    /** Judges r13 + r13b: a quiet line's mark at 16 dp and its words at 46 — the words start 24 dp after the mark (16 + 8). */
    @Test fun quietWordsSitCloseToTheirMark() {
        assertEquals(24.dp, com.jarves.mh.ui.v027.QUIET_GLYPH_BOX + com.jarves.mh.ui.v027.QUIET_GLYPH_GAP)
        val q = src("ui/v027/QuietWork.kt")
        assertFalse(q.contains("shape(Modifier.size(20.dp))"))
        assertFalse(q.contains("if (indent) 30.dp else 0.dp"))
    }

    /** Judges r13 + r13b: « Aujourd'hui 09:41 » then « 09:41 » again in the bubble right under it, on every chat. */
    @Test fun theSeparatorsHourIsNotRepeatedInTheBubble() {
        val s = src("ui/ChatScreen.kt")
        assertTrue(s.contains("LocalSeparatorOpens provides dayStarts"))
        assertTrue(s.contains("message.id !in LocalSeparatorOpens.current"))
    }

    /** Judges r13 + r13b: « Gemini 3 Flash » under « Par défaut » and as a row; the chosen row's grey inset beside its ring. */
    @Test fun theModelSheetNamesEachModelOnceAndMarksTheChoiceOnce() {
        val s = src("ui/myagents/AgentModelPicker.kt")
        assertTrue(s.contains("e.currentModel.takeIf { it.isNotBlank() && !e.modelSettable }"))
        assertFalse(s.contains("Modifier.background(c.surfaceOverlay, rowShape)"))
    }

    /** Judges r13 + r13b (RTL): the approval card's title and preview aligned left while its icon is on the right. */
    @Test fun approvalWordsSitOnTheLayoutsStartEdge() {
        val s = src("ui/approval/ApprovalCardV022.kt")
        assertEquals(2, s.split("textAlign = approvalStartAlign(),").size - 1)
        assertTrue(s.contains("LayoutDirection.Rtl) androidx.compose.ui.text.style.TextAlign.Right"))
    }

}
