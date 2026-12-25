package com.jarves.mh.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Design loop round 15 (judges r14 + r14b, Guest's « 1 » of Nov 11). Each test fails on e1b8bb4bf. */
class V027DesignLoopR15Test {
    private val main = File("src/main/java/com/jarves/mh").let { if (it.exists()) it else File("app/src/main/java/com/jarves/mh") }
    private fun src(p: String) = File(main, p).readText()
    private fun ratio(a: Color, b: Color): Double {
        val (hi, lo) = listOf(a.luminance().toDouble(), b.luminance().toDouble()).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    /** GUEST DECISION (Nov 11, 8:33 AM, « 1 »): an agent's status in its header only — no second work line in its thread. */
    @Test fun anAgentsStatusIsInItsHeaderOnly() {
        val s = src("ui/ChatScreen.kt")
        assertTrue(s.contains("val headerSaysIt = agent != null && com.jarves.mh.ui.myagents.LocalChatGroup.current == null"))
        assertTrue(s.contains("if (!headerSaysIt) Column(Modifier.pullUp(16.dp)) {"))
    }

    /** Judge r14: header discs at 8 dp (home, chats), 17.5 dp (agent chat, room) and 2 dp (Réglages); « Agents » 24 dp off axis. */
    @Test fun oneHeaderSystem() {
        assertEquals(0.dp, AGENT_HEADER_ICON_TOP)
        assertEquals(56.dp, com.jarves.mh.ui.design.ios.LARGE_TITLE_BAR)
        assertTrue(src("ui/design/ios/Navigation.kt").contains(".height(LARGE_TITLE_BAR).padding(horizontal = 12.dp, vertical = 4.dp)"))
        val list = src("ui/myagents/AgentsListB3.kt")
        assertTrue("the title on the screen's axis", list.contains("Modifier.align(Alignment.Center).padding(horizontal = 104.dp)"))
        assertFalse(list.contains("modifier = Modifier.weight(1f).semantics { heading() },\n                    )\n                    // 0.2.3: the team"))
    }

    /** Judge r14: #000000 in the agent chat and the room, #0A0A0C everywhere else. */
    @Test fun oneDarkPage() {
        assertEquals(com.jarves.mh.ui.theme.GraphiteDark.background, com.jarves.mh.ui.theme.AgentDark.BACKGROUND)
        val c = com.jarves.mh.ui.theme.AgentDark.colors(com.jarves.mh.ui.theme.GraphiteDark)
        assertTrue(ratio(c.textSecondary, c.background) >= 4.5)
    }

    /** Judges r14 + r14b: « +28 » and « Annuler » the same blue (two links), « +28 » and « −1 » no telling apart. */
    @Test fun countsReadAsAdditionsAndDeletions() {
        val s = src("ui/TurnChangesCard.kt")
        assertTrue(s.contains("SignedCount(\"+\", additions, st, colors.diffAddText)"))
        assertTrue(s.contains("SignedCount(\"\\u2212\", deletions, st, colors.diffDelText)"))
        for (p in listOf(com.jarves.mh.ui.theme.GraphiteLight, com.jarves.mh.ui.theme.GraphiteDark)) {
            assertTrue("+ AA", ratio(p.diffAddText, p.background) >= 4.5)
            assertTrue("− AA", ratio(p.diffDelText, p.background) >= 4.5)
            assertTrue("the counts are not the action's ink", p.diffAddText != p.accentText && p.diffDelText != p.accentText)
        }
    }

    /** Judges r14 + r14b: the stop is one more grey line, and a « › » sits beside « Réessayer ». */
    @Test fun theStopLineStandsOut() {
        val s = src("ui/ChatScreen.kt")
        val line = s.substringAfter("private fun InterruptedLine(").substringBefore("\n}\n")
        assertTrue(line.contains("OutlawIcons.AlertTriangle") && line.contains("tint = colors.danger"))
        assertTrue(line.contains("color = colors.textPrimary"))
        assertFalse("one action, no chevron", line.contains("OutlawIcons.ChevronRight"))
    }

    /** Judges r14 + r14b: a card in a card, « @wave/checkout · package.json » shown, the room's card off the message column. */
    @Test fun theApprovalCardIsFlatAndPlain() {
        assertFalse(src("ui/approval/ApprovalCardV022.kt").contains(".background(c.background, inset).border(1.dp, c.border, inset)"))
        val s = src("ui/ChatScreen.kt")
        assertTrue(s.contains("preview = if (spoken) emptyList() else preview,"))
        assertTrue(s.contains("line = if (spoken) line0.copy(detail = null) else line0,"))
        assertTrue(s.contains("modifier = if (decision != null || react == null) column else column.padding(top = 6.dp, bottom = 12.dp),"))
    }

    /** The Arabic room in Arabic: an Arabic go-ahead is sorted like a French one (a send never offers « Toujours »). */
    @Test fun arabicGoAheadsAreSorted() {
        assertEquals(com.jarves.mh.outlaw.agents.BuzzGates.Kind.SEND, com.jarves.mh.outlaw.agents.BuzzGates.kindOf("إرسال رابط النسخة التجريبية إلى المختبرين الأربعين بالبريد"))
        assertEquals(com.jarves.mh.outlaw.agents.BuzzGates.Kind.PUBLISH, com.jarves.mh.outlaw.agents.BuzzGates.kindOf("نشر النسخة التجريبية 0.2.5 على الموقع"))
        assertEquals(com.jarves.mh.outlaw.agents.BuzzGates.Kind.PUBLISH, com.jarves.mh.outlaw.agents.BuzzGates.kindOf("Publier la bêta 0.2.5 sur le site"))
    }
}
