package com.jarves.mh.ui.approval

import androidx.compose.runtime.Stable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What the person can do on a Te demande card. Implementations route to the broker; the ONLY allow path is
 * [allow] / [alwaysAllow], which end in the hooks' single allow writer with the card-tap source.
 * Every call is idempotent per [requestId]: a second tap (card vs notification) is a no-op (ADR 0007 §7).
 */
@Stable
interface TeDemandeActions {
    fun allow(requestId: String)
    fun refuse(requestId: String)

    /** Called only after the MI-13 confirm sheet; offered only when the state's `alwaysScopeOrNull` is non-null. */
    fun alwaysAllow(requestId: String)

    /**
     * H8: « Autoriser » with only the kept hunks ([HunkChoice] ids), never « Toujours ». The default refuses: a surface
     * that cannot carry a subset must never apply the whole change in its place.
     */
    fun allowHunks(requestId: String, hunkIds: List<String>) = refuse(requestId)

    /** Andon answer (free text or a tapped option). */
    fun answer(requestId: String, text: String)

    /** « Reprendre » on an expired ask: re-runs the turn; the agent asks again. */
    fun resume(requestId: String)

    /** « Voir tout »: opens the diff sheet / full command (navigation only, never an answer). */
    fun seeAll(requestId: String)

    /** « Au lieu de ça, … »: after Refuser, the composer opens prefilled (MI-12); lane P owns the composer. */
    fun refuseWithInstead(requestId: String) = refuse(requestId)
}

/**
 * The approvals port other lanes consume (N: Poste « Te demande » section + run slot Parked; F1: the card docked
 * above the composer; P: none). One list for the whole app; with one run slot it holds at most the asks of the
 * Parked mission, oldest first.
 */
interface ApprovalPort {
    val asks: StateFlow<List<TeDemandeUiState>>
    val actions: TeDemandeActions
}

/** Records every call, for tests and previews; [asks] is settable. */
class FakeApprovalPort(initial: List<TeDemandeUiState> = emptyList()) : ApprovalPort, TeDemandeActions {
    private val _asks = MutableStateFlow(initial)
    override val asks: StateFlow<List<TeDemandeUiState>> = _asks.asStateFlow()
    override val actions: TeDemandeActions get() = this
    val calls = mutableListOf<String>()

    fun set(asks: List<TeDemandeUiState>) { _asks.value = asks }

    private fun answered(id: String, allowed: Boolean) {
        _asks.value = _asks.value.map { if (it.requestId == id) it.withPhase(AskPhase.Answered(allowed)) else it }
    }

    override fun allow(requestId: String) { calls += "allow:$requestId"; answered(requestId, true) }
    override fun allowHunks(requestId: String, hunkIds: List<String>) { calls += "hunks:$requestId:" + hunkIds.joinToString(","); answered(requestId, true) }
    override fun refuse(requestId: String) { calls += "refuse:$requestId"; answered(requestId, false) }
    override fun alwaysAllow(requestId: String) { calls += "always:$requestId"; answered(requestId, true) }
    override fun answer(requestId: String, text: String) { calls += "answer:$requestId:$text"; answered(requestId, true) }
    override fun resume(requestId: String) { calls += "resume:$requestId" }
    override fun seeAll(requestId: String) { calls += "seeAll:$requestId" }
}

/** A copy of this state in another [AskPhase]. */
fun TeDemandeUiState.withPhase(phase: AskPhase): TeDemandeUiState = when (this) {
    is TeDemandeUiState.AskFile -> copy(phase = phase)
    is TeDemandeUiState.AskShell -> copy(phase = phase)
    is TeDemandeUiState.AskNetwork -> copy(phase = phase)
    is TeDemandeUiState.AskTrust -> copy(phase = phase)
    is TeDemandeUiState.AskMcpData -> copy(phase = phase)
    is TeDemandeUiState.AskAndon -> copy(phase = phase)
    is TeDemandeUiState.AskExpired -> copy(phase = phase)
}

/** Haptic grammar of the card (ADR 0006 / MICRO_INTERACTIONS MI-10…13). Lane M's haptics system implements it. */
enum class ApprovalHapticKind { GestureStart, Confirm, Reject, LongPress }

fun interface ApprovalHaptics {
    fun perform(kind: ApprovalHapticKind)

    companion object {
        val None = ApprovalHaptics { }
    }
}
