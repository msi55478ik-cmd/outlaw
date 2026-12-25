package com.jarves.mh.outlaw.run

import com.jarves.mh.model.AgentKind
import com.jarves.mh.outlaw.agents.AgentEngineChoice
import com.jarves.mh.outlaw.agents.AgentEngineResolver
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.runtime.acp.AcpEngineGemini
import com.jarves.mh.ui.AppUiState
import com.jarves.mh.ui.VmRunHost
import com.jarves.mh.ui.VmRunHost.RoutineModelRoute
import com.jarves.mh.ui.myagents.AgentEngineBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B4H2 (beta 4.2): a routine runs on the model chosen for it. Its model is its agent's (RunSpec.model, for every engine),
 * but up to beta 4.1 the routine launcher used it only for Antigravity: a Gemini CLI routine always ran on Gemini's own
 * saved model, and the agent picker did not even list Gemini's models. Every engine the picker offers models for must
 * have a route for them (no dead control); the engines Outlaw holds no model for keep « Modèle du moteur » only.
 */
class B4H2RoutineModelTest {
    private fun agent(engine: AgentKind, model: String?) = PersonalAgent(
        id = "g", name = "Gem", role = "r", glyph = com.jarves.mh.outlaw.agents.AgentGlyph.BOT.name,
        hue = com.jarves.mh.outlaw.agents.AgentHue.INDIGO.name, createdAt = 1L, engine = engine.stableId, model = model,
    )

    private val state = AppUiState(
        agentKind = AgentKind.GEMINI_CLI,
        installedAgentVersions = mapOf(AgentKind.GEMINI_CLI to "0.65.0", AgentKind.HERMES_AGENT to "1", AgentKind.OPENCLAW to "1", AgentKind.CLAUDE_CODE to "1"),
    )

    @Test fun aGeminiRoutinesModelGoesOnItsLaunchLine() {
        assertEquals(RoutineModelRoute.LAUNCH_FLAG, VmRunHost.routineModelRoute(AgentKind.GEMINI_CLI))
        assertEquals(RoutineModelRoute.GLOBAL_SWAP, VmRunHost.routineModelRoute(AgentKind.ANTIGRAVITY))
    }

    @Test fun enginesOutlawHoldsNoModelForKeepTheirOwn() {
        listOf(AgentKind.HERMES_AGENT, AgentKind.OPENCLAW, AgentKind.CLAUDE_CODE, AgentKind.DEEPSEEK_HARNESS, AgentKind.CURSOR, AgentKind.COPILOT)
            .forEach { assertEquals(it.name, RoutineModelRoute.ENGINE_OWN, VmRunHost.routineModelRoute(it)) }
    }

    @Test fun thePickerListsGeminisModelsWithItsAutoWords() {
        val gemini = AgentEngineBridge.facts(state, geminiModel = "gemini-2.5-pro", autoLabel = "Auto").single { it.stableId == AgentKind.GEMINI_CLI.stableId }
        assertEquals(AcpEngineGemini.MODELS, gemini.models)
        assertTrue(gemini.modelSettable)
        assertEquals("gemini-2.5-pro", gemini.currentModel)
        assertEquals("Gemini CLI · Auto", AgentEngineResolver.label(AgentEngineChoice(AgentKind.GEMINI_CLI.stableId, AcpEngineGemini.AUTO_MODEL), listOf(gemini)))
    }

    /** No dead control: an engine whose models the picker lists has a route that takes the chosen one. */
    @Test fun everyEngineWithAPickedModelHasARouteForIt() {
        val all = state.copy(installedAgentVersions = AgentKind.entries.associateWith { "1" }, antigravityModels = listOf("gemini-3-pro"))
        AgentEngineBridge.facts(all).filter { it.modelSettable }.forEach { f ->
            val kind = AgentKind.entries.single { it.stableId == f.stableId }
            assertNotEquals("${f.stableId} lists models", RoutineModelRoute.ENGINE_OWN, VmRunHost.routineModelRoute(kind))
        }
        val listed = AgentEngineBridge.facts(all).filter { it.modelSettable }.map { it.stableId }.toSet()
        assertEquals(setOf(AgentKind.ANTIGRAVITY.stableId, AgentKind.GEMINI_CLI.stableId), listed)
    }

    @Test fun aGeminiAgentsChatTaskSetsGeminisModel() {
        val p = AgentEngineBridge.plan(agent(AgentKind.GEMINI_CLI, "gemini-3-flash-preview"), state, geminiModel = AcpEngineGemini.AUTO_MODEL)
        assertNull(p.switchTo); assertNull(p.notice)
        assertEquals("gemini-3-flash-preview", p.model)
        assertEquals(AgentKind.GEMINI_CLI, p.modelEngine)
        // Already Gemini's own model: nothing to set.
        assertNull(AgentEngineBridge.plan(agent(AgentKind.GEMINI_CLI, "gemini-2.5-pro"), state, geminiModel = "gemini-2.5-pro").model)
    }
}
