package com.jarves.mh.ui.approval

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.hooks.AndonProtocol
import com.jarves.mh.outlaw.tool.mcp.OutlawMcpHost
import com.jarves.mh.outlaw.tool.mcp.OutlawMcpServer
import com.jarves.mh.ui.ScreenshotFrame
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 0.2.5 backlog 1a (GAPS_024 B4/E: AG-UI / CopilotKit human-in-the-loop): the agent can propose a plan as steps and
 * the person ticks the ones to run (CopilotKit's « human in the loop » step selection, an AG-UI interrupt), on the
 * same « Te demande » card and question files as ask_user. Every step starts ticked; the answer names what was
 * chosen and what was skipped; none ticked sends nothing.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V025StepsHitlTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val steps = listOf("Lire le module paiement", "Écrire les tests", "Corriger le bug", "Ouvrir la PR")
    private val ask = TeDemandeSamples.andon.copy(question = "Je fais quoi\u202F?", options = steps, multiple = true)

    @Test fun theQuestionFileCarriesMultipleAndUpToEightSteps() {
        val body = JSONObject().put("type", AndonProtocol.TYPE).put("question", "Plan ?")
            .put("options", JSONArray((1..10).map { "étape $it" })).put("multiple", true).toString()
        val q = AndonProtocol.parse("p__q7.json", body, 1L)!!
        assertTrue(q.multiple)
        assertEquals(AndonProtocol.MAX_STEPS, q.options.size)
        assertEquals(8, AndonProtocol.MAX_STEPS)
        val single = AndonProtocol.parse("p__q8.json", JSONObject().put("type", AndonProtocol.TYPE).put("question", "A ?").put("options", JSONArray((1..6).map { "o$it" })).toString(), 1L)!!
        assertFalse(single.multiple)
        assertEquals(AndonProtocol.MAX_OPTIONS, single.options.size)
        assertTrue(TeDemandeMapper.fromQuestion(q, TeDemandeSamples.andon.agent).multiple)
    }

    @Test fun theAnswerNamesChosenAndSkippedSteps() {
        assertEquals(
            "chosen steps: 1. Lire le module paiement | 3. Corriger le bug — skipped: 2. Écrire les tests | 4. Ouvrir la PR",
            AndonProtocol.stepsAnswer(listOf("Lire le module paiement", "Corriger le bug"), steps),
        )
        assertEquals("chosen steps: 1. A | 2. B", AndonProtocol.stepsAnswer(listOf("A", "B"), listOf("A", "B")))
    }

    @Test fun askUserWithMultipleGoesThroughTheStepsQuestion() = runBlocking {
        val seen = ArrayList<String>()
        val host = object : OutlawMcpHost {
            override suspend fun askUser(question: String, choices: List<String>): String? { seen += "one"; return "A" }
            override suspend fun askSteps(question: String, steps: List<String>): String? { seen += "steps:${steps.size}"; return "chosen steps: 1. A" }
            override suspend fun showCard(title: String, body: String) = Unit
            override fun dataBudget() = JSONObject()
            override suspend fun waitForWifi(timeoutMs: Long) = false
        }
        val s = OutlawMcpServer(host)
        val schema = s.nativeTools().first { it.spec.name == "ask_user" }.spec.toString()
        assertTrue(schema, schema.contains("multiple"))
        val out = s.call("ask_user", JSONObject().put("question", "Plan ?").put("choices", JSONArray((1..9).map { "s$it" })).put("multiple", true))
        assertEquals("the person answered: chosen steps: 1. A", out.content)
        s.call("ask_user", JSONObject().put("question", "A ?").put("choices", JSONArray(listOf("A", "B"))))
        assertEquals(listOf("steps:8", "one"), seen)
    }

    private fun show(port: FakeApprovalPort) {
        port.set(listOf(ask))
        compose.setContent { ScreenshotFrame(false) { TeDemandeCard(port.asks.collectAsState().value.first(), port, reduceMotion = true) } }
    }

    @Test fun everyStepIsATickedCheckboxRow48dp() {
        val port = FakeApprovalPort()
        show(port)
        compose.onNodeWithTag("te_demande_steps").assertExists()
        steps.indices.forEach { i ->
            val n = compose.onNodeWithTag("te_demande_step_$i").fetchSemanticsNode()
            assertEquals(Role.Checkbox, n.config[SemanticsProperties.Role])
            assertEquals(androidx.compose.ui.state.ToggleableState.On, n.config[SemanticsProperties.ToggleableState])
            assertTrue(with(compose.density) { n.size.height.toDp() } >= 48.dp)
        }
        compose.onNodeWithTag("te_demande_answer_field").assertDoesNotExist()
        compose.onNodeWithText("Lancer 4/4 étapes").assertExists()
    }

    @Test fun unTickingAStepSendsTheChosenOnes() {
        val port = FakeApprovalPort()
        show(port)
        compose.onNodeWithTag("te_demande_step_1").performClick()
        compose.onNodeWithTag("te_demande_step_3").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Lancer 2/4 étapes").performClick()
        compose.waitForIdle()
        assertEquals(listOf("answer:${ask.requestId}:" + AndonProtocol.stepsAnswer(listOf(steps[0], steps[2]), steps)), port.calls)
    }

    @Test fun noStepTickedSendsNothing() {
        val port = FakeApprovalPort()
        show(port)
        steps.indices.forEach { compose.onNodeWithTag("te_demande_step_$it").performClick() }
        compose.waitForIdle()
        compose.onNodeWithText("Lancer 0/4 étapes").performClick()
        compose.waitForIdle()
        assertTrue(port.calls.isEmpty())
    }
}
