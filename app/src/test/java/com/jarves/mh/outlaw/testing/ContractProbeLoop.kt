package com.jarves.mh.outlaw.testing

import com.jarves.mh.outlaw.agent.AgentLoop
import com.jarves.mh.outlaw.agent.RunInput
import com.jarves.mh.outlaw.agent.RunResult
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.OpaqueBlock
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.UsageTotals
import com.jarves.mh.outlaw.provider.ModelProvider
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalModeSource
import com.jarves.mh.outlaw.tool.GateResult
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolPolicy
import com.jarves.mh.outlaw.tool.ToolRegistry

/**
 * The smallest loop the contract allows, kept in tests only: it proves the interfaces are enough to run
 * model → tools (through [ToolGate]) → model. H1's real loop adds retries, limits on time, context, steering,
 * checkpoints and the Vérifié gate, and must pass the same EngineContractTest scenarios.
 */
class ContractProbeLoop(
    private val provider: ModelProvider,
    private val tools: ToolRegistry,
    private val gate: ToolGate,
    private val modes: ApprovalModeSource,
) : AgentLoop {
    override suspend fun run(input: RunInput, emit: suspend (EngineEvent) -> Unit): RunResult {
        val id = input.runId
        val transcript = input.history.toMutableList()
        transcript += ModelMessage.User(input.prompt, input.imagePaths)
        emit(EngineEvent.RunStarted(id))
        var usage = UsageTotals()
        var step = 0
        while (step < input.limits.maxSteps) {
            step++
            emit(EngineEvent.StepStarted(id, step))
            input.steering?.invoke()?.forEach { transcript += ModelMessage.User(it) }
            val text = StringBuilder()
            val names = linkedMapOf<String, String>()
            val args = linkedMapOf<String, StringBuilder>()
            val signatures = mutableMapOf<String, String>()
            val opaque = mutableListOf<OpaqueBlock>()
            var finish: FinishReason? = null
            var failure: ProviderError? = null
            val request = ModelRequest(input.provider.model, "system", transcript.toList(), tools.specs)
            provider.stream(request).collect { e ->
                when (e) {
                    is ModelEvent.TextDelta -> { text.append(e.text); emit(EngineEvent.Text(id, e.text)) }
                    is ModelEvent.ThinkingDelta -> emit(EngineEvent.Thinking(id, e.text))
                    is ModelEvent.ProviderState ->
                        if (e.callId != null) signatures[e.callId] = e.block.payload else opaque += e.block
                    is ModelEvent.ToolCallStart -> { names[e.id] = e.name; args[e.id] = StringBuilder() }
                    is ModelEvent.ToolCallArgs -> args.getValue(e.id).append(e.fragment)
                    is ModelEvent.ToolCallEnd -> Unit
                    is ModelEvent.Usage -> {
                        usage += UsageTotals.of(e)
                        emit(EngineEvent.UsageReport(id, e.inputTokens, e.outputTokens, e.cachedInputTokens, e.cacheWriteTokens, e.reasoningTokens))
                    }
                    is ModelEvent.Finished -> finish = e.reason
                    is ModelEvent.Failed -> failure = e.error
                }
            }
            failure?.let { f ->
                emit(EngineEvent.RunEnded(id, RunEnd.FAILED, f.message, f.kind))
                return RunResult(RunEnd.FAILED, transcript, step, f.message, f.kind, usage)
            }
            val calls = names.map { (callId, name) -> ToolCall(callId, name, args.getValue(callId).toString(), signatures[callId]) }
            transcript += ModelMessage.Assistant(text.toString(), calls, opaque.toList())
            if (calls.isEmpty() || finish != FinishReason.TOOL_USE) {
                emit(EngineEvent.RunEnded(id, RunEnd.DONE))
                return RunResult(RunEnd.DONE, transcript, step, usage = usage)
            }
            for (call in calls) transcript += runCall(input, call, emit)
        }
        emit(EngineEvent.RunEnded(id, RunEnd.STEP_LIMIT, "step limit"))
        return RunResult(RunEnd.STEP_LIMIT, transcript, step, "step limit", usage = usage)
    }

    private suspend fun runCall(input: RunInput, call: ToolCall, emit: suspend (EngineEvent) -> Unit): ModelMessage.ToolReply {
        val id = input.runId
        val tool = tools[call.name]
            ?: return ModelMessage.ToolReply(call.id, call.name, "unknown tool", isError = true)
        val mode = ToolPolicy.stricter(input.startMode, modes.modeFor(input.context.projectId))
        val result = gate.clear(
            mode,
            tool.spec.access,
            buildAsk = { ApprovalAsk(id, input.context.projectSlug, call, tool.preview(call, input.context)) },
            onAsking = { emit(EngineEvent.AwaitingApproval(id, call, it.preview.summary)) },
        )
        return when (result) {
            is GateResult.Blocked -> {
                emit(EngineEvent.Refused(id, call, result.reason.name))
                ModelMessage.ToolReply(call.id, call.name, "refused: ${result.reason.name}; the action did not happen", isError = true)
            }
            is GateResult.Cleared -> {
                if (result.asked) emit(EngineEvent.Approved(id, call))
                emit(EngineEvent.ToolStarted(id, call, call.argumentsJson))
                val out = tool.run(call, input.context)
                emit(EngineEvent.ToolFinished(id, call, out.summary, out.isError))
                ModelMessage.ToolReply(call.id, call.name, out.content.take(input.limits.maxToolOutputChars), out.isError, out.imagePaths)
            }
        }
    }

    /** Kept for lanes written against 02bacaa; the v2 probe ends FAILED with the error kind instead of throwing. */
    class ProbeFailure(message: String) : RuntimeException(message)
}
