package com.jarves.mh.ui

import com.jarves.mh.model.AgentKind

/**
 * B4.4 group fix (code review MUST 2): a group member's turn runs on its own engine without touching the person's.
 * The first member turn remembers the person's engine; each member switches to its own (never saved: no Réglages
 * change, no saved model written — a member's model is a per-turn override); a « Par défaut » member
 * ([TurnEngine.person]) and the person's own messages ([use] with null) run on the person's engine again.
 * [use] says false when the switch did not happen (an engine busy installing): the turn must not start on the wrong one.
 */
internal class TurnEngineKeeper(
    private val currentKind: () -> AgentKind,
    /** Switches the running engine for now only (never saved). */
    private val switchTo: (AgentKind) -> Unit,
    /** The model [engine] runs its next turn with, never saved; null clears it (the engine's saved model again). */
    private val setModelOverride: (engine: AgentKind, model: String?) -> Unit,
) {
    private var personKind: AgentKind? = null

    fun use(engine: TurnEngine?): Boolean {
        if (engine == null || engine.person) return restore()
        if (personKind == null) personKind = currentKind()
        if (currentKind() != engine.kind) switchTo(engine.kind)
        if (currentKind() != engine.kind) return false
        MODEL_ENGINES.forEach { setModelOverride(it, null) }
        engine.model?.let { setModelOverride(engine.modelEngine ?: engine.kind, it) }
        return true
    }

    /** The person's engine and saved models again (nothing to do when no member switched away from them). */
    fun restore(): Boolean {
        val person = personKind ?: return true
        MODEL_ENGINES.forEach { setModelOverride(it, null) }
        if (currentKind() != person) switchTo(person)
        if (currentKind() != person) return false
        personKind = null
        return true
    }

    /** The person picked an engine themselves: that is their engine now. */
    fun forget() {
        personKind = null
        MODEL_ENGINES.forEach { setModelOverride(it, null) }
    }

    private companion object {
        val MODEL_ENGINES = listOf(AgentKind.ANTIGRAVITY, AgentKind.GEMINI_CLI)
    }
}
