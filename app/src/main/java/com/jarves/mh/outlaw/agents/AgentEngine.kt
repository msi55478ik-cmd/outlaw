package com.jarves.mh.outlaw.agents

/**
 * 2.2 (Guest 2026-10-26 09:47Z « on doit pouvoir choisir le modèle qui propulse les agents »): each agent may name the
 * engine (and, where the engine has one, the model) its tasks run on. Null engine = « Par défaut »: the engine and model
 * chosen in Outlaw at the time. Pure: the view model gives the facts, [resolve] says what to use and why.
 */
data class AgentEngineChoice(
    /** An [com.jarves.mh.model.AgentKind] stableId, or null for « Par défaut ». */
    val engine: String? = null,
    /** A model id of that engine, or null for the engine's own current model. */
    val model: String? = null,
) {
    val isDefault: Boolean get() = engine == null
}

/** What the app knows about one engine right now. */
data class EngineFacts(
    val stableId: String,
    val label: String,
    val installed: Boolean,
    /** Signed in, or a key in the Coffre: it can start a task. */
    val ready: Boolean,
    /** The models it offers (empty = it has no list Outlaw can read). */
    val models: List<String> = emptyList(),
    /** The model it uses now. */
    val currentModel: String = "",
    /** False for engines whose model is not chosen from Outlaw (it follows the engine's own setting). */
    val modelSettable: Boolean = models.isNotEmpty(),
    /** B4H2: the words a model id is shown with where the id itself is not the name (Gemini CLI's « auto »). */
    val modelLabels: Map<String, String> = emptyMap(),
)

sealed interface EngineResolution {
    /** Run on [engine] with [model] (null = leave the engine's model as it is). [switches] = not the current engine. */
    data class Use(val engine: String, val model: String?, val switches: Boolean) : EngineResolution

    /**
     * The agent's choice cannot be used now; the task runs on [engine] instead (the current one), except for
     * [Reason.MODEL_GONE]: the engine is fine but the model is not offered any more, so it runs on the agent's engine with
     * that engine's current model. [wantedLabel] names what was asked, for the message.
     */
    data class Fallback(val reason: Reason, val wanted: AgentEngineChoice, val engine: String, val wantedLabel: String) : EngineResolution

    /** « Par défaut »: nothing to change. */
    data object Default : EngineResolution
}

enum class Reason { UNKNOWN_ENGINE, NOT_INSTALLED, NOT_READY, MODEL_GONE, BUSY }

object AgentEngineResolver {
    /**
     * [current] = the engine Outlaw runs now; [busy] = a run is going, so the engine cannot be switched (the app's
     * own rule: « arrête l’agent avant de changer de moteur »).
     */
    fun resolve(choice: AgentEngineChoice, current: String, engines: List<EngineFacts>, busy: Boolean): EngineResolution {
        val wanted = choice.engine ?: return EngineResolution.Default
        val facts = engines.firstOrNull { it.stableId == wanted }
            ?: return EngineResolution.Fallback(Reason.UNKNOWN_ENGINE, choice, current, wanted)
        val label = facts.label
        if (!facts.installed) return EngineResolution.Fallback(Reason.NOT_INSTALLED, choice, current, label)
        if (!facts.ready) return EngineResolution.Fallback(Reason.NOT_READY, choice, current, label)
        val switches = wanted != current
        if (switches && busy) return EngineResolution.Fallback(Reason.BUSY, choice, current, label)
        val model = choice.model?.trim()?.takeIf { it.isNotEmpty() }
        if (model != null && facts.modelSettable && facts.models.isNotEmpty() && model !in facts.models) {
            // The engine is fine; only the model is gone: run on the engine with its current model, and say so.
            return EngineResolution.Fallback(Reason.MODEL_GONE, choice, wanted, "$label · $model")
        }
        return EngineResolution.Use(wanted, model?.takeIf { facts.modelSettable && it != facts.currentModel }, switches)
    }

    /** The chip's words: « Antigravity · gemini-3-pro », or the engine alone; null for « Par défaut ». */
    fun label(choice: AgentEngineChoice, engines: List<EngineFacts>): String? {
        val e = choice.engine ?: return null
        val facts = engines.firstOrNull { it.stableId == e }
        val name = facts?.label ?: e
        return choice.model?.takeIf { it.isNotBlank() }?.let { "$name · ${facts?.modelLabels?.get(it) ?: it}" } ?: name
    }
}
