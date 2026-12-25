package com.jarves.mh.outlaw.agui

import org.json.JSONArray
import org.json.JSONObject

/**
 * 0.2.5 item 7 (LOOP_STUDY_025 §4): the AG-UI event stream (ag-ui-protocol/ag-ui, MIT — types read from its Kotlin
 * SDK `Events.kt`, © Mark Fogle, MIT; our own Kotlin, org.json instead of kotlinx-serialization, no Ktor). The subset
 * Outlaw emits: run, step, text message, tool call, custom. A run waiting for the person ends with outcome « interrupt ».
 */
sealed interface AgUiEvent {
    val type: String

    fun toJson(): JSONObject = JSONObject().put("type", type).also { fill(it) }

    fun fill(o: JSONObject)

    data class Interrupt(val id: String, val toolCallId: String?, val reason: String)

    data class RunStarted(val threadId: String, val runId: String) : AgUiEvent {
        override val type = "RUN_STARTED"
        override fun fill(o: JSONObject) { o.put("threadId", threadId).put("runId", runId) }
    }

    data class RunFinished(val threadId: String, val runId: String, val interrupts: List<Interrupt> = emptyList()) : AgUiEvent {
        override val type = "RUN_FINISHED"
        val outcome: String get() = if (interrupts.isEmpty()) "success" else "interrupt"
        override fun fill(o: JSONObject) {
            o.put("threadId", threadId).put("runId", runId)
            val out = JSONObject().put("type", outcome)
            if (interrupts.isNotEmpty()) out.put("interrupts", JSONArray(interrupts.map { i ->
                JSONObject().put("id", i.id).put("reason", i.reason).also { j -> i.toolCallId?.let { j.put("toolCallId", it) } }
            }))
            o.put("outcome", out)
        }
    }

    data class RunError(val message: String, val code: String? = null) : AgUiEvent {
        override val type = "RUN_ERROR"
        override fun fill(o: JSONObject) { o.put("message", message); code?.let { o.put("code", it) } }
    }

    data class StepStarted(val stepName: String) : AgUiEvent {
        override val type = "STEP_STARTED"
        override fun fill(o: JSONObject) { o.put("stepName", stepName) }
    }

    data class StepFinished(val stepName: String) : AgUiEvent {
        override val type = "STEP_FINISHED"
        override fun fill(o: JSONObject) { o.put("stepName", stepName) }
    }

    data class TextMessageStart(val messageId: String, val role: String = "assistant") : AgUiEvent {
        override val type = "TEXT_MESSAGE_START"
        override fun fill(o: JSONObject) { o.put("messageId", messageId).put("role", role) }
    }

    data class TextMessageContent(val messageId: String, val delta: String) : AgUiEvent {
        override val type = "TEXT_MESSAGE_CONTENT"
        override fun fill(o: JSONObject) { o.put("messageId", messageId).put("delta", delta) }
    }

    data class TextMessageEnd(val messageId: String) : AgUiEvent {
        override val type = "TEXT_MESSAGE_END"
        override fun fill(o: JSONObject) { o.put("messageId", messageId) }
    }

    data class ToolCallStart(val toolCallId: String, val toolCallName: String, val parentMessageId: String? = null) : AgUiEvent {
        override val type = "TOOL_CALL_START"
        override fun fill(o: JSONObject) { o.put("toolCallId", toolCallId).put("toolCallName", toolCallName); parentMessageId?.let { o.put("parentMessageId", it) } }
    }

    data class ToolCallArgs(val toolCallId: String, val delta: String) : AgUiEvent {
        override val type = "TOOL_CALL_ARGS"
        override fun fill(o: JSONObject) { o.put("toolCallId", toolCallId).put("delta", delta) }
    }

    data class ToolCallEnd(val toolCallId: String) : AgUiEvent {
        override val type = "TOOL_CALL_END"
        override fun fill(o: JSONObject) { o.put("toolCallId", toolCallId) }
    }

    data class ToolCallResult(val messageId: String, val toolCallId: String, val content: String) : AgUiEvent {
        override val type = "TOOL_CALL_RESULT"
        override fun fill(o: JSONObject) { o.put("messageId", messageId).put("toolCallId", toolCallId).put("content", content).put("role", "tool") }
    }

    data class Custom(val name: String, val value: String) : AgUiEvent {
        override val type = "CUSTOM"
        override fun fill(o: JSONObject) { o.put("name", name).put("value", value) }
    }
}

/**
 * Port of the SDK's `EventVerifier` idea (MIT): refuses a stream in an order a client could not draw — nothing before
 * RUN_STARTED, content only inside a started message, a result only for an ended call, nothing open at the run's end,
 * nothing after it but a new run. [accept] = null when the event is fine, else why.
 */
class AgUiVerifier {
    private var running = false
    private var ended = false
    private val openMessages = HashSet<String>()
    private val openCalls = HashSet<String>()
    private val endedCalls = HashSet<String>()
    private val openSteps = HashSet<String>()

    fun accept(e: AgUiEvent): String? {
        if (e is AgUiEvent.RunStarted) {
            if (running) return "RUN_STARTED while a run is open"
            running = true; ended = false
            openMessages.clear(); openCalls.clear(); endedCalls.clear(); openSteps.clear()
            return null
        }
        if (e is AgUiEvent.RunError) { running = false; ended = true; return null }
        if (!running) return if (ended) "${e.type} after the run ended" else "${e.type} before RUN_STARTED"
        return when (e) {
            is AgUiEvent.TextMessageStart -> if (!openMessages.add(e.messageId)) "message ${e.messageId} started twice" else null
            is AgUiEvent.TextMessageContent -> if (e.messageId !in openMessages) "content for message ${e.messageId} not started" else null
            is AgUiEvent.TextMessageEnd -> if (!openMessages.remove(e.messageId)) "end of message ${e.messageId} not started" else null
            is AgUiEvent.ToolCallStart -> if (!openCalls.add(e.toolCallId) || e.toolCallId in endedCalls) "tool call ${e.toolCallId} started twice" else null
            is AgUiEvent.ToolCallArgs -> if (e.toolCallId !in openCalls) "args for tool call ${e.toolCallId} not started" else null
            is AgUiEvent.ToolCallEnd -> if (!openCalls.remove(e.toolCallId)) "end of tool call ${e.toolCallId} not started" else { endedCalls += e.toolCallId; null }
            is AgUiEvent.ToolCallResult -> if (e.toolCallId !in endedCalls) "result for tool call ${e.toolCallId} before its end" else null
            is AgUiEvent.StepStarted -> if (!openSteps.add(e.stepName)) "step ${e.stepName} started twice" else null
            is AgUiEvent.StepFinished -> if (!openSteps.remove(e.stepName)) "step ${e.stepName} finished but not started" else null
            is AgUiEvent.RunFinished -> when {
                openMessages.isNotEmpty() -> "RUN_FINISHED with message ${openMessages.first()} open"
                openCalls.isNotEmpty() -> "RUN_FINISHED with tool call ${openCalls.first()} open"
                else -> { running = false; ended = true; null }
            }
            is AgUiEvent.Custom -> null
            is AgUiEvent.RunStarted, is AgUiEvent.RunError -> null
        }
    }
}
