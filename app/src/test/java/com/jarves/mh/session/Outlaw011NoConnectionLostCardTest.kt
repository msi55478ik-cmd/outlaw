package com.jarves.mh.session

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.StopReason
import com.jarves.mh.session.AgyDropRecovery.Shown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Outlaw 0.1.1 final, item 18 (Guest's phone on vc45, Stitch on Antigravity: the whole answer shown, « A travaillé
 * 1 min 15 s », THEN a « Connexion perdue · 1 étape › » card with Reprendre / Relancer; journal: stop NETWORK, « read tcp …
 * software caused connection abort » on streamGenerateContent, last tool Read done, auto resume false). Guest 4:04 PM:
 * « Enlevons les cartes connexion perdue ». A drop after the answer arrived shows NOTHING; a genuinely incomplete reply is
 * retried silently and, if that fails, gets ONE grey line; only a stop the person must act on keeps a card.
 * RED on 8d521352 (AgyDropRecovery.shown did not exist; the card was drawn).
 */
class Outlaw011NoConnectionLostCardTest {
    private val agy = AgentKind.ANTIGRAVITY
    private fun stop(reason: StopReason, raw: String) = ActivityItem("Stopped", raw, kind = ActivityKind.STOPPED, stopReason = reason, raw = raw)
    private fun read(done: Boolean) = ActivityItem("Read", "SPEC.md", isComplete = done, kind = ActivityKind.TOOL, tool = "Read")
    private val raw = "read tcp 127.0.0.1:41234->142.250.74.10:443: read: software caused connection abort (streamGenerateContent)"

    /** The exact sequence of Guest's log: full answer, one more Read (done), then the NETWORK stop. */
    private val afterAnswer = listOf(
        ChatMessage(fromUser = true, text = "Fais l'audit de l'écran"),
        ChatMessage(fromUser = false, text = "Voici l'audit complet : …", workItems = listOf(read(true)), workedMillis = 75_000),
        ChatMessage(fromUser = false, text = "", workItems = listOf(read(true), stop(StopReason.NETWORK, raw))),
    )

    @Test fun aDropAfterTheAnswerIsANormalEnd_nothingIsShown() {
        assertEquals(Shown.NOTHING, AgyDropRecovery.shown(afterAnswer, isRunning = false, agent = agy))
        assertFalse("never resumed by itself after an answer", AgyDropRecovery.shouldAutoResume(agy, afterAnswer))
    }

    @Test fun anIncompleteReplyIsRetriedSilently_thenOneLine() {
        val cut = listOf(
            ChatMessage(fromUser = true, text = "Fais l'audit de l'écran"),
            ChatMessage(fromUser = false, text = "", workItems = listOf(read(false), stop(StopReason.NETWORK, raw))),
        )
        assertEquals("while it retries by itself: nothing", Shown.NOTHING, AgyDropRecovery.shown(cut, isRunning = false, agent = agy, retrying = true))
        assertEquals("the retries are over: the one line", Shown.LINE, AgyDropRecovery.shown(cut, isRunning = false, agent = agy))
        assertEquals("while running: nothing", Shown.NOTHING, AgyDropRecovery.shown(cut, isRunning = true, agent = agy))
    }

    @Test fun aStopThePersonMustActOnKeepsItsCard() {
        val auth = listOf(
            ChatMessage(fromUser = true, text = "salut"),
            ChatMessage(fromUser = false, text = "", workItems = listOf(stop(StopReason.AUTH, "401"))),
        )
        assertEquals(Shown.CARD, AgyDropRecovery.shown(auth, isRunning = false, agent = agy))
    }

    @Test fun theChatDrawsNoConnectionLostCardAndNoRawDetails() {
        val src = File(listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }, "java/com/jarves/mh/ui/ChatScreen.kt").readText()
        val card = src.substringAfter("private fun InterruptionCard(").substringBefore("\n}\n")
        assertFalse("no « Connexion perdue » title on any card", card.contains("b2_recovery_connection_lost"))
        assertFalse("no « Réponse coupée » card", card.contains("agycut_dropped_title"))
        assertFalse("no « Reprendre » button on a card", card.contains("R.string.chat_resume"))
        assertFalse("no raw « Détails » on the card", card.contains("AgyErrorText") || card.contains("l03_stop_details"))
        assertTrue("the one grey line exists", src.contains("private fun InterruptedLine("))
    }
}
