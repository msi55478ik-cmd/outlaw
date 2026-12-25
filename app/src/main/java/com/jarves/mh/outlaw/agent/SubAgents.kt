package com.jarves.mh.outlaw.agent

import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolRegistry
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** Builds the child loop for one kind over the child's tool subset. Production: the same provider, gate, modes and context as the parent. */
fun interface ChildLoopFactory {
    /** [provider]: the parent's provider, or the critic's second provider when one is configured. */
    fun create(kind: SubAgentKind, tools: ToolRegistry, provider: ProviderConfig): AgentLoop
}

/**
 * The parent runs a sub-agent can find: H1b's NativeRunFactory registers each native run (input + emit) before
 * `loop.run` and unregisters it after ([run] does both). `spawn_agent` resolves its parent here by ToolContext.runId.
 */
class SubAgentHub {
    data class Parent(val input: RunInput, val emit: suspend (EngineEvent) -> Unit, val tools: ToolRegistry)

    private val runs = ConcurrentHashMap<String, Parent>()

    fun register(input: RunInput, tools: ToolRegistry, emit: suspend (EngineEvent) -> Unit) { runs[input.runId] = Parent(input, emit, tools) }
    fun unregister(runId: String) { runs.remove(runId) }
    operator fun get(runId: String): Parent? = runs[runId]

    /** Runs [loop] with the run registered for its sub-agents, always unregistered at the end. */
    suspend fun run(loop: AgentLoop, input: RunInput, tools: ToolRegistry, emit: suspend (EngineEvent) -> Unit): RunResult {
        register(input, tools, emit)
        try {
            return loop.run(input, emit)
        } finally {
            unregister(input.runId)
        }
    }
}

/**
 * Lane H4's [SubAgentRunner] (NATIVE_HARNESS.md §9). Each child is a full native loop with its kind's prompt, a tool
 * subset ([SubAgentShapes.tools]: the parent's own tool instances, so no new path around the approval broker), the kind's
 * step budget and a start mode that is never laxer than the parent's. Its events reach the parent's emit wrapped in
 * [EngineEvent.SubAgent], never bare. Its answer comes back summarised (last text, clipped) as one tool reply.
 *
 * RAM: at most [maxParallel] children at once on the phone (2, or 1 under memory pressure: the caller passes it), the
 * others wait for a slot; workers additionally run one at a time because they write the same workspace.
 * Budget: at most [maxChildrenPerRun] children per parent run; past it a spawn is answered with an error, nothing runs.
 */
