package com.jarves.mh.outlaw.tool

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** One question to the person, for one tool call of one run. */
data class ApprovalAsk(
    val runId: String,
    val projectSlug: String,
    val call: ToolCall,
    val preview: ApprovalPreview,
)

/** Why a call did not run. Every value means "the action did not happen"; there is no "maybe". */
enum class RefusalReason { DENIED, TIMEOUT, ERROR, PLAN_MODE, CANCELLED, UNKNOWN_TOOL }

sealed interface ApprovalVerdict {
    /** Only a person allows: [source] is one of the three ADR 0007 writers (card, unlocked notification, « Toujours »). */
    data class Allowed(val source: AllowSource) : ApprovalVerdict
    data class Refused(val reason: RefusalReason, val detail: String = "") : ApprovalVerdict
}

/**
 * The approval broker, seen by the native engine (implemented by H3 over the existing ApprovalBroker files, so the
 * Te demande card, the notification, the unlock activity and the « Toujours autoriser » list are the same ones agy
 * and Claude use, and AllowReplyWriter stays the single allow sink). [ask] suspends until the person answers.
 * It may throw or never return: [ToolGate] turns both into a refusal.
 */
fun interface ApprovalPort {
    suspend fun ask(ask: ApprovalAsk): ApprovalVerdict
}

/**
 * Which mode applies to a project. A2: implemented over the 0.5 ProjectSettingsRepository approval mode ONLY —
 * never the 0.4 per-project agy hooks switch.
 */
fun interface ApprovalModeSource {
    fun modeFor(projectId: String): ProjectApprovalMode
}

/** What the policy says before anyone is asked. */
sealed interface PolicyDecision {
    /** Runs without a card: read-type tools in every mode, write/exec in Auto (the person's explicit choice). */
    data object RunWithoutAsking : PolicyDecision
    data object Ask : PolicyDecision
    data class Refuse(val reason: RefusalReason) : PolicyDecision
}

/**
 * The native engine's approval rule, pure (NATIVE_HARNESS.md §5):
 *
 * | access      | Demander | Plan    | Auto    |
 * |-------------|----------|---------|---------|
 * | READ        | run      | run     | run     |
 * | WRITE, EXEC | ask      | refuse  | run     |
 * | NETWORK     | ask      | ask     | ask     |  « Règle de deux »: nothing leaves the phone without a yes
 * | DESTRUCTIVE | ask      | refuse  | ask     |
 */
object ToolPolicy {
    fun decide(mode: ProjectApprovalMode, access: ToolAccess): PolicyDecision = when (access) {
        ToolAccess.READ -> PolicyDecision.RunWithoutAsking
        ToolAccess.NETWORK -> PolicyDecision.Ask
        ToolAccess.WRITE, ToolAccess.EXEC -> when (mode) {
            ProjectApprovalMode.DEMANDER -> PolicyDecision.Ask
            ProjectApprovalMode.PLAN -> PolicyDecision.Refuse(RefusalReason.PLAN_MODE)
            ProjectApprovalMode.AUTO -> PolicyDecision.RunWithoutAsking
        }
        ToolAccess.DESTRUCTIVE -> when (mode) {
            ProjectApprovalMode.PLAN -> PolicyDecision.Refuse(RefusalReason.PLAN_MODE)
            ProjectApprovalMode.DEMANDER, ProjectApprovalMode.AUTO -> PolicyDecision.Ask
        }
    }

    /** A run never becomes less strict than it started: Plan > Demander > Auto. */
    fun stricter(a: ProjectApprovalMode, b: ProjectApprovalMode): ProjectApprovalMode = if (rank(a) >= rank(b)) a else b

    private fun rank(mode: ProjectApprovalMode): Int = when (mode) {
        ProjectApprovalMode.AUTO -> 0
        ProjectApprovalMode.DEMANDER -> 1
        ProjectApprovalMode.PLAN -> 2
    }
}

/** The gate's answer for one call. */
sealed interface GateResult {
    /** [asked] = a person answered yes (vs a read tool / Auto that never needed a card). */
    data class Cleared(val asked: Boolean, val source: AllowSource?) : GateResult
    data class Blocked(val reason: RefusalReason, val detail: String) : GateResult
}

/**
 * The ONE place a native tool call is cleared (H1's loop calls nothing else before Tool.run). No answer, an error or a
 * timeout is a refusal; there is no code path from a failure to [GateResult.Cleared].
 * Cancellation: only the RUN's cancellation propagates. A CancellationException raised inside the preview or the port
 * while the run is still active (an inner withTimeout, a closed broker channel) is a refusal (ERROR), never an escape.
 * [previewTimeoutMs] bounds [clear]'s buildAsk (a tool preview over PRoot can hang): past it the call is refused.
 */
