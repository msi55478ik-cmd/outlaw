package com.jarves.mh.outlaw.core

import com.jarves.mh.outlaw.provider.RequestShape
import com.jarves.mh.outlaw.provider.ToolDialect

/**
 * Outlaw's native agent engine — the shared wire model (NATIVE_HARNESS.md §3, contract lane HX0).
 *
 * Pure Kotlin: no Android, no JSON library, no network. Tool arguments travel as the raw JSON text the model
 * produced, so providers (H2) and tools (H3) parse them with whatever they own. Everything here is a value type
 * that can be persisted as-is by the run store (H6) for process-death resume.
 */

/**
 * One tool call the model asked for. [argumentsJson] is the model's JSON object text, complete.
 * [signature] is provider-opaque state bound to this call (Gemini `thoughtSignature` on the functionCall part); the
 * codec must send it back unchanged on the same call in the next request, or the provider answers 400 (contract v2).
 */
data class ToolCall(val id: String, val name: String, val argumentsJson: String, val signature: String? = null)

/**
 * Provider-opaque reasoning state that must round-trip, byte for byte, on the assistant turn that produced it
 * (contract v2, HX0c): Anthropic `thinking` / `redacted_thinking` blocks with their `signature`, OpenAI Responses
 * `reasoning` items (`encrypted_content`), Gemini thought parts. Only the codec of [dialect] reads [payload] (its own
 * JSON text); the loop and the run store just keep it in order. A codec drops blocks of another dialect (model switch).
 * [kind] is the codec's own word ("thinking", "redacted_thinking", "reasoning", "thought").
 */
data class OpaqueBlock(val dialect: ToolDialect, val kind: String, val payload: String)

/** The conversation the engine sends to a provider, in provider-neutral form. */
sealed interface ModelMessage {
    data class User(val text: String, val imagePaths: List<String> = emptyList()) : ModelMessage
    /** [opaque]: the step's provider state in stream order (see [OpaqueBlock]); the codec re-sends it before the text/calls. */
    data class Assistant(
        val text: String,
        val toolCalls: List<ToolCall> = emptyList(),
        val opaque: List<OpaqueBlock> = emptyList(),
    ) : ModelMessage
    /**
     * The answer to one [ToolCall]; [isError] also marks a refusal, so the model knows the action did not happen.
     * [imagePaths]: images the tool produced (screenshot, app test, browser), sent as image parts where the dialect allows.
     */
    data class ToolReply(
        val callId: String,
        val toolName: String,
        val content: String,
        val isError: Boolean,
        val imagePaths: List<String> = emptyList(),
    ) : ModelMessage
}

/** What the model may call: [parametersSchema] is a JSON Schema object, as text. */
data class ToolSpec(
    val name: String,
    val description: String,
    val parametersSchema: String,
    val access: ToolAccess,
)

/**
 * The single fact the approval policy reads about a tool. A tool declares the widest thing it can do;
 * a tool whose effect depends on its arguments (a shell) declares [EXEC], never [READ].
 */
enum class ToolAccess {
    /** Reads inside the project only (read_file, list, grep, glob, git status/diff/log). */
    READ,
    /** Creates or edits project files (write_file, edit_file, apply_patch). */
    WRITE,
    /** Runs a command in the PRoot Linux (shell, git commit, test runners). */
    EXEC,
    /** Leaves the phone (web_fetch, web_search, MCP over HTTP, git push): « Règle de deux », asks in every mode. */
    NETWORK,
    /** Deletes or rewrites history (delete_file, git reset/rebase/push --force): asks in every mode, no « Toujours ». */
    DESTRUCTIVE,
}

data class ModelRequest(
    val model: String,
    val system: String,
    val messages: List<ModelMessage>,
    val tools: List<ToolSpec>,
    val maxOutputTokens: Int = 8_192,
    /**
     * low | medium | high, or null for the provider default (mapped per provider by H2). Single source of truth
     * (contract v2): when [shape] carries a profile, the codec reads shape.thinking; this field is only the
     * no-profile fallback (ModelProfile.shape keeps both equal).
     */
    val effort: String? = null,
    /** Model-native wire hints set by [com.jarves.mh.outlaw.provider.ModelProfile.shape] (HX0b); DEFAULT = plain request. */
    val shape: RequestShape = RequestShape.DEFAULT,
)

