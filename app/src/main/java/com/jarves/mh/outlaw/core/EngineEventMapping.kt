package com.jarves.mh.outlaw.core

import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason

/**
 * Native engine → the RuntimeEvent stream the UI already renders (AgentTurnReducer, Fil, notifications).
 *
 * Approval mapping is deliberate: the Te demande card and the notification come from the ApprovalBroker's pending
 * list (the same one agy and Claude use), so [EngineEvent.AwaitingApproval] maps to a ToolProgress line, NOT to
 * RuntimeEvent.ToolRequested (which would open the legacy in-chat card and a second answer path).
 */
object EngineEventMapping {
    fun toRuntime(event: EngineEvent): List<RuntimeEvent> {
        val id = event.runId
        return when (event) {
            is EngineEvent.RunStarted -> listOf(RuntimeEvent.SessionStarted(id))
            is EngineEvent.StepStarted -> emptyList()
            is EngineEvent.Text -> listOf(RuntimeEvent.AssistantDelta(id, event.text))
            is EngineEvent.Thinking -> listOf(RuntimeEvent.ThinkingDelta(id, event.text))
            is EngineEvent.ToolStarted -> listOf(RuntimeEvent.ToolStarted(id, event.call.name, event.detail))
            is EngineEvent.AwaitingApproval -> listOf(RuntimeEvent.ToolProgress(id, event.call.name, event.summary))
            is EngineEvent.Approved -> listOf(RuntimeEvent.ToolApproved(id, event.call.id))
            is EngineEvent.Refused -> listOf(
                RuntimeEvent.ToolRejected(id, event.call.id),
                RuntimeEvent.ToolCompleted(id, event.call.name, event.reason, failed = true),
            )
            is EngineEvent.ToolFinished -> listOf(RuntimeEvent.ToolCompleted(id, event.call.name, event.summary, event.failed))
            // ChangeItem needs diff lines; the bridge (H1) builds them from the checkpoint (H5/H6) before emitting.
            is EngineEvent.FilesChanged -> emptyList()
            // Usage reaches the UI through RunStatus.usage (the host sums the steps), not the RuntimeEvent stream.
            is EngineEvent.UsageReport -> emptyList()
            is EngineEvent.Note -> listOf(RuntimeEvent.RuntimeLog(id, event.title, event.detail))
            is EngineEvent.RunEnded -> when (event.end) {
                RunEnd.DONE, RunEnd.VERIFIED, RunEnd.UNVERIFIED -> listOf(RuntimeEvent.SessionCompleted(id))
                // A parked run is waiting (budget, quota, approval), not finished: a log line, the session stays open.
                RunEnd.PARKED -> listOf(RuntimeEvent.RuntimeLog(id, PARKED_TITLE, event.detail))
                RunEnd.CANCELLED -> listOf(RuntimeEvent.SessionFailed(id, event.detail, StopReason.USER))
                RunEnd.TIME_LIMIT, RunEnd.STEP_LIMIT -> listOf(RuntimeEvent.SessionFailed(id, event.detail, StopReason.TIME_LIMIT))
                // null kind = SessionFailed classifies the detail's words (as for CLI engines).
                RunEnd.FAILED -> listOf(RuntimeEvent.SessionFailed(id, event.detail, stopReasonFor(event.error, event.detail)))
            }
            is EngineEvent.SubAgent -> subAgent(id, event)
        }
    }

    const val PARKED_TITLE = "parked"

    /** Provider failure → the typed StopReason the UI already words; null = let the words classify it. */
    fun stopReasonFor(kind: ProviderErrorKind?, detail: String = ""): StopReason? = when (kind) {
        ProviderErrorKind.AUTH -> StopReason.AUTH
        ProviderErrorKind.QUOTA -> StopReason.QUOTA
        // v2j: the phone cut the open connection (ECONNABORTED / ECONNRESET / EPIPE): « réseau du téléphone ».
        ProviderErrorKind.NETWORK -> if (com.jarves.mh.model.PhoneNetworkCut.matches(detail)) StopReason.PHONE_NETWORK else StopReason.NETWORK
        ProviderErrorKind.RATE_LIMIT -> StopReason.NETWORK
        ProviderErrorKind.MODEL_UNAVAILABLE -> StopReason.MODEL_UNAVAILABLE
        ProviderErrorKind.SERVER, ProviderErrorKind.BAD_REQUEST, ProviderErrorKind.CANCELLED,
        ProviderErrorKind.CONTEXT_TOO_LONG, ProviderErrorKind.BUDGET, null -> null
    }

    /**
     * Sub-agent rule (contract v2): a child's events stay under the PARENT session as progress lines tagged with the
     * role; the child never opens, completes or fails a session of its own, and its text is not mixed into the parent's
     * answer (its report comes back as the sub-agent tool's reply).
     */
    private fun subAgent(parentId: String, w: EngineEvent.SubAgent): List<RuntimeEvent> {
        val tag = "${w.role}·"
        return when (val e = w.event) {
            is EngineEvent.ToolStarted -> listOf(RuntimeEvent.ToolProgress(parentId, tag + e.call.name, e.detail))
            is EngineEvent.AwaitingApproval -> listOf(RuntimeEvent.ToolProgress(parentId, tag + e.call.name, e.summary))
            is EngineEvent.Refused -> listOf(RuntimeEvent.ToolProgress(parentId, tag + e.call.name, e.reason))
            is EngineEvent.ToolFinished -> listOf(RuntimeEvent.ToolProgress(parentId, tag + e.call.name, e.summary))
            is EngineEvent.Note -> listOf(RuntimeEvent.RuntimeLog(parentId, tag + e.title, e.detail))
            is EngineEvent.RunEnded -> listOf(RuntimeEvent.RuntimeLog(parentId, tag + e.end.name, e.detail))
            is EngineEvent.SubAgent -> subAgent(parentId, e)
            is EngineEvent.RunStarted, is EngineEvent.StepStarted, is EngineEvent.Text, is EngineEvent.Thinking,
            is EngineEvent.Approved, is EngineEvent.FilesChanged, is EngineEvent.UsageReport -> emptyList()
        }
    }
}
