package com.jarves.mh.ui.myagents

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentCards
import com.jarves.mh.outlaw.agents.AgentForm
import com.jarves.mh.outlaw.agents.AgentQuestion
import com.jarves.mh.outlaw.agents.AgentQuestions
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** OUTLAW 0.2.0 lot Q: multiple choice, questions step by step, « Autre réponse », pre-filled forms, a new message refuses. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Questions020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val sent = mutableListOf<String>()
    private val handler = AgentCardHandler(onAnswer = { sent += it; true })

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        ScreenshotFrame(false) { CompositionLocalProvider(LocalAgentCardHandler provides handler) { content() } }
    }

    @Test fun parsesMultiStepsAndForms() {
        val m = AgentCards.parse("outlaw-question", """{"question":"Quels jours ?","options":["Lun","Mar","Mer"],"multi":true}""") as AgentQuestion
        assertTrue(m.multi)
        val s = AgentCards.parse("outlaw-question", """{"questions":[{"question":"A ?","options":["1","2"]},{"question":"B ?","options":["3","4"]}]}""") as AgentQuestions
        assertEquals(2, s.items.size)
        val f = AgentCards.parse("outlaw-form", """{"title":"Livraison","fields":[{"label":"Nom","value":"Guest"},{"label":"Adresse"}]}""") as AgentForm
        assertEquals(listOf("Nom" to "Guest", "Adresse" to ""), f.fields)
        assertNull(AgentCards.parse("outlaw-form", """{"title":"x","fields":[]}"""))
    }

    @Test fun multiTicksThenValidates() {
        show { AgentQuestionCard(AgentQuestion("Quels jours ?", listOf("Lundi", "Mardi", "Mercredi"), multi = true)) }
        compose.onNodeWithText("Lundi").performClick()
        compose.onNodeWithText("Mercredi").performClick()
        assertTrue(sent.isEmpty())
        compose.onNodeWithTag(AGENT_QUESTION_VALIDATE_TAG).performClick()
        assertEquals(listOf("Lundi, Mercredi"), sent)
    }

    @Test fun enterNeverSendsTheOtherAnswerOnlyEnvoyerDoes() {
        show { AgentQuestionCard(AgentQuestion("Quand ?", listOf("Matin", "Soir"))) }
        compose.onNodeWithTag(AGENT_QUESTION_WRITE_TAG).performClick()
        compose.onNodeWithTag(AGENT_QUESTION_OTHER_FIELD_TAG).performTextInput("Mardi\nvers 14 h")
        compose.waitForIdle()
        assertTrue(sent.isEmpty())
        compose.onNodeWithTag(AGENT_QUESTION_OTHER_SEND_TAG).performClick()
        assertEquals(listOf("Mardi\nvers 14 h"), sent)
    }

    @Test fun stepsAnswerTogetherAtTheEnd() {
        val qs = AgentQuestions(listOf(AgentQuestion("Ville ?", listOf("Lyon", "Nice")), AgentQuestion("Budget ?", listOf("50 €", "100 €"))))
        show { AgentQuestionsCard(qs) }
        compose.onNodeWithText("1/2").assertExists()
        compose.onNodeWithText("Nice").performClick()
        assertTrue(sent.isEmpty())
        compose.onNodeWithText("2/2").assertExists()
        compose.onNodeWithText("100 €").performClick()
        assertEquals(listOf("Ville ? → Nice\nBudget ? → 100 €"), sent)
    }

    @Test fun formIsPrefilledEditableAndLeavesOnlyOnEnvoyer() {
        show { AgentFormCard(AgentForm("Livraison", listOf("Nom" to "Guest", "Ville" to "Lyon"))) }
        compose.onNodeWithText("Guest").assertExists()
        compose.onAllNodesWithTag(AGENT_FORM_FIELD_TAG)[1].performTextReplacement("Nice")
        compose.waitForIdle()
        assertTrue(sent.isEmpty())
        compose.onNodeWithTag(AGENT_FORM_SEND_TAG).performClick()
        assertEquals(listOf("Livraison\nNom\u202f: Guest\nVille\u202f: Nice"), sent)
    }

    @Test fun aNewMessageClosesAnOpenApprovalAsARefusal() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val session = File(main, "java/com/jarves/mh/session/ChatSession.kt").readText()
        val body = session.substringAfter("fun supersedeApproval(): Boolean {").substringBefore("\n    }\n")
        assertTrue(body.contains("respondToApproval(request, false)"))
        assertFalse(body.contains("true)"))
        val vm = File(main, "java/com/jarves/mh/ui/MainViewModel.kt").readText()
        assertTrue(vm.substringAfter("internal fun sendIn(").substringBefore("\n    }\n").contains("session.supersedeApproval()"))
    }
}