enum class FinishReason {
    END_TURN,
    TOOL_USE,
    /** The answer was cut: any tool call still open is answered as an error to the model, never run. */
    MAX_TOKENS,
    STOP_SEQUENCE,
    /** The model declined (Anthropic `refusal`). */
    REFUSAL,
    /** A provider safety/recitation filter stopped the answer (Gemini SAFETY/RECITATION, OpenAI content_filter). */
    CONTENT_FILTER,
    /** The provider paused a long turn and expects the same request continued (Anthropic `pause_turn`). */
    PAUSE,
    /** Any value a provider adds later; the codec keeps the raw word in a Note. */
    OTHER,
}

enum class ProviderErrorKind {
    AUTH,
    QUOTA,
    RATE_LIMIT,
    NETWORK,
    SERVER,
    BAD_REQUEST,
    MODEL_UNAVAILABLE,
    CANCELLED,
    /** The prompt is over the model's window: the loop compacts (H5) and retries once; not a backoff retry. */
    CONTEXT_TOO_LONG,
    /**
     * RV-H8b MUST 2: the person's OWN budget cap (H8 [com.jarves.mh.outlaw.ux.BudgetGuard]) parked the run before any
     * network call. Never the provider's word: it never touches a key's status or the key rotation, never retries, and
     * the run resumes on the same key after « Continuer ».
     */
    BUDGET,
}

data class ProviderError(
    val kind: ProviderErrorKind,
    val message: String,
    /** The provider's own Retry-After, when it gave one. */
    val retryAfterMs: Long? = null,
) {
    /** Worth another attempt with backoff (flaky 4G, a 429, a 5xx); AUTH/QUOTA/BAD_REQUEST never are. */
    val retryable: Boolean
        get() = kind == ProviderErrorKind.RATE_LIMIT || kind == ProviderErrorKind.NETWORK || kind == ProviderErrorKind.SERVER
}

/**
 * One streamed piece of a model answer. A provider's stream is: deltas and tool-call pieces in order, then
 * exactly one [Finished] or one [Failed], then nothing. Tool-call arguments arrive as fragments that
 * concatenate to [ToolCall.argumentsJson].
 */
sealed interface ModelEvent {
    data class TextDelta(val text: String) : ModelEvent
    data class ThinkingDelta(val text: String) : ModelEvent
    data class ToolCallStart(val id: String, val name: String) : ModelEvent
    data class ToolCallArgs(val id: String, val fragment: String) : ModelEvent
    data class ToolCallEnd(val id: String) : ModelEvent
    /**
     * Provider-opaque state (see [OpaqueBlock]). [callId] null → kept in [ModelMessage.Assistant.opaque] in stream
     * order; [callId] set → its [OpaqueBlock.payload] becomes that call's [ToolCall.signature].
     */
    data class ProviderState(val callId: String?, val block: OpaqueBlock) : ModelEvent
    /**
     * Token use of one step. [inputTokens] includes cached ones; [cachedInputTokens] were read from the provider cache,
     * [cacheWriteTokens] written to it; [reasoningTokens] are part of [outputTokens] (billed as output).
     */
    data class Usage(
        val inputTokens: Long,
        val outputTokens: Long,
        val cachedInputTokens: Long = 0,
        val cacheWriteTokens: Long = 0,
        val reasoningTokens: Long = 0,
    ) : ModelEvent
    data class Finished(val reason: FinishReason) : ModelEvent
    data class Failed(val error: ProviderError) : ModelEvent
}

