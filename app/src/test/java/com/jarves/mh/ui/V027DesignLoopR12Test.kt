package com.jarves.mh.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Design loop round 12 (judges r11 + r11b, Tab root's targets). Each test fails on 53a2117e0. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V027DesignLoopR12Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun nodes(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private val main = File("src/main/java/com/jarves/mh").let { if (it.exists()) it else File("app/src/main/java/com/jarves/mh") }
    private val test = File("src/test/java/com/jarves/mh").let { if (it.exists()) it else File("app/src/test/java/com/jarves/mh") }
    private fun src(p: String) = File(main, p).readText()
    private val d = 2f // xhdpi

    /** Judges r11 + r11b: the chat's card ≈ 296–306 dp, three full-width answers stacked. ≤ 220 dp, one row + a text button. */
    @Test fun theChatApprovalCardIsCompact() {
        val request = com.jarves.mh.model.ToolRequest(
            sessionId = "s1", toolName = "run_command",
            explanation = "Installer le module de paiement Wave dans le projet.",
            affectedPaths = listOf("package.json"), commandPreview = "npm install @wave/checkout",
            risk = com.jarves.mh.model.RiskLevel.entries.first(),
        )
        compose.setContent { ScreenshotFrame(false) { Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { ApprovalCard(request, {}, onMyself = {}) } } }
        compose.waitForIdle()
        val card = nodes(INLINE_APPROVAL_CARD_TAG).first().boundsInRoot
        assertTrue("card ${card.height / d} dp", card.height / d <= 220f)
        val allow = nodes(INLINE_APPROVAL_ALLOW_TAG).first().boundsInRoot
        val refuse = nodes(INLINE_APPROVAL_DENY_TAG).first().boundsInRoot
        assertEquals("one row", allow.top, refuse.top, 1f)
        assertTrue("Refuser first", refuse.left < allow.left)
        assertTrue("the extra answer under the row", nodes("approval_extra").first().boundsInRoot.top >= allow.bottom - 1f)
        assertEquals(0, nodes(com.jarves.mh.ui.approval.APPROVAL_STACKED_TAG).size)
    }

    /** Judges r11 + r11b (room): the same ≈ 306 dp stack; « Attend ta réponse » and « Sensible », two amber labels. */
    @Test fun theRoomApprovalCardIsCompactWithOneAmberMark() {
        val gate = com.jarves.mh.outlaw.agents.BuzzGates.Gate("Envoyer le lien de la bêta aux 40 testeurs par mail", com.jarves.mh.outlaw.agents.BuzzGates.Kind.SEND,
            preview = listOf("À : les 40 testeurs de la liste « Bêta »", "Objet : La bêta 0.2.5 est prête"))
        compose.setContent { ScreenshotFrame(false) { Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { com.jarves.mh.ui.buzz.GateCard(gate, null, onDecide = {}) } } }
        compose.waitForIdle()
        val card = nodes(com.jarves.mh.ui.buzz.GATE_CARD_TAG).first().boundsInRoot
        assertTrue("room card ${card.height / d} dp", card.height / d <= 220f)
        assertEquals(nodes(com.jarves.mh.ui.buzz.GATE_YES_TAG).first().boundsInRoot.top, nodes(com.jarves.mh.ui.buzz.GATE_NO_TAG).first().boundsInRoot.top, 1f)
        val waits = ctx.getString(com.jarves.mh.R.string.v022_live_waits).replaceFirstChar { it.uppercase() }
        assertEquals("no « Attend ta réponse » in the card", 0, compose.onAllNodes(hasText(waits), useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals("no « Sensible » word beside it", 0, compose.onAllNodes(hasText(ctx.getString(com.jarves.mh.R.string.v022b_ap_sensitive)), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /** Judge r11b (room): Opal asks « J'envoie le lien aux 40 testeurs ? » and the card asks it again. One question. */
    @Test fun theRoomAsksOnce() {
        assertFalse(File(test, "ui/AgentsF22Shots.kt").readText().contains("J’envoie le lien aux 40 testeurs ?"))
    }

    /** Judges r11 + r11b: a bubble sliced under the header's hairline (y 55–67 dp). The list fades under the bar. */
    @Test fun theThreadFadesUnderTheHeader() {
        // Superseded in r13 (judge r12: the fade reads as cut text): no fade, the settle pad keeps the first line whole.
        assertFalse(src("ui/ChatScreen.kt").contains(".then(chatTopFade(chatTopInset, listState))"))
    }

    /** Judges r11 + r11b: quiet-line glyphs at 16.5 / 18.5 / 20 / 21 / 22 dp, 13 and 14 sp, the interruption on two lines. */
    @Test fun oneRuleForTheQuietLines() {
        assertEquals(13.sp, com.jarves.mh.ui.v027.QUIET_META_STYLE.fontSize)
        // Superseded r14 (judges r13 + r13b: words at 46 dp): 16 + 8, V027DesignLoopR14Test.
        assertEquals(16.dp, com.jarves.mh.ui.v027.QUIET_GLYPH_BOX)
        assertEquals(8.dp, com.jarves.mh.ui.v027.QUIET_GLYPH_GAP)
        assertTrue(src("ui/v027/QuietWork.kt").contains("Box(Modifier.size(QUIET_GLYPH_BOX).testTag(QUIET_LINE_GLYPH_TAG), contentAlignment = Alignment.CenterStart)"))
        assertTrue(src("ui/TurnChangesCard.kt").contains("Box(Modifier.size(com.jarves.mh.ui.v027.QUIET_GLYPH_BOX), contentAlignment = Alignment.CenterStart)"))
        val s = src("ui/ChatScreen.kt")
        assertFalse("one icon family: no ⓘ beside the pause", s.substringAfter("private fun InterruptedLine(").substringBefore("\n}\n").contains("InfoCircle"))
        assertTrue(s.contains("!(lastAnswerCut && index > lastUserIndex)"))
    }

    /** Judges r11 + r11b: « 09:41 » on every bubble. A fixture that pins its instant shows its own hour. */
    @Test fun fixtureHoursVary() {
        val far = java.time.Instant.parse("2026-11-10T08:12:00Z")
        assertEquals("08:12", pinnedFixtureHour(far, now = java.time.Instant.parse("2026-11-10T15:00:00Z")))
        assertEquals("09:41", pinnedFixtureHour(far, now = far.plusSeconds(30)))
        assertTrue(File(test, "ui/ChatGptShots.kt").readText().contains("createdAt = earlierAt(20, 12)")) // r13: last night
    }

    /** Judges r11 + r11b: « 25 oct. » on every agent, four rows over 418 dp of white; three chats in the drawer. */
    @Test fun agentsAndDrawerAreFull() {
        val t = File(test, "ui/ChatGptShots.kt").readText()
        assertTrue(t.contains("LocalAgentClock provides { v2Now }") && t.contains("v2Agent(\"a8\""))
        assertTrue(t.contains("RecentGroup(ChatAge.WEEK, listOf(row(\"m6\""))
    }

    /** Judges r11 + r11b: three ways to say « automatique » in the model sheet. Once. */
    @Test fun theModelSheetSaysAutomaticOnce() {
        val s = src("ui/myagents/AgentModelPicker.kt")
        assertEquals(1, s.split("R.string.f22m_engine_model)").size - 1)
    }
}
