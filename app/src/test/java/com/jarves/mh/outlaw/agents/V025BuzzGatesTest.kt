package com.jarves.mh.outlaw.agents

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.PromptWrap
import com.jarves.mh.ui.ScreenshotFrame
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 0.2.5 item 5 B (Guest 10:59 Nov 6, Buzz): approve by reaction 👍 / ❌ — an agent asks the go-ahead for the exact action
 * (```outlaw-gate```), the person answers with a reaction or the card's buttons, the card folds to one line; « Toujours »
 * never for a payment or a send. Simple room workflows: when a message contains…, a reaction, every day at…, a webhook →
 * a member does the instruction, after a 👍 unless « sans demander » (refused for payments and sends).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V025BuzzGatesTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    private val gateText = "Je peux publier la version sur le Play Store.\n```outlaw-gate\nPublier la version 0.2.5 sur le Play Store\n```"

    @Test fun theGateIsReadAndNeverShownRaw() {
        val g = BuzzGates.of(gateText)
        assertNotNull(g)
        assertEquals("Publier la version 0.2.5 sur le Play Store", g!!.action)
        assertEquals(BuzzGates.Kind.PUBLISH, g.kind)
        assertEquals("Je peux publier la version sur le Play Store.", BuzzGates.strip(gateText))
        assertNull(BuzzGates.of("Rien à valider."))
        assertNull(BuzzGates.of("```outlaw-gate\n\n```"))
    }

    @Test fun neverAlwaysForPaymentsOrSends() {
        assertEquals(BuzzGates.Kind.PAY, BuzzGates.kindOf("Payer la facture OVH de 12 €"))
        assertEquals(BuzzGates.Kind.SEND, BuzzGates.kindOf("Envoyer le mail à Claire"))
        assertEquals(BuzzGates.Kind.SEND, BuzzGates.kindOf("Send the invoice to the client"))
        assertEquals(BuzzGates.Kind.DELETE, BuzzGates.kindOf("Supprimer la branche old-ui"))
        assertFalse(BuzzGates.mayAlways(BuzzGates.Kind.PAY))
        assertFalse(BuzzGates.mayAlways(BuzzGates.Kind.SEND))
        assertTrue(BuzzGates.mayAlways(BuzzGates.Kind.PUBLISH))
        assertTrue(BuzzGates.mayAlways(BuzzGates.Kind.OTHER))
    }

    @Test fun theReactionDecides() {
        val msgs = listOf(
            ChatMessage(id = "u1", fromUser = true, text = "Publie quand c’est prêt."),
            ChatMessage(id = "a1", fromUser = false, text = gateText),
            ChatMessage(id = "r1", fromUser = true, text = "👍", auto = true, brief = PromptWrap("", speaker = "j", silent = true, answers = "a1")),
            ChatMessage(id = "a2", fromUser = false, text = "Je supprime ?\n```outlaw-gate\nSupprimer la branche old-ui\n```"),
            ChatMessage(id = "r2", fromUser = true, text = "❌", auto = true, brief = PromptWrap("", speaker = "j", silent = true, answers = "a2")),
            ChatMessage(id = "a3", fromUser = false, text = "Et le mail ?\n```outlaw-gate\nEnvoyer le mail à Claire\n```"),
        )
        val d = BuzzGates.decisions(msgs)
        assertEquals(BuzzGates.Decision.APPROVED, d["a1"])
        assertEquals(BuzzGates.Decision.REFUSED, d["a2"])
        assertNull(d["a3"])
        assertEquals(mapOf("a1" to listOf("👍"), "a2" to listOf("❌")), BuzzGates.personReactions(msgs))
        assertEquals(BuzzGates.Decision.APPROVED, BuzzGates.decisionOf("👍"))
        assertEquals(BuzzGates.Decision.REFUSED, BuzzGates.decisionOf("❌"))
        assertNull(BuzzGates.decisionOf("😂"))
        assertTrue(BuzzGates.answerText(BuzzGates.Decision.APPROVED, "Publier").contains("Publier"))
        assertTrue(BuzzGates.rule().contains("outlaw-gate"))
        // The person's answer is saved with the message it answers.
        assertEquals("a1", PromptWrap.fromJson(PromptWrap("", answers = "a1").toJson())?.answers)
    }

    @Test fun workflowsMatchAndAreSaved() {
        val w1 = BuzzWorkflows.Workflow("w1", "Revue", BuzzWorkflows.TriggerKind.MESSAGE, "déployé", "j", "Relis le dernier commit", ask = true)
        val w2 = BuzzWorkflows.Workflow("w2", "Fête", BuzzWorkflows.TriggerKind.REACTION, "🎉", "m", "Écris les notes de version", ask = false)
        val w3 = BuzzWorkflows.Workflow("w3", "Matin", BuzzWorkflows.TriggerKind.TIME, "08:30", "m", "Fais le point du jour", ask = false)
        val w4 = BuzzWorkflows.Workflow("w4", "CI", BuzzWorkflows.TriggerKind.WEBHOOK, BuzzWorkflows.newToken(), "j", "Regarde pourquoi la CI casse", ask = false)
        assertTrue(BuzzWorkflows.firesOnMessage(w1, "C’est DÉPLOYÉ en prod"))
        assertTrue(BuzzWorkflows.firesOnMessage(w1, "c'est deploye"))
        assertFalse(BuzzWorkflows.firesOnMessage(w1, "pas encore"))
        assertFalse(BuzzWorkflows.firesOnMessage(w1.copy(enabled = false), "déployé"))
        assertTrue(BuzzWorkflows.firesOnReaction(w2, "🎉"))
        assertFalse(BuzzWorkflows.firesOnReaction(w2, "👍"))
        assertEquals(8 to 30, BuzzWorkflows.timeOf(w3))
        assertNull(BuzzWorkflows.timeOf(w3.copy(match = "25:00")))
        assertTrue(w4.match.length >= 24)
        assertTrue(BuzzWorkflows.firesOnHook(w4, w4.match))
        assertFalse(BuzzWorkflows.firesOnHook(w4, "nope"))
        // « sans demander » is refused for a payment or a send: it always asks.
        val pay = BuzzWorkflows.Workflow("w5", "Payer", BuzzWorkflows.TriggerKind.MESSAGE, "facture", "j", "Paye la facture du mois", ask = false)
        assertTrue(BuzzWorkflows.mustAsk(pay))
        assertFalse(BuzzWorkflows.mustAsk(w2))
        assertEquals(null, BuzzWorkflows.problem(w1))
        assertNotNull(BuzzWorkflows.problem(w1.copy(name = " ")))
        assertNotNull(BuzzWorkflows.problem(w1.copy(memberId = "")))
        assertNotNull(BuzzWorkflows.problem(w3.copy(match = "8h")))
        assertTrue(BuzzWorkflows.runText(w1, "Jules").startsWith("@Jules "))
        val store = BuzzWorkflows.Store(tmp.root)
        store.save("g1", listOf(w1, w2, w3, w4))
        assertEquals(listOf(w1, w2, w3, w4), store.list("g1"))
        assertEquals(emptyList<BuzzWorkflows.Workflow>(), store.list("g2"))
        store.setAlways("g1", BuzzGates.Kind.PUBLISH, true)
        store.setAlways("g1", BuzzGates.Kind.PAY, true)
        assertEquals(setOf(BuzzGates.Kind.PUBLISH), store.always("g1"))
    }

    @Test fun gateCardAndFold() {
        var decided: BuzzGates.Decision? = null
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.foundation.layout.Column {
                    com.jarves.mh.ui.buzz.GateCard(BuzzGates.of(gateText)!!, decision = null, onDecide = { decided = it })
                    com.jarves.mh.ui.buzz.GateCard(BuzzGates.of(gateText)!!, decision = BuzzGates.Decision.APPROVED, onDecide = {})
                    com.jarves.mh.ui.buzz.GateCard(BuzzGates.of("x\n```outlaw-gate\nPayer la facture OVH\n```")!!, decision = null, onDecide = {})
                }
            }
        }
        // Design loop r4: the room's go-ahead is the chat's approval card — the action reads as its question (« … ? »).
        compose.onAllNodes(hasText("Publier la version 0.2.5 sur le Play Store\u00A0?"), useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodes(hasTestTag(com.jarves.mh.ui.buzz.GATE_ALWAYS_TAG), useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodes(hasTestTag(com.jarves.mh.ui.buzz.GATE_YES_TAG), useUnmergedTree = true)[0].assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(BuzzGates.Decision.APPROVED, decided)
        compose.onNode(hasTestTag(com.jarves.mh.ui.buzz.GATE_DONE_TAG), useUnmergedTree = true).assertExists()
    }

    @Test fun wired() {
        val chat = File(main, "com/jarves/mh/ui/ChatScreen.kt").readText()
        assertTrue("the gate card in group bubbles", chat.contains("BuzzGates.of(") && chat.contains("GateCard("))
        assertTrue("the person's reactions on group messages", chat.contains("ReactionBar(") && chat.contains("BuzzGates.personReactions("))
        val bridge = File(main, "com/jarves/mh/ui/myagents/AgentCardsBridge.kt").readText()
        assertTrue(bridge.contains("fun reactInRoom(") && bridge.contains("BuzzWorkflows.firesOnMessage(") && bridge.contains("BuzzWorkflows.firesOnReaction("))
        val rooms = File(main, "com/jarves/mh/outlaw/agents/GroupRooms.kt").readText() + File(main, "com/jarves/mh/outlaw/agents/BuzzRoom.kt").readText()
        assertTrue("the room rule teaches the gate", rooms.contains("BuzzGates.rule()"))
        val manifest = File(main.parentFile, "AndroidManifest.xml").readText()
        assertTrue("webhook receiver", manifest.contains("BuzzHookReceiver"))
    }
}
