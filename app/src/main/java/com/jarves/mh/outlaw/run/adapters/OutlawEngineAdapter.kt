package com.jarves.mh.outlaw.run.adapters

import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.outlaw.agent.NativeRun
import com.jarves.mh.outlaw.agent.RunInput
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.EngineEventMapping
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.run.EngineAdapter
import com.jarves.mh.outlaw.run.EngineId
import com.jarves.mh.outlaw.run.FileRunJournal
import com.jarves.mh.outlaw.run.RunSpec
import com.jarves.mh.outlaw.run.SteerableEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * The native Outlaw engine behind the host (NATIVE_HARNESS §4, §11): wraps the AgentLoop built per run by [prepare]
 * (production: lane H1b's NativeRunFactory — the person's key, H3 tools through the « Demander » broker, H5 context).
 *
 * The transcript is saved to the run journal (`transcript.jsonl`) at every step boundary and on every tool event, rebuilt
 * from the loop's own events (assistant text, tool calls, tool results), and replaced by the loop's exact transcript when the run ends. A
 * resume reads it back as [RunInput.history]: the acknowledged prompt is never sent again, and a call that was waiting
 * for approval (or still running) when the process died is answered "not done" in the history — the model asks again,
 * through the broker; an approval is never replayed.
 */
class OutlawEngineAdapter(
    private val scope: CoroutineScope,
    private val journal: FileRunJournal,
    private val prepare: suspend (RunSpec) -> NativeRun,
    /** The host's spec lookup, for a resume. */
    private val specFor: (String) -> RunSpec?,
) : EngineAdapter, SteerableEngine {
    override val id: EngineId = EngineId.OUTLAW

    private val jobs = ConcurrentHashMap<String, Job>()
    private val inbox = ConcurrentHashMap<String, ConcurrentLinkedQueue<String>>()

    override suspend fun start(spec: RunSpec, emit: suspend (RuntimeEvent) -> Unit): String {
        launchRun(spec, spec.prompt, emptyList(), emit)
        return spec.runId
    }

    override suspend fun resume(runId: String, engineSessionId: String, emit: suspend (RuntimeEvent) -> Unit): Boolean {
        val spec = specFor(runId) ?: return false
        val history = closeOpenCalls(journal.loadTranscript(runId))
        if (history.isEmpty()) return false
        launchRun(spec, CliEngineAdapter.RESUME_PROMPT, history, emit)
        return true
    }

    override suspend fun steer(runId: String, text: String): Boolean {
        if (jobs[runId]?.isActive != true) return false
        inbox.getOrPut(runId) { ConcurrentLinkedQueue() }.add(text)
        return true
    }

    override suspend fun stop(runId: String) {
        jobs[runId]?.cancel()
    }

    private suspend fun launchRun(spec: RunSpec, prompt: String, history: List<ModelMessage>, emit: suspend (RuntimeEvent) -> Unit) {
        val run = prepare(spec)
        val queue = inbox.getOrPut(spec.runId) { ConcurrentLinkedQueue() }
        val input = RunInput(
            runId = spec.runId,
            context = run.context,
            startMode = run.startMode,
            provider = spec.provider ?: run.config,
            prompt = prompt,
            history = history,
            limits = spec.limits ?: run.limits,
            imagePaths = if (history.isEmpty()) spec.imagePaths else emptyList(),
            parentRunId = spec.parentRunId,
            steering = { generateSequence { queue.poll() }.toList() },
        )
        val shadow = ShadowTranscript(history + ModelMessage.User(prompt, input.imagePaths))
        journal.saveTranscript(spec.runId, shadow.messages())
        jobs[spec.runId] = scope.launch {
            var ended = false
            try {
                val result = run.loop.run(input) { e ->
                    if (shadow.on(e)) journal.saveTranscript(spec.runId, shadow.messages())
                    if (e is EngineEvent.RunEnded) ended = true
                    EngineEventMapping.toRuntime(e).forEach { emit(it) }
                }
                journal.saveTranscript(spec.runId, result.transcript)
            } finally {
                jobs.remove(spec.runId)
                if (!ended) withContext(NonCancellable) {
                    journal.saveTranscript(spec.runId, shadow.messages())
                    emit(RuntimeEvent.SessionFailed(spec.runId, "Arrêté", StopReason.USER))
                }
            }
        }
    }

    /**
     * The transcript as of the loop's last tool event (MUST 2, RV-H6a): saved at every step boundary AND on every
     * ToolStarted / AwaitingApproval / ToolFinished / Refused, so after a hard kill (no finally runs) a call that already
     * ran in the current step is in the history with its reply and is never re-executed on resume. A call that STARTED
     * but has no reply is answered [NOT_DONE_STARTED] (it may have partly run); one that was only waiting for approval,
     * [NOT_DONE].
     */
    private class ShadowTranscript(start: List<ModelMessage>) {
        private val done = start.toMutableList()
        private val text = StringBuilder()
        private val calls = mutableListOf<ToolCall>()
        private val started = mutableSetOf<String>()
        private val replies = mutableListOf<ModelMessage.ToolReply>()

        fun messages(): List<ModelMessage> = closeOpenCalls(done + pending())

        private fun pending(): List<ModelMessage> {
            if (text.isEmpty() && calls.isEmpty()) return emptyList()
            val replied = replies.mapTo(HashSet()) { it.callId }
            val cut = calls.filter { it.id in started && it.id !in replied }
                .map { ModelMessage.ToolReply(it.id, it.name, NOT_DONE_STARTED, isError = true) }
            return listOf(ModelMessage.Assistant(text.toString(), calls.toList())) + replies + cut
        }

        /** True when the transcript changed in a way that must be on disk now (a step boundary or a tool event). */
        fun on(e: EngineEvent): Boolean = when (e) {
            is EngineEvent.StepStarted -> { fold(); true }
            is EngineEvent.Text -> { text.append(e.text); false }
            is EngineEvent.ToolStarted -> { add(e.call); started += e.call.id; true }
            is EngineEvent.AwaitingApproval -> { add(e.call); true }
            is EngineEvent.ToolFinished -> { add(e.call); reply(ModelMessage.ToolReply(e.call.id, e.call.name, e.summary, e.failed)); true }
            is EngineEvent.Refused -> { add(e.call); reply(ModelMessage.ToolReply(e.call.id, e.call.name, "refused: " + e.reason, true)); true }
            is EngineEvent.RunEnded -> { fold(); true }
            else -> false
        }

        private fun add(c: ToolCall) { if (calls.none { it.id == c.id }) calls += c }

        private fun reply(r: ModelMessage.ToolReply) { if (replies.none { it.callId == r.callId }) replies += r }

        private fun fold() {
            done += pending()
            text.clear(); calls.clear(); replies.clear(); started.clear()
        }
    }

    companion object {
        const val NOT_DONE = "not done: Outlaw restarted before this action finished or was approved; nothing was approved. Ask again if it is still needed."
        /** A call that had STARTED when the process died: it may have partly run (MUST 2, RV-H6a). */
        const val NOT_DONE_STARTED = "interrupted: Outlaw restarted while this action was running; it may have partly run. Check its effect (read the files, the git status) before doing it again."

        /** Every tool call without a reply gets a "not done" error reply, so the history is valid on every provider. */
        fun closeOpenCalls(messages: List<ModelMessage>): List<ModelMessage> {
            val out = mutableListOf<ModelMessage>()
            var i = 0
            while (i < messages.size) {
                val m = messages[i]
                out += m
                i++
                if (m is ModelMessage.Assistant && m.toolCalls.isNotEmpty()) {
                    val replied = mutableSetOf<String>()
                    while (i < messages.size && messages[i] is ModelMessage.ToolReply) {
                        val r = messages[i] as ModelMessage.ToolReply
                        out += r
                        replied += r.callId
                        i++
                    }
                    m.toolCalls.filter { it.id !in replied }.forEach { c -> out += ModelMessage.ToolReply(c.id, c.name, NOT_DONE, isError = true) }
                }
            }
            return out
        }
    }
}
