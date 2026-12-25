package com.jarves.mh.ui.poste

import com.jarves.mh.hooks.ApprovalBroker
import com.jarves.mh.ui.approval.AgentIdentity
import com.jarves.mh.ui.approval.ApprovalPort
import com.jarves.mh.ui.approval.TeDemandeActions
import com.jarves.mh.ui.approval.TeDemandeMapper
import com.jarves.mh.ui.approval.TeDemandeUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

/**
 * Lane N: the real [ApprovalPort] behind Poste's « Te demande » section — the live broker's requests and andon
 * questions mapped by lane A's [TeDemandeMapper]. Every action is an explicit tap through the broker's existing
 * card path (`AllowSource.CARD_TAP`); no answer, error or timeout stays a refusal (the hook's own rule). This class
 * adds no allow path: it only calls [ApprovalBroker.answer] / [ApprovalBroker.answerQuestion].
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal class BrokerApprovalPort(
    scope: CoroutineScope,
    brokerFlow: StateFlow<ApprovalBroker?>,
    private val identity: () -> AgentIdentity,
    private val onOpenMission: (requestId: String) -> Unit,
) : ApprovalPort, TeDemandeActions {
    private val broker = brokerFlow

    override val asks: StateFlow<List<TeDemandeUiState>> = brokerFlow.flatMapLatest { b ->
        if (b == null) flowOf(emptyList()) else combine(b.pending, b.questions) { pending, questions ->
            val who = identity()
            pending.map { TeDemandeMapper.fromPending(it, who) } + questions.map { TeDemandeMapper.fromQuestion(it, who) }
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val actions: TeDemandeActions get() = this

    /** F5 (AUDIT A P1 #24): « Autoriser » taps that came after the hook stopped waiting (Poste says « trop tard »). */
    val late: StateFlow<List<ApprovalBroker.LateAnswer>> = brokerFlow.flatMapLatest { b -> b?.late ?: flowOf(emptyList()) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    fun dismissLate(requestId: String) { broker.value?.dismissLate(requestId) }

    override fun allow(requestId: String) { broker.value?.answer(requestId, allow = true) }
    override fun refuse(requestId: String) { broker.value?.answer(requestId, allow = false) }
    override fun allowHunks(requestId: String, hunkIds: List<String>) {
        broker.value?.answer(requestId, allow = true, acceptedHunks = hunkIds)
    }
    override fun alwaysAllow(requestId: String) { broker.value?.answer(requestId, allow = true, remember = true) }
    override fun answer(requestId: String, text: String) { broker.value?.answerQuestion(requestId, text) }
    override fun resume(requestId: String) = onOpenMission(requestId)
    override fun seeAll(requestId: String) = onOpenMission(requestId)

    companion object {
        /** The process's live broker, re-read on each tick (it is created once Linux is ready). */
        fun liveBrokerFlow(): MutableStateFlow<ApprovalBroker?> = MutableStateFlow(ApprovalBroker.live)
    }
}
