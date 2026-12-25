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

/** Design loop round 13 (judges r12 + r12b, Tab root's targets). Each test fails on fa8bf3132. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V027DesignLoopR13Test {
    private val main = File("src/main/java/com/jarves/mh").let { if (it.exists()) it else File("app/src/main/java/com/jarves/mh") }
    private val test = File("src/test/java/com/jarves/mh").let { if (it.exists()) it else File("app/src/test/java/com/jarves/mh") }
    private fun src(p: String) = File(main, p).readText()

    /** Judges r12 + r12b (chat_approval): « Je me suis arrêté… Réessayer » above the approval card — two states for one turn. */
    @Test fun aWaitingApprovalIsNotAnInterruption() {
        val s = src("ui/ChatScreen.kt")
        assertTrue(s.contains("val approvalWaiting = !readOnly && (approval != null ||"))
        assertTrue(s.contains("val resumeCard = !approvalWaiting &&"))
        assertTrue(s.contains("val lastAnswerCut = !approvalWaiting &&"))
        assertEquals(2, s.split("!resumeCard && !approvalWaiting && !networkResuming &&").size - 1)
    }

    /** Judge r12: the 24 dp fade reads as half-erased text. No fade; an item the bar cuts is scrolled wholly under it at rest. */
    @Test fun theFirstLineUnderTheHeaderIsWhole() {
        // Superseded r14 (the r13 cut never fired: it measured from the list's padding, not the bar): chatSettleShift,
        // V027DesignLoopR14Test.theSettleFindsTheBarsEdge.
        assertFalse(src("ui/ChatScreen.kt").contains(".then(chatTopFade(chatTopInset, listState))"))
    }

    /** Judges r12 + r12b (agent_list): glyph discs 52 dp from x 16 beside faces ≈ 43 dp from x 23 — one size, one edge. */
    @Test fun oneAvatarSizeInTheList() {
        assertEquals(0.82f, com.jarves.mh.ui.myagents.AGENT_DISC_OPTICAL, 0.001f)
        assertTrue(src("ui/myagents/MyAgentsScreen.kt").contains("size * AGENT_DISC_OPTICAL"))
        val t = File(test, "ui/ChatGptShots.kt").readText()
        assertTrue("ten agents", t.contains("v2Agent(\"a10\""))
        assertTrue("the running agent started minutes ago, not « Hier »", t.contains("AgentMascot.MARINER, ago = 4 * 60_000L"))
    }

    /** Judges r12 + r12b: every hour of the room « 09:41 »; « Aujourd'hui 09:41 » after messages at 08:12–08:55. */
    @Test fun fixtureChronologyIsTrue() {
        assertTrue(File(test, "ui/AgentsF22Shots.kt").readText().contains("ChatMessage(id = \"r4\", createdAt = roomAt(9, 33)"))
        assertTrue(File(test, "ui/ChatGptShots.kt").readText().contains("minusDays(1).atTime(h, m)"))
    }

    /** Judges r12 + r12b (agent_chat): two statuses at once — the header's and the thread's. One step, read from the same activity. */
    @Test fun theAgentChatHasOneStatus() {
        val t = File(test, "ui/V027Shots.kt").readText()
        assertFalse(t.contains("jules, running, com.jarves.mh.ui.ChatPolish.Verb.CHECKS"))
        assertTrue(t.contains("step = com.jarves.mh.ui.v022.LiveStatus.of(running, false, live.lastOrNull"))
    }

    /** Judges r12 + r12b (home): the empty composer had the mic only — Guest's voice-call circle missing on the most-seen screen. */
    @Test fun theHomeComposerOffersTheCall() {
        assertTrue(src("ui/poste/PosteComposer.kt").contains("com.jarves.mh.ui.voice.LocalStartCall provides onStartCall,"))
        assertTrue(src("ui/PocketDevApp.kt").contains("onStartCall = homeCall?.let"))
    }

    /** Judges r12 + r12b (room): Opal's first glyphs cut by the agent bubble's 24 dp round corners, drawn with no padding in a room. */
    @Test fun aRoomRowHasNoRoundClip() {
        assertTrue(src("ui/ChatScreen.kt").contains("val shape = if (com.jarves.mh.ui.obsidian.LocalRoomRow.current) androidx.compose.ui.graphics.RectangleShape"))
    }

    /** Judge r12b (chat_approval): the text button at the buttons' weight. A secondary answer: 14 sp medium, secondary ink. */
    @Test fun theThirdAnswerIsSecondary() {
        assertTrue(src("ui/approval/ApprovalCardV022.kt").contains("extra.first, style = OutlawType.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium), color = c.textSecondary"))
    }

    /** Judges r12 + r12b (model_sheet): « Par défaut » twice, naming nothing. It names the engine's current model. */
    @Test fun theDefaultRowNamesTheModel() {
        assertTrue(src("ui/myagents/AgentModelPicker.kt").contains("PickRow(stringResource(R.string.f22m_default), nowModel,"))
    }
}
