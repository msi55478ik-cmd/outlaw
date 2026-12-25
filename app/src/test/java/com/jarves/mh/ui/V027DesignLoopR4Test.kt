package com.jarves.mh.ui

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.unit.dp

/**
 * Design loop round 4 (judge r3, 6.1 flat; the blind judge found our screen 11 times of 13). Each test pins one flaw the
 * judge or the r3 audit saw, and fails on the code it was seen on (b7d63fff4).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V027DesignLoopR4Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun nodes(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private val main = File("src/main/java/com/jarves/mh").let { if (it.exists()) it else File("app/src/main/java/com/jarves/mh") }
    private val test = File(main.parentFile.parentFile.parentFile.parentFile.parentFile, "test/java/com/jarves/mh")
    private fun src(p: String) = File(main, p).readText()

    /** r3 audit (TalkBack): the drawer's dimming is a tap target with no words. It says « Fermer ». */
    @Test fun theDrawerScrimSaysClose() {
        val s = src("ui/obsidian/ObsidianDrawer.kt")
        assertTrue(s.contains("R.string.v027d_close") && s.contains("contentDescription = closeLabel"))
        assertEquals("Fermer", ctx.getString(com.jarves.mh.R.string.v027d_close))
    }

    /** Judge r3 (chat_approval): nothing says the card waits on the person; the amber head says it. */
    @Test fun theApprovalCardSaysItWaitsOnYou() {
        val line = com.jarves.mh.ui.approval.ApprovalSentence.Line(what = com.jarves.mh.ui.approval.ApprovalSentence.What.INSTALL, subject = "wave-pay", detail = "wave-pay · npm")
        compose.setContent { ScreenshotFrame(false) { com.jarves.mh.ui.approval.ApprovalCardV022(line, {}, {}, humanTitle = "Installer le module de paiement Wave ?") } }
        compose.waitForIdle()
        assertEquals(1, nodes(com.jarves.mh.ui.approval.APPROVAL_WAITING_TAG).size)
        // Muse: what will be done shows in the card, under the agent's own words.
        assertEquals(1, compose.onAllNodes(hasText("wave-pay · npm"), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /** Judge r3 (global): the room's go-ahead was another card with two answers. It is the chat's card, with the third. */
    @Test fun theRoomGoAheadIsTheChatsApprovalCard() {
        val gate = com.jarves.mh.outlaw.agents.BuzzGates.Gate("Publier la bêta 0.2.5 sur le site", com.jarves.mh.outlaw.agents.BuzzGates.Kind.PUBLISH)
        compose.setContent { ScreenshotFrame(false) { com.jarves.mh.ui.buzz.GateCard(gate, null, onDecide = {}) } }
        compose.waitForIdle()
        assertEquals(1, nodes(com.jarves.mh.ui.approval.APPROVAL_WAITING_TAG).size)
        assertEquals(1, nodes(com.jarves.mh.ui.buzz.GATE_YES_TAG).size)
        assertEquals(1, nodes(com.jarves.mh.ui.buzz.GATE_NO_TAG).size)
        assertEquals(1, nodes(com.jarves.mh.ui.buzz.GATE_ALWAYS_TAG).size)
    }

    /** Judge r3 (room 5/10, Buzz message_bubble.dart): a 36 dp face BESIDE the words, the hour beside the name. */
    @Test fun aRoomRowIsAChannelRow() {
        assertEquals(36f, GROUP_ROW_FACE.value)
        val s = src("ui/ChatScreen.kt")
        assertTrue(s.contains("at = message.createdAt") && s.contains("GroupSenderLine(speaker, at, face = false)"))
    }

    /** Judge r3 (5 screens): the light composer's top edge measured #FDFDFE — the glass rim drew over the hairline. */
    @Test fun theLightComposerEdgeShowsAllAround() {
        val s = src("ui/glass/GlassSurface.kt")
        assertTrue(s.contains("if (spec.rim && !plainEdge)"))
        assertEquals(0xFFC7C7CC.toInt(), com.jarves.mh.ui.glass.COMPOSER_LIGHT_EDGE.value.shr(32).toInt())
    }

    /** Judge r3 (model sheet): two bare « Automatique » rows, no page behind the sheet, the last row on the gesture bar. */
    @Test fun theModelSheetExplainsAutomaticAndSitsOverTheChat() {
        assertEquals("Le moteur choisit pour toi", ctx.getString(com.jarves.mh.R.string.f22m_engine_model_sub))
        val s = src("ui/myagents/AgentModelPicker.kt")
        assertTrue(s.contains("R.string.f22m_engine_model_sub") && s.contains("padding(bottom = 32.dp).testTag(AGENT_MODEL_PICKER_TAG)") /* r7: 32 */)
        assertTrue(File(test, "ui/AgentsF22Shots.kt").readText().contains("AgentChat(jules, running = false)\n            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.32f)))"))
    }

    /** Judge r3 (chat_done): « −1 » read as a hyphen in the code face, « Annuler » did not read as an action. */
    @Test fun theChangesLineCountsInTheLabelFaceAndUndoIsAnAction() {
        val s = src("ui/TurnChangesCard.kt")
        val counts = s.substringAfter("fun LineCounts(").substringBefore("\n}\n")
        assertFalse(counts.contains("CodeTextStyle"))
        assertTrue(s.contains("color = colors.accentText, maxLines = 1)"))
    }

    /** Judge r3 (agent chat): the two-line header ate the first bubble — the thread takes the header's height as inset. */
    @Test fun theAgentThreadStartsUnderItsHeader() {
        val s = File(test, "ui/V027Shots.kt").readText()
        assertTrue(s.contains("CompositionLocalProvider(LocalChatTopInset provides headerH)") && s.contains(".onSizeChanged { headerH ="))
    }
    /** Judge r3 (room): « Autoriser une fois » wrapped onto two lines beside a one-line « Refuser ». Narrow: they stack. */
    @Test fun narrowApprovalAnswersStackInsteadOfWrapping() {
        val line = com.jarves.mh.ui.approval.ApprovalSentence.Line(what = com.jarves.mh.ui.approval.ApprovalSentence.What.OTHER)
        compose.setContent { ScreenshotFrame(false) { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.wrapContentSize(androidx.compose.ui.Alignment.TopStart).width(240.dp)) {
            com.jarves.mh.ui.approval.ApprovalCardV022(line, {}, {}, humanTitle = "Publier la bêta ?")
        } } }
        compose.waitForIdle()
        val allow = compose.onAllNodes(hasTestTag("approval_allow"), useUnmergedTree = true)[0]
        allow.assertHeightIsAtLeast(48.dp)
        val a = allow.fetchSemanticsNode().boundsInRoot
        val r = compose.onAllNodes(hasTestTag("approval_refuse"), useUnmergedTree = true)[0].fetchSemanticsNode().boundsInRoot
        assertTrue("stacked: allow $a above refuse $r", a.bottom <= r.top)
    }

    /** Judge r3 (room): « 2 réponses » alone, no faces, no time. The thread row shows who answered. */
    @Test fun aThreadRowShowsWhoAnswered() {
        val a = com.jarves.mh.outlaw.agents.PersonalAgent(id = "j", name = "Jules", role = "dev", mascot = "JULES")
        compose.setContent { ScreenshotFrame(false) { com.jarves.mh.ui.buzz.ThreadPill(2, {}, faces = listOf(a), lastAt = "09:44") } }
        compose.waitForIdle()
        assertEquals(1, nodes(com.jarves.mh.ui.buzz.THREAD_FACES_TAG).size)
        assertTrue(src("ui/ChatScreen.kt").contains("faces = threadFaces, lastAt ="))
    }

    /** Judge r3 (settings, Hermes): one row of nine said its value. Notifications says « Activées » / « Désactivées ». */
    @Test fun theNotificationsRowSaysItsValue() {
        assertEquals("Activées", ctx.getString(com.jarves.mh.R.string.v027d_notif_on))
        assertTrue(src("ui/SettingsScreen.kt").contains("RowValue(stringResource(if (enabled) R.string.v027d_notif_on else R.string.v027d_notif_off))"))
    }

    /** Judge r3 (global): « Gemini 3.8 Flash » here, « Flash 3.8 » there. The header always says the compact form. */
    @Test fun theHeaderNamesTheModelTheSameWayEverywhere() {
        val s = src("ui/obsidian/ObsidianChrome.kt").substringAfter("private fun HeaderTitle(").substringBefore("\n}\n")
        assertTrue(s.contains("ModelNames.compact(title)") && !s.contains("if (compact)"))
    }
}
