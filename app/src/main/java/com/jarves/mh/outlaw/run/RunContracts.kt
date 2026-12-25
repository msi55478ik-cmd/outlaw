package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.outlaw.core.LoopLimits
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.UsageTotals
import com.jarves.mh.outlaw.provider.ProviderConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * The RunHost seam (C25 22:23Z: R1 folded into H6). Runs are owned by an app-scoped host held by the Application and
 * kept alive by the foreground RunService, NOT by MainViewModel.viewModelScope. CLI engines (agy, Claude, dsh, ACP)
 * and the native Outlaw engine all start through it; the UI only observes [runs] and [events].
 */
enum class EngineId(val stableId: String) {
    OUTLAW("outlaw"),
    CLAUDE_CODE("claude-code"),
    DEEPSEEK_HARNESS("deepseek-harness"),
    ANTIGRAVITY("antigravity"),
    CURSOR("cursor"),
    COPILOT("copilot"),
    HERMES_AGENT("hermes-agent"),
    OPENCLAW("openclaw"),
    GEMINI_CLI("gemini-cli"),
    CODEX("codex"),
}

/** Conditions a queued run waits for (R2). */
enum class RunCondition { AFTER_PREVIOUS, AFTER_PREVIOUS_PASSED, NETWORK, UNMETERED, CHARGING }

data class RunSpec(
    val runId: String,
    val engine: EngineId,
    val projectId: String,
    val chatId: String,
    val prompt: String,
    /**
     * The approval mode captured at submit and persisted with the spec (§0.4): a queued or resumed run uses
     * ToolPolicy.stricter(startMode, live mode), so it is never upgraded to Auto by a later project switch.
     */
    val startMode: ProjectApprovalMode,
    val conditions: Set<RunCondition> = setOf(RunCondition.NETWORK),
    /** Native engine only: provider, model and key alias; null = the project's default engine settings. */
    val provider: ProviderConfig? = null,
    /** Native engine only: the ModelProfile id to use; null = ModelProfiles.profileFor(provider). */
    val profileId: String? = null,
    val imagePaths: List<String> = emptyList(),
    /** Native engine only: null = LoopLimits() defaults. */
    val limits: LoopLimits? = null,
    /** A sub-agent / WORKER run: the run it belongs to (its events show under that run). */
    val parentRunId: String? = null,
    /**
     * F5 S7: the model the run asks of its [engine] (an agent routine: the agent's own model); null = the engine's own
     * current model. The native engine reads [provider] instead.
     */
    val model: String? = null,
)

enum class RunState {
    QUEUED,
    STARTING,
    RUNNING,
    /** Waiting for the person's answer to an approval: holds its slot, notifies, never auto-approves. */
    PARKED,
    /** The network dropped; the host retries with backoff and resumes the engine session. */
    WAITING_NETWORK,
    DONE,
    FAILED,
    CANCELLED,
}

data class RunStatus(
    val spec: RunSpec,
    val state: RunState,
    val step: Int = 0,
    /** Last RuntimeEvent sequence number delivered; a resumed UI replays from here. */
    val lastSeq: Long = 0,
    val detail: String = "",
    /** Set once the run ended (VERIFIED/UNVERIFIED drive the « Vérifié » badge; PARKED = waiting, state PARKED). */
    val end: RunEnd? = null,
    /** Typed reason of a FAILED/CANCELLED end (EngineEventMapping.stopReasonFor), null = classify [detail]. */
    val stopReason: StopReason? = null,
    /** Sum of the run's UsageReport steps: the token/cost meter, the budget cap, the cache-savings line. */
    val usage: UsageTotals = UsageTotals(),
    /**
     * IH27 (RV-IH26 N-1): a stable code for how the host ended the run ([RunEndCode]), stored with the run (status.json
     * "code"). Logic keys on it, never on the localized [detail]. Null = no code (a journal written before 1.2.3, or an end
     * that needs none).
     */
    val endCode: String? = null,
)

/** IH27 (RV-IH26 N-1): stable end codes stored with a run, so nothing compares a run's detail with UI text. */
object RunEndCode {
    /** Recovered after a restart, nobody resumed it: FAILED « Interrompue par un redémarrage ». */
    const val RESTART_INTERRUPTED = "restart_interrupted"
    /** The engine could not resume it after a restart: FAILED « Reprise impossible après le redémarrage d’Outlaw ». */
    const val RESTART_RESUME_IMPOSSIBLE = "restart_resume_impossible"
    val RESTART: Set<String> = setOf(RESTART_INTERRUPTED, RESTART_RESUME_IMPOSSIBLE)
}

/** A sequenced event, so a UI that comes back after process death or ViewModel clear replays exactly once. */
data class SequencedEvent(val seq: Long, val runId: String, val event: RuntimeEvent)

interface RunHost {
    val runs: StateFlow<List<RunStatus>>
    /** Persists the spec first (RunJournal), then queues or starts it. Returns at once. */
    suspend fun submit(spec: RunSpec)
    /** Events of one run from [afterSeq] (journal replay, then live). */
    fun events(runId: String, afterSeq: Long = 0): Flow<SequencedEvent>
    /** Queued to the next tool boundary of a running run (native) or the next turn (CLI). */
    suspend fun steer(runId: String, text: String)
    suspend fun cancel(runId: String)
}

/**
 * What every engine gives the host. The four CLI bridges adapt via their RuntimeBridge; the native engine wraps
 * AgentLoop. [resume] continues an engine session after a drop or a process restart without re-sending a prompt
 * the engine already acknowledged and without replaying any approval.
 */
interface EngineAdapter {
    val id: EngineId
    suspend fun start(spec: RunSpec, emit: suspend (RuntimeEvent) -> Unit): String
    suspend fun resume(runId: String, engineSessionId: String, emit: suspend (RuntimeEvent) -> Unit): Boolean
    suspend fun stop(runId: String)

    /**
     * F5 R3 S-R2-1: the host ended [runId] itself (stop, cancel, time cap, failure) — whatever the engine said or did not
     * say. An adapter that holds a one-session resource for that run lets it go here. Called after the run is terminal.
     */
    fun onRunEnded(runId: String) {}
}

/**
 * Append-only journal per run (H6): survives process death; the host rebuilds [RunHost.runs] from it on start.
 * [saveStatus] persists the whole [RunStatus] (spec with startMode, end, stopReason, usage), so the badge, the meter and
 * a parked run's waiting state survive a restart even though RuntimeEvent carries no usage.
 */
interface RunJournal {
    suspend fun append(runId: String, event: SequencedEvent)
    suspend fun saveStatus(status: RunStatus)
    suspend fun load(): List<RunStatus>
    suspend fun eventsAfter(runId: String, afterSeq: Long): List<SequencedEvent>
}