class OutlawSubAgentRunner(
    private val loops: ChildLoopFactory,
    maxParallel: Int = 2,
    private val maxChildrenPerRun: Int = 8,
    private val summaryChars: Int = 4_000,
    private val verifyTool: (RunInput) -> Tool? = { null },
    private val toolsOf: (RunInput) -> ToolRegistry,
    /**
     * The parent runs' controls (RV-H4 SHOULD 5): a soft stop of the parent is passed to its children (their own
     * control in the same [RunControls], when the child loop opened one), and a child still running [stopGraceMs]
     * later is cancelled, so the parent never waits a child's whole time limit after « Stop ».
     */
    private val controls: RunControls? = null,
    private val stopGraceMs: Long = 15_000,
    private val pollMs: Long = 250,
) : SubAgentRunner {
    override val maxParallel: Int = maxParallel.coerceIn(1, 4)

    private val slots = Semaphore(this.maxParallel)
    private val writers = Mutex()
    private val counts = ConcurrentHashMap<String, AtomicInteger>()

    override suspend fun spawn(parent: RunInput, role: AgentRole, task: String, emit: suspend (EngineEvent) -> Unit): SubAgentReport =
        spawnKind(parent, SubAgentKind.forRole(role), task, emit)

    suspend fun spawnKind(
        parent: RunInput,
        kind: SubAgentKind,
        task: String,
        emit: suspend (EngineEvent) -> Unit,
        provider: ProviderConfig? = null,
    ): SubAgentReport {
        if (parent.parentRunId != null) {
            return SubAgentReport(kind.role, "refused: a sub-agent cannot start another sub-agent", RunEnd.FAILED)
        }
        val n = counts.getOrPut(parent.runId) { AtomicInteger() }.incrementAndGet()
        if (n > maxChildrenPerRun) {
            return SubAgentReport(kind.role, "refused: this run already used its $maxChildrenPerRun sub-agents", RunEnd.FAILED)
        }
        val childId = "${parent.runId}.sub$n-${kind.wire}"
        val tools = SubAgentShapes.tools(kind, toolsOf(parent), verifyTool(parent))
        val input = RunInput(
            runId = childId,
            context = parent.context.copy(runId = childId),
            startMode = SubAgentShapes.startMode(kind, parent.startMode),
            provider = provider ?: parent.provider,
            prompt = "${kind.brief}\n\n$task".trim(),
            limits = SubAgentShapes.limits(kind, parent.limits),
            role = kind.role,
            parentRunId = parent.runId,
        )
        val wrapped: suspend (EngineEvent) -> Unit = { ev -> emit(EngineEvent.SubAgent(parent.runId, childId, kind.wire, ev)) }
        val result = followParentStop(parent.runId, childId) {
            slots.withPermit {
                if (kind == SubAgentKind.WORKER) writers.withLock { loops.create(kind, tools, input.provider).run(input, wrapped) }
                else loops.create(kind, tools, input.provider).run(input, wrapped)
            }
        }
        val answer = lastText(result.transcript)
        val summary = buildString {
            append(SubAgentReports.clip(answer.ifBlank { "(no answer)" }, summaryChars))
            if (result.end !in setOf(RunEnd.DONE, RunEnd.VERIFIED, RunEnd.UNVERIFIED)) {
                append("\n(sub-agent ended ${result.end}${if (result.detail.isNotBlank()) ": ${result.detail.take(200)}" else ""})")
            }
        }
        return SubAgentReport(kind.role, summary, result.end, SubAgentReports.findings(answer))
    }

    /** Runs [body] (the child); a parent soft stop stops the child, then cancels it after [stopGraceMs]. */
    private suspend fun followParentStop(parentId: String, childId: String, body: suspend () -> RunResult): RunResult {
        val c = controls ?: return body()
        if (c[parentId]?.stopRequested == true) return RunResult(RunEnd.CANCELLED, emptyList(), 0, "the parent run was stopped")
        return coroutineScope {
            val child = async { body() }
            val watcher = launch {
                while (child.isActive) {
                    if (c[parentId]?.stopRequested == true) {
                        c[childId]?.requestStop()
                        withTimeoutOrNull(stopGraceMs) { child.join() }
                        if (child.isActive) child.cancel(CancellationException("the parent run was stopped"))
                        break
                    }
                    delay(pollMs)
                }
            }
            try {
                child.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive() // the parent itself was cancelled → propagate
                RunResult(RunEnd.CANCELLED, emptyList(), 0, "the parent run was stopped")
            } finally {
                watcher.cancel()
            }
        }
    }

    /** Forget a finished parent's counter (H1b calls it with [SubAgentHub.unregister]). */
    fun forget(parentRunId: String) { counts.remove(parentRunId) }

    private fun lastText(transcript: List<ModelMessage>): String =
        transcript.asReversed().filterIsInstance<ModelMessage.Assistant>().map { it.text.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
}

/** Parsing a child's answer. Pure. */
object SubAgentReports {
    private val structured = Regex("""^(FINDING|CLAIM|PASS|FAIL)\|.*""")

    fun clip(text: String, max: Int): String =
        if (text.length <= max) text else text.take(max * 2 / 3) + "\n… [cut " + (text.length - max) + " chars] …\n" + text.takeLast(max / 3)

    /** The structured lines (FINDING|…, CLAIM|…, PASS|…, FAIL|…) of a critic / fact-checker / verifier answer. */
    fun findings(answer: String): List<String> = answer.lines().map { it.trim().trimStart('-', '*', ' ') }.filter { structured.matches(it) }
}
