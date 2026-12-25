package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.LoopLimits
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.UsageTotals
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.tool.ToolContext

/** Everything one native run needs to start (or resume: [history] holds the persisted transcript). */
data class RunInput(
    val runId: String,
    val context: ToolContext,
    /** The mode at start; the gate uses the stricter of this and the live mode for every call. */
    val startMode: ProjectApprovalMode,
    val provider: ProviderConfig,
    val prompt: String,
    val history: List<ModelMessage> = emptyList(),
    val limits: LoopLimits = LoopLimits(),
    val role: AgentRole = AgentRole.MAIN,
    /** Images attached to [prompt] (sent as image parts of the first User message). */
    val imagePaths: List<String> = emptyList(),
    /** Set for a sub-agent run: the run whose emit receives this run's events wrapped in EngineEvent.SubAgent. */
    val parentRunId: String? = null,
    /**
     * Steering inbox (item 38): the loop drains it at every tool boundary / step start and appends each text as a
     * User message before the next model call; null = no steering. Never blocks (returns what is queued, maybe nothing).
     */
    val steering: (suspend () -> List<String>)? = null,
    /**
     * beta3 (chantier 4): the chat session this run belongs to — its system prompt is frozen from the session's first
     * request ([SessionPrefix]) and later changes are tail-injected. Null = per-run prompt as before (sub-agents, bench).
     */
    val sessionKey: String? = null,
)

/** How a run ended, plus what it leaves for the next turn / resume. */
data class RunResult(
    val end: RunEnd,
    val transcript: List<ModelMessage>,
    val steps: Int,
    val detail: String = "",
    /** The provider failure behind end == FAILED (or PARKED on quota), so the host can type the stop reason. */
    val error: ProviderErrorKind? = null,
    val usage: UsageTotals = UsageTotals(),
)

/**
 * The native agent loop (H1): plan → model step → tool calls through ToolGate → observe → repeat, until the model
 * ends its turn, a limit is hit, or the run is cancelled. Emits [EngineEvent]s through [emit] in order; suspends
 * while a call waits for approval. Cancelling the calling coroutine ends with RunEnd.CANCELLED after the current
 * tool returns (tools are cancellable; a PRoot process is killed). Never throws for model, tool or approval failures.
 */
interface AgentLoop {
    suspend fun run(input: RunInput, emit: suspend (EngineEvent) -> Unit): RunResult
}

/** Built-in sub-agent roles (H4). Each has its own system prompt, tool subset and step budget. */
enum class AgentRole(val readOnly: Boolean) {
    MAIN(false),
    /** Reads the project to answer one question; read tools only. */
    EXPLORER(true),
    /** Runs the project's checks and judges the diff against the request; read tools + the verify command. */
    VERIFIER(true),
    /** Second-model review of the diff; read tools only; returns findings, never edits. */
    CRITIC(true),
    /** A bounded parallel worker on a sub-task (counts against the RAM slots). */
    WORKER(false),
}

/** A sub-agent's answer to its parent, folded into the parent's transcript as one tool reply. */
data class SubAgentReport(val role: AgentRole, val summary: String, val end: RunEnd, val findings: List<String> = emptyList())

/**
 * Spawns sub-agents as tools of the main loop (H4). [maxParallel] is enforced against the phone's RAM.
 * The child runs with its own runId and parentRunId = parent.runId; every event it emits reaches [spawn]'s [emit]
 * wrapped as EngineEvent.SubAgent(parent.runId, childRunId, role.name, event) — never bare (contract v2).
 */
interface SubAgentRunner {
    val maxParallel: Int
    suspend fun spawn(parent: RunInput, role: AgentRole, task: String, emit: suspend (EngineEvent) -> Unit): SubAgentReport
}

/** The « Vérifié » gate (H4): a run may only end DONE→VERIFIED when the project's checks pass. */
sealed interface VerifyVerdict {
    data class Passed(val command: String, val summary: String) : VerifyVerdict
    data class Failed(val command: String, val output: String) : VerifyVerdict
    /** No test/lint command known for this project: the run ends UNVERIFIED and says what was (not) checked. */
    data object NoCheck : VerifyVerdict
    /** The person chose « Terminer sans vérifier ». */
    data object Overridden : VerifyVerdict
}

interface VerifiedGate {
    suspend fun verify(context: ToolContext): VerifyVerdict
}
