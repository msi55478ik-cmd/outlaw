package com.jarves.mh.ui.myagents

import com.jarves.mh.R
import com.jarves.mh.model.AgentKind
import com.jarves.mh.outlaw.agents.AgentEngineResolver
import com.jarves.mh.outlaw.agents.EngineFacts
import com.jarves.mh.outlaw.agents.EngineResolution
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.agents.Reason
import com.jarves.mh.ui.AppUiState

/**
 * 2.2 (Guest 09:47Z): the agent's own engine and model, applied when one of its tasks starts. The facts come from the app
 * state (installed engines, Antigravity's model list); [plan] is pure (unit-tested) and says what to switch and what to
 * tell the person; the host applies it through the view model's own switches (selectAgent, setAntigravityModel).
 */
object AgentEngineBridge {
    /**
     * B4H2: [geminiModel] = Gemini CLI's own saved model (AppPreferences.geminiCliModel, not in the UI state);
     * [autoLabel] = how its « auto » entry is shown (R.string.engine_gemini_model_auto).
     */
    fun facts(
        state: AppUiState,
        geminiModel: String = com.jarves.mh.runtime.acp.AcpEngineGemini.AUTO_MODEL,
        autoLabel: String = com.jarves.mh.runtime.acp.AcpEngineGemini.AUTO_MODEL,
    ): List<EngineFacts> = AgentKind.entries
        .filter { k -> !k.preview || state.installedAgentVersions.containsKey(k) }
        .map { k ->
            val installed = state.installedAgentVersions.containsKey(k) || k == state.agentKind
            val agy = k == AgentKind.ANTIGRAVITY
            // B4H2: Gemini CLI's own model list (the engine page's), so an agent and its routines can have one.
            val gemini = k == AgentKind.GEMINI_CLI
            EngineFacts(
                stableId = k.stableId,
                label = k.title,
                installed = installed,
                // Critic B1 R1 S6: installed is not ready. Antigravity needs its sign-in or a key in the Coffre; the other
                // engines have no sign-in state in the app, so installed is all the app can know for them.
                ready = installed && (!agy || state.antigravityAuth.status == com.jarves.mh.runtime.AntigravityAuthStatus.SIGNED_IN || state.agyKey.active),
                models = when { agy -> state.antigravityModels; gemini -> com.jarves.mh.runtime.acp.AcpEngineGemini.MODELS; else -> emptyList() },
                currentModel = when { agy -> state.antigravityModel; gemini -> geminiModel; else -> "" },
                modelLabels = if (gemini) mapOf(com.jarves.mh.runtime.acp.AcpEngineGemini.AUTO_MODEL to autoLabel) else emptyMap(),
            )
        }

    /**
     * What to do before [agent]'s task: the engine to switch to, the model to set, the words for a fallback.
     * B4H2: [modelEngine] = the engine whose saved model [model] is (Antigravity's or Gemini CLI's).
     */
    data class Plan(val switchTo: AgentKind?, val model: String?, val notice: Notice?, val modelEngine: AgentKind? = model?.let { AgentKind.ANTIGRAVITY })

    data class Notice(val reason: Reason, val wanted: String, val runsOn: String)

    fun plan(agent: PersonalAgent, state: AppUiState, geminiModel: String = com.jarves.mh.runtime.acp.AcpEngineGemini.AUTO_MODEL): Plan =
        plan(agent, state, geminiModel, busy = state.isRunning || state.agentBusy)

    private fun plan(agent: PersonalAgent, state: AppUiState, geminiModel: String, busy: Boolean): Plan {
        val facts = facts(state, geminiModel)
        return when (val r = AgentEngineResolver.resolve(agent.engineChoice, state.agentKind.stableId, facts, busy = busy)) {
            EngineResolution.Default -> Plan(null, null, null)
            is EngineResolution.Use -> {
                // B4H2: the model is set on the engine it belongs to (Antigravity's or Gemini CLI's saved model).
                val modelEngine = MODEL_ENGINES.firstOrNull { it.stableId == r.engine }
                Plan(
                    if (r.switches) AgentKind.entries.firstOrNull { it.stableId == r.engine } else null,
                    r.model?.takeIf { modelEngine != null },
                    null,
                    modelEngine.takeIf { r.model != null },
                )
            }
            is EngineResolution.Fallback -> {
                val runsOn = facts.firstOrNull { it.stableId == r.engine }?.label ?: state.agentKind.title
                val switch = if (r.reason == Reason.MODEL_GONE && r.engine != state.agentKind.stableId) AgentKind.entries.firstOrNull { it.stableId == r.engine } else null
                Plan(switch, null, Notice(r.reason, r.wantedLabel, runsOn))
            }
        }
    }

    /**
     * B4.4 group fix (GROUPS_SPEC §1.1): a group member's or a delegate's engine. No « busy » fallback: the member's
     * message waits in the queue behind the running turn and switches to its own engine just before it starts
     * ([com.jarves.mh.ui.TurnEngine] on the queued message), so « Opal sur Claude Code » really runs on Claude Code.
     */
    fun memberPlan(agent: PersonalAgent, state: AppUiState, geminiModel: String = com.jarves.mh.runtime.acp.AcpEngineGemini.AUTO_MODEL): Plan =
        plan(agent, state, geminiModel, busy = false)

    /**
     * B4.4: the engine a queued message of [agent]'s runs on. « Par défaut » is the person's own engine
     * ([com.jarves.mh.ui.TurnEngine.PERSON]), never whatever the previous member switched to (code review MUST 2).
     */
    fun Plan.turnEngine(): com.jarves.mh.ui.TurnEngine = switchTo?.let { com.jarves.mh.ui.TurnEngine(it, model, modelEngine) }
        ?: model?.let { com.jarves.mh.ui.TurnEngine(modelEngine ?: AgentKind.ANTIGRAVITY, it, modelEngine) }
        ?: com.jarves.mh.ui.TurnEngine.PERSON

    /** B4H2: the engines whose saved model an agent's task sets (the ones [facts] lists models for). */
    val MODEL_ENGINES: List<AgentKind> = listOf(AgentKind.ANTIGRAVITY, AgentKind.GEMINI_CLI)

    fun noticeRes(reason: Reason): Int = when (reason) {
        Reason.UNKNOWN_ENGINE, Reason.NOT_INSTALLED -> R.string.f22m_fallback_missing
        Reason.NOT_READY -> R.string.f22m_fallback_not_ready
        Reason.BUSY -> R.string.f22m_fallback_busy
        Reason.MODEL_GONE -> R.string.f22m_fallback_model
    }
}
