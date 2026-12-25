package com.jarves.mh.outlaw.agui

import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.RunEnd

/**
 * 0.2.5 item 7: [EngineEvent] (what the native loop emits) → AG-UI. One adapter per run stream; it opens a text message
 * on the first words of a step and closes it before a tool call or the step's end, so the stream always verifies.
 * Thinking and usage stay ours (no AG-UI event); a call waiting for the person and a parked run end as an interrupt.
 */
class EngineEventAdapter(private val threadId: String) {
    private var step: String? = null
    private var message: String? = null
    private var messages = 0
    private val waiting = LinkedHashMap<String, String>()

    fun map(e: EngineEvent): List<AgUiEvent> = when (e) {
        is EngineEvent.RunStarted -> listOf(AgUiEvent.RunStarted(threadId, e.runId))
        is EngineEvent.StepStarted -> closeStep() + AgUiEvent.StepStarted("step-${e.step}").also { step = it.stepName }
        is EngineEvent.Text -> if (e.text.isEmpty()) emptyList() else openMessage(e.runId) + AgUiEvent.TextMessageContent(message!!, e.text)
        is EngineEvent.ToolStarted -> closeMessage() + listOf(
            AgUiEvent.ToolCallStart(e.call.id, e.call.name),
            AgUiEvent.ToolCallArgs(e.call.id, e.call.argumentsJson),
            AgUiEvent.ToolCallEnd(e.call.id),
        )
        is EngineEvent.ToolFinished -> {
            waiting.remove(e.call.id)
            listOf(AgUiEvent.ToolCallResult("${e.call.id}-result", e.call.id, (if (e.failed) "error: " else "") + e.summary))
        }
        is EngineEvent.AwaitingApproval -> { waiting[e.call.id] = e.summary; closeMessage() + AgUiEvent.Custom("approval", e.summary) }
        is EngineEvent.Approved -> { waiting.remove(e.call.id); emptyList() }
        is EngineEvent.Refused -> { waiting.remove(e.call.id); listOf(AgUiEvent.Custom("refused", e.reason)) }
        is EngineEvent.Note -> listOf(AgUiEvent.Custom("note", e.title + (if (e.detail.isNotBlank()) " — " + e.detail else "")))
        is EngineEvent.RunEnded -> when (e.end) {
            RunEnd.FAILED -> closeMessage() + AgUiEvent.RunError(e.detail.ifBlank { "failed" }, e.error?.name)
            RunEnd.CANCELLED -> closeMessage() + AgUiEvent.RunError(e.detail.ifBlank { "cancelled" }, "CANCELLED")
            RunEnd.PARKED -> closeStep() + AgUiEvent.RunFinished(threadId, e.runId, interrupts(e.detail))
            else -> closeStep() + AgUiEvent.RunFinished(threadId, e.runId)
        }
        is EngineEvent.Thinking, is EngineEvent.FilesChanged, is EngineEvent.UsageReport, is EngineEvent.SubAgent -> emptyList()
    }

    private fun interrupts(detail: String): List<AgUiEvent.Interrupt> =
        if (waiting.isEmpty()) listOf(AgUiEvent.Interrupt("i-0", null, detail.ifBlank { "waiting" }))
        else waiting.entries.mapIndexed { k, (call, why) -> AgUiEvent.Interrupt("i-$k", call, why) }

    private fun openMessage(runId: String): List<AgUiEvent> {
        if (message != null) return emptyList()
        messages++
        val id = "$runId-m$messages"
        message = id
        return listOf(AgUiEvent.TextMessageStart(id))
    }

    private fun closeMessage(): List<AgUiEvent> {
        val m = message ?: return emptyList()
        message = null
        return listOf(AgUiEvent.TextMessageEnd(m))
    }

    private fun closeStep(): List<AgUiEvent> {
        val out = closeMessage().toMutableList()
        step?.let { out += AgUiEvent.StepFinished(it) }
        step = null
        return out
    }
}
