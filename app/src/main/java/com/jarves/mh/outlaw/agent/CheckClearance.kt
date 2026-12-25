package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalModeSource
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.GateResult
import com.jarves.mh.outlaw.tool.PermissionRules
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.ShellSplit
import com.jarves.mh.outlaw.tool.ShellTool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.tools.ApprovalKind
import org.json.JSONObject

/**
 * Clears ONE check command (a goal condition, the « Vérifié » plan command, the verifier's run_checks) exactly the way
 * the `shell` tool's own call would be cleared (RV-H4 MUST 2 + SHOULD 7). A goal condition can be model-written text and
 * a detected check is project-controlled text, so none of them is a plain EXEC:
 * 1. the project's DENY rules apply, as `shell(<command>)` and under the check's own tool name (DENY wins in every mode);
 * 2. the access is the shell's per-call classification ([ShellTool.accessFor]): `curl …` is NETWORK, `rm -rf …` is
 *    DESTRUCTIVE, so both ask even in Auto (ToolPolicy) and a NETWORK card is a NETWORK card;
 * 3. in Auto the Gardien reviews the command first: it can only refuse it or escalate it to a card (never allow);
 * 4. « Toujours » is offered only for one simple EXEC command (exactly ShellTool.preview's rule) and never after
 *    the Gardien escalated.
 * No answer, an error or a timeout stays a refusal (ToolGate). This class never allows anything itself.
 */
class CheckClearance(
    private val gate: ToolGate,
    private val modes: ApprovalModeSource,
    private val rules: (ToolContext) -> PermissionRules = { PermissionRules.load(it.hostWorkspace) },
    private val guardian: Boolean = true,
) {
    sealed interface Result {
        data class Cleared(val access: ToolAccess, val asked: Boolean) : Result

        /** The person's or the policy's answer (DENIED, TIMEOUT, PLAN_MODE, ERROR, …). */
        data class Blocked(val reason: RefusalReason, val detail: String) : Result

        /** A project DENY rule or the Gardien refused it: nobody was asked, nothing ran. */
        data class Refused(val why: String) : Result
    }

    suspend fun clear(context: ToolContext, call: ToolCall, command: String, summary: String): Result {
        val access = ShellTool.accessFor(command)
        val asShell = ToolCall(call.id, ShellTool.NAME, JSONObject().put("command", command).toString())
        denied(context, call, asShell, access)?.let { return Result.Refused(it) }
        val mode = modes.modeFor(context.projectId)
        var escalated: String? = null
        if (guardian && mode == ProjectApprovalMode.AUTO) {
            // The Gardien reads a command under EXEC (its command rules); NETWORK/DESTRUCTIVE ask anyway below.
            when (val v = Guardian.review(asShell, ToolAccess.EXEC)) {
                is Guardian.Verdict.Refuse -> return Result.Refused("Gardien : ${v.why}")
                is Guardian.Verdict.Escalate -> escalated = v.why
                Guardian.Verdict.Pass -> Unit
            }
        }
        // As ShellTool.preview: « Toujours » only for one simple EXEC command (no chain, redirect or substitution).
        val simple = ShellSplit.segments(command).size <= 1 && listOf("<", ">", "`", "$(").none { it in command }
        val effective = if (escalated != null) ProjectApprovalMode.DEMANDER else mode
        val preview = ApprovalPreview(
            kind = if (access == ToolAccess.NETWORK) ApprovalKind.NETWORK else ApprovalKind.COMMAND,
            summary = (escalated?.let { "Gardien : $it · " } ?: "") + summary,
            commandOrPath = command,
            canAlwaysAllow = simple && access == ToolAccess.EXEC && escalated == null,
        )
        return when (val g = gate.clear(effective, access, buildAsk = { ApprovalAsk(context.runId, context.projectSlug, call, preview) })) {
            is GateResult.Cleared -> Result.Cleared(access, g.asked)
            is GateResult.Blocked -> Result.Blocked(g.reason, g.detail)
        }
    }

    /**
     * For a check tool the loop's gate ALREADY cleared with its per-call access (the verifier's run_checks): only what
     * that gate does not know — the DENY rules and, in Auto, the Gardien (refuse, or escalate to a card without
     * « Toujours »). Nothing is ever allowed here that the loop's gate refused.
     */
    suspend fun recheck(context: ToolContext, call: ToolCall, command: String, summary: String): Result {
        val access = ShellTool.accessFor(command)
        val asShell = ToolCall(call.id, ShellTool.NAME, JSONObject().put("command", command).toString())
        denied(context, call, asShell, access)?.let { return Result.Refused(it) }
        if (!guardian || modes.modeFor(context.projectId) != ProjectApprovalMode.AUTO) return Result.Cleared(access, asked = false)
        return when (val v = Guardian.review(asShell, ToolAccess.EXEC)) {
            is Guardian.Verdict.Refuse -> Result.Refused("Gardien : ${v.why}")
            Guardian.Verdict.Pass -> Result.Cleared(access, asked = false)
            is Guardian.Verdict.Escalate -> {
                val preview = ApprovalPreview(
                    if (access == ToolAccess.NETWORK) ApprovalKind.NETWORK else ApprovalKind.COMMAND,
                    "Gardien : ${v.why} · $summary", command, canAlwaysAllow = false,
                )
                when (val g = gate.clear(ProjectApprovalMode.DEMANDER, access, buildAsk = { ApprovalAsk(context.runId, context.projectSlug, call, preview) })) {
                    is GateResult.Cleared -> Result.Cleared(access, g.asked)
                    is GateResult.Blocked -> Result.Blocked(g.reason, g.detail)
                }
            }
        }
    }

    private fun denied(context: ToolContext, call: ToolCall, asShell: ToolCall, access: ToolAccess): String? {
        val r = try {
            rules(context)
        } catch (e: Exception) {
            PermissionRules(emptyList(), emptyList(), failClosed = true)
        }
        val rule = r.denied(SHELL_SPEC, asShell, context, access)
            ?: r.denied(ToolSpec(call.name, "", EMPTY_SCHEMA, ToolAccess.EXEC), call, context, access)
        return rule?.let { "refusé par la règle ${it.source}" }
    }

    companion object {
        private const val EMPTY_SCHEMA = """{"type":"object","properties":{}}"""
        private val SHELL_SPEC = ToolSpec(ShellTool.NAME, "", EMPTY_SCHEMA, ToolAccess.EXEC)
    }
}
