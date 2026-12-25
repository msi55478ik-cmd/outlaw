package com.jarves.mh.v2arch.coordinator

import com.jarves.mh.v2arch.telemetry.AgyContextSeeds
import com.jarves.mh.v2arch.telemetry.SessionTelemetry
import com.jarves.mh.v2arch.telemetry.TelemetrySnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Item 2: the data flow from the coordinator into the chat state. Every typed event updates its session's
 * [SessionTelemetry]; [current] is the snapshot of the session that moved last (the live turn), [bySession] all of them.
 * The chat header / model pill reads [current] (MainViewModel.telemetry) and draws it with TelemetryGauge.
 */
object TelemetryHub {
    private val sessions = HashMap<String, SessionTelemetry>()
    private val models = HashMap<String, String>()
    /** agy runs announced by the bridge: whether each hands agy a saved conversation (read once, at the run's start). */
    private val agyResumes = HashMap<String, Boolean>()
    private val _current = MutableStateFlow<TelemetrySnapshot?>(null)
    val current: StateFlow<TelemetrySnapshot?> = _current.asStateFlow()
    private val _bySession = MutableStateFlow<Map<String, TelemetrySnapshot>>(emptyMap())
    val bySession: StateFlow<Map<String, TelemetrySnapshot>> = _bySession.asStateFlow()

    /**
     * The chat says which model the next turn of [sessionId] runs on (for the context window) and, for an engine that
     * starts a new session id per turn (agy), [contextSeed]: the context size it reported last for this chat, or null.
     */
    @Synchronized
    fun turnStarting(sessionId: String, model: String, contextSeed: Long? = null) {
        models[sessionId] = model
        tele(sessionId).start(model, contextSeed)
        publish(sessionId)
    }

    /** The engine reported its context size without per-step counts (agy's result usage). */
    @Synchronized
    fun reportContext(sessionId: String, tokens: Long) {
        tele(sessionId).onContextReport(tokens)
        publish(sessionId)
    }

    @Synchronized
    fun onEvent(e: CoordinatorEvent) {
        val t = tele(e.sessionId)
        when (e) {
            is CoordinatorEvent.Stream -> t.onText(e.text.length)
            is CoordinatorEvent.ThinkingDelta -> t.onText(e.text.length)
            is CoordinatorEvent.Done -> t.end()
            is CoordinatorEvent.Error -> t.end()
            else -> return
        }
        publish(e.sessionId)
    }

    /** One model step's real token counts (the native engine reports them per step). */
    @Synchronized
    fun reportStepUsage(sessionId: String, inputTokens: Long, outputTokens: Long) {
        tele(sessionId).onUsage(inputTokens, outputTokens)
        publish(sessionId)
    }

    /**
     * B4.4 gap #5: a turn's closing report from Claude Code (`result`) or Gemini CLI (the `session/prompt` answer): its
     * tokens and, when known, its cost ([com.jarves.mh.v2arch.telemetry.EngineUsage]).
     */
    @Synchronized
    fun reportTurnCost(sessionId: String, turn: com.jarves.mh.v2arch.telemetry.EngineUsage.TurnCost) {
        tele(sessionId).onTurnCost(turn)
        publish(sessionId)
    }

    /** v22-gem: the engine's own context report (ACP usage_update): [used] tokens of its last call over [window]. */
    @Synchronized
    fun reportContext(sessionId: String, used: Long, window: Long) {
        tele(sessionId).reportContext(used, window)
        publish(sessionId)
    }

    /** The running turn's reported usage for the Done event, or null (then the coordinator estimates). */
    @Synchronized
    fun reportedTurn(sessionId: String): TurnUsage? =
        sessions[sessionId]?.reportedTurn()?.let { (i, o) -> TurnUsage(i, o, estimated = false) }

    /**
     * The agy bridge, before it announces [sessionId]: whether that run hands agy a saved conversation (critic R2 S3: the
     * bridge decides, a later read of the saved id races agy's init line).
     */
    @Synchronized
    fun agyRunStarting(sessionId: String, resumesConversation: Boolean) {
        agyResumes[sessionId] = resumesConversation
    }

    /**
     * Where agy's next turn's % may start (agy runs a new session id per turn): the previous run's OWN report for
     * [chatKey] (never a seed it carried), only when the bridge said this run resumes that same agy conversation
     * ([agyRunStarting]; no word from the bridge = no seed) — see [AgyContextSeeds].
     */
    fun agyContextSeed(seeds: AgyContextSeeds, chatKey: String, sessionId: String): Long? {
        val resumes = synchronized(this) { agyResumes.remove(sessionId) } ?: false
        return seeds.seedFor(chatKey, sessionId, resumes) { bySession.value[it]?.reportedContextTokens }
    }

    @Synchronized
    fun clear() { sessions.clear(); models.clear(); agyResumes.clear(); _current.value = null; _bySession.value = emptyMap() }

    private fun tele(id: String) = sessions.getOrPut(id) { SessionTelemetry(id).also { s -> models[id]?.let { s.start(it) } } }

    private fun publish(id: String) {
        val snap = sessions[id]?.snapshot() ?: return
        _current.value = snap
        _bySession.value = _bySession.value + (id to snap)
    }
}