class ToolGate(
    private val port: ApprovalPort,
    private val timeoutMs: Long = ApprovalProtocol.WAIT_SECONDS * 1000L,
    private val previewTimeoutMs: Long = DEFAULT_PREVIEW_TIMEOUT_MS,
    /**
     * Whether a « Refuser » is remembered for the gate's life. True for a per-run gate (one message of the person).
     * A gate that outlives runs (the engines' bridge hub, the kit) has no « next message » boundary, so it must not
     * remember: there, a refusal latched once would refuse every later run's call, even one the person allows.
     */
    private val latchRefusals: Boolean = true,
    /**
     * 0.2.5 item 10a (Omarchy: confinement): why a call reaches outside the project's scope ([AgentScope.outside]), or
     * null. A call outside is always asked — even a read, even in Auto; the card names what lies outside.
     */
    private val scope: ((ToolCall) -> String?)? = null,
) {
    /**
     * OUTLAW 0.2.2 B2 (Top 20 n°8, Grok): after « Refuser », the agent does not retry until the person's next message.
     * A gate lives for one run (one message of the person), so the same call refused once in this run is refused again
     * here without a new card; the next message starts a new run with a new gate.
     */
    private val refusedThisRun = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    companion object {
        const val DEFAULT_PREVIEW_TIMEOUT_MS = 30_000L
        const val ALREADY_REFUSED = "déjà refusé par la personne dans ce tour"

        /** What identifies « the same action » for [refusedThisRun]: the tool and its arguments, whitespace-insensitive. */
        fun fingerprint(call: ToolCall): String = call.name + "\u0000" + call.argumentsJson.replace(Regex("\\s+"), "")
    }

    /**
     * [buildAsk] runs only when a person must be asked (the tool's preview: diff computed, nothing written);
     * [onAsking] lets the loop emit AwaitingApproval just before the port suspends.
     */
    suspend fun clear(
        mode: ProjectApprovalMode,
        access: ToolAccess,
        buildAsk: suspend () -> ApprovalAsk,
        onAsking: suspend (ApprovalAsk) -> Unit = {},
        call: ToolCall? = null,
    ): GateResult {
        val outside = call?.let { c -> scope?.let { s -> runCatching { s(c) }.getOrElse { "?" } } }
        val decision = ToolPolicy.decide(mode, access).let { d -> if (outside != null && d == PolicyDecision.RunWithoutAsking) PolicyDecision.Ask else d }
        val ask: suspend () -> ApprovalAsk = if (outside == null) buildAsk else suspend {
            buildAsk().let { a -> a.copy(preview = a.preview.copy(summary = "↗ $outside · " + a.preview.summary)) }
        }
        return when (decision) {
            PolicyDecision.RunWithoutAsking -> GateResult.Cleared(asked = false, source = null)
            is PolicyDecision.Refuse -> GateResult.Blocked(decision.reason, "")
            PolicyDecision.Ask -> askPerson(ask, onAsking)
        }
    }

    /**
     * [clear] with the call's OWN access ([Tool.accessFor]): the entry H1's loop uses for a registry tool, so a per-call
     * READ (str_replace_editor view) runs without a card and in Plan, and every other call of the same tool still asks.
     */
    suspend fun clearCall(
        mode: ProjectApprovalMode,
        tool: Tool,
        call: ToolCall,
        buildAsk: suspend () -> ApprovalAsk,
        onAsking: suspend (ApprovalAsk) -> Unit = {},
    ): GateResult {
        val access = tool.accessFor(call)
        // OUTLAW 0.2.2 A (Guest: the project's tests never ask): the check command fixed before the run (run_checks)
        // runs without a card in « Demander » too, when it is plain EXEC (a NETWORK or DESTRUCTIVE check still asks, and
        // Plan still refuses it).
        if (mode == ProjectApprovalMode.DEMANDER && access == ToolAccess.EXEC && tool.spec.name == "run_checks" && scope?.invoke(call) == null) {
            return GateResult.Cleared(asked = false, source = null)
        }
        return clear(mode, access, buildAsk, onAsking, call)
    }

    private suspend fun askPerson(buildAsk: suspend () -> ApprovalAsk, onAsking: suspend (ApprovalAsk) -> Unit): GateResult {
        val ask: ApprovalAsk = try {
            withTimeoutOrNull(previewTimeoutMs) { buildAsk() }
                ?: return GateResult.Blocked(RefusalReason.ERROR, "preview timed out")
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive() // the run itself was cancelled → propagate
            return GateResult.Blocked(RefusalReason.ERROR, "preview cancelled")
        } catch (e: Exception) {
            return GateResult.Blocked(RefusalReason.ERROR, e.message.orEmpty())
        }
        val key = fingerprint(ask.call)
        if (key in refusedThisRun) return GateResult.Blocked(RefusalReason.DENIED, ALREADY_REFUSED)
        val verdict: ApprovalVerdict? = try {
            onAsking(ask)
            withTimeoutOrNull(timeoutMs) { port.ask(ask) }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive() // the run itself was cancelled → propagate
            return GateResult.Blocked(RefusalReason.ERROR, "approval cancelled")
        } catch (e: Exception) {
            return GateResult.Blocked(RefusalReason.ERROR, e.message.orEmpty())
        }
        return when (verdict) {
            null -> GateResult.Blocked(RefusalReason.TIMEOUT, "")
            is ApprovalVerdict.Allowed -> GateResult.Cleared(asked = true, source = verdict.source)
            is ApprovalVerdict.Refused -> {
                if (latchRefusals && verdict.reason == RefusalReason.DENIED) refusedThisRun += key
                GateResult.Blocked(verdict.reason, verdict.detail)
            }
        }
    }
}