/** Hard bounds of one run (H1 enforces them; the defaults suit a 4 GB phone on 4G). */
data class LoopLimits(
    /** Model calls per run (each call = one step). */
    val maxSteps: Int = 40,
    /** Tool calls the engine will execute from a single model answer; the rest are answered "skipped". */
    val maxToolCallsPerStep: Int = 8,
    /** Wall-clock budget of one run, approvals waiting excluded. */
    val maxRunMillis: Long = 45 * 60_000L,
    /** A tool's output is cut to this many characters before it goes back to the model (4G and context). */
    val maxToolOutputChars: Int = 16_000,
)

/** Token totals of a run (or a step), for the cost meter, the budget cap and the cache-savings line (item 39). */
data class UsageTotals(
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cachedInputTokens: Long = 0,
    val cacheWriteTokens: Long = 0,
    val reasoningTokens: Long = 0,
) {
    operator fun plus(o: UsageTotals) = UsageTotals(
        inputTokens + o.inputTokens,
        outputTokens + o.outputTokens,
        cachedInputTokens + o.cachedInputTokens,
        cacheWriteTokens + o.cacheWriteTokens,
        reasoningTokens + o.reasoningTokens,
    )

    companion object {
        fun of(u: ModelEvent.Usage) =
            UsageTotals(u.inputTokens, u.outputTokens, u.cachedInputTokens, u.cacheWriteTokens, u.reasoningTokens)
    }
}

/** How a run ended. */
enum class RunEnd { DONE, VERIFIED, UNVERIFIED, STEP_LIMIT, TIME_LIMIT, CANCELLED, FAILED, PARKED }

/**
 * What the engine says while it works. The UI never sees these directly: [EngineEventMapping] turns them into the
 * existing [com.jarves.mh.model.RuntimeEvent] stream, so the chat, the Fil and notifications render native runs
 * exactly like CLI runs.
 */
sealed interface EngineEvent {
    val runId: String

    data class RunStarted(override val runId: String) : EngineEvent
    data class StepStarted(override val runId: String, val step: Int) : EngineEvent
    data class Text(override val runId: String, val text: String) : EngineEvent
    data class Thinking(override val runId: String, val text: String) : EngineEvent
    data class ToolStarted(override val runId: String, val call: ToolCall, val detail: String) : EngineEvent
    /** The call waits for the person (Te demande card + notification come from the approval broker itself). */
    data class AwaitingApproval(override val runId: String, val call: ToolCall, val summary: String) : EngineEvent
    data class Approved(override val runId: String, val call: ToolCall) : EngineEvent
    data class Refused(override val runId: String, val call: ToolCall, val reason: String) : EngineEvent
    data class ToolFinished(override val runId: String, val call: ToolCall, val summary: String, val failed: Boolean) : EngineEvent
    data class FilesChanged(override val runId: String, val paths: List<String>) : EngineEvent
    /** One step's tokens (not cumulative); the host sums them into RunStatus.usage. */
    data class UsageReport(
        override val runId: String,
        val inputTokens: Long,
        val outputTokens: Long,
        val cachedInputTokens: Long = 0,
        val cacheWriteTokens: Long = 0,
        val reasoningTokens: Long = 0,
    ) : EngineEvent {
        val totals: UsageTotals get() = UsageTotals(inputTokens, outputTokens, cachedInputTokens, cacheWriteTokens, reasoningTokens)
    }
    data class Note(override val runId: String, val title: String, val detail: String) : EngineEvent
    /**
     * [error]: set when [end] is FAILED because of a provider failure (AUTH, QUOTA, …), so the UI words it exactly;
     * [end] PARKED means "waiting" (budget cap, quota with a long Retry-After), never "finished".
     */
    data class RunEnded(
        override val runId: String,
        val end: RunEnd,
        val detail: String = "",
        val error: ProviderErrorKind? = null,
    ) : EngineEvent
    /**
     * A sub-agent's event, wrapped by [com.jarves.mh.outlaw.agent.SubAgentRunner] before it reaches the parent's emit
     * ([runId] = the parent run). The UI shows it as progress of the parent's sub-agent tool, never as a session of its own.
     */
    data class SubAgent(
        override val runId: String,
        val childRunId: String,
        val role: String,
        val event: EngineEvent,
    ) : EngineEvent
}
