package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.LoopLimits
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.tool.accessFor

/**
 * The sub-agent kinds `spawn_agent` offers (NATIVE_HARNESS.md §9, lane H4). A kind = a contract [AgentRole] (the loop's
 * role prompt and read-only filter) + a task brief + a tool subset + a step budget. FACT_CHECKER runs as the CRITIC role
 * with its own brief (the contract enum stays unchanged). Written for Outlaw; no code copied.
 */
enum class SubAgentKind(val wire: String, val role: AgentRole, val maxSteps: Int, val brief: String) {
    EXPLORER(
        "explorer", AgentRole.EXPLORER, 12,
        "Answer the question below by reading the project. Quote file paths and line numbers. Do not guess: say what you did not find.",
    ),
    WORKER(
        "worker", AgentRole.WORKER, 20,
        "Do only this sub-task, inside the files it names. Every write still needs the person's approval like any other. " +
            "End with: what changed (paths) and how you checked it.",
    ),
    CRITIC(
        "critic", AgentRole.CRITIC, 6,
        "Review the change below. Reply with one line per finding, exactly `FINDING|<high|medium|low>|<file:line>|<what is wrong and the fix>`, " +
            "then a last line `SCORE|<0-10>`. Report only real problems you can point at; no style nits. Never edit.",
    ),
    FACT_CHECKER(
        "fact_checker", AgentRole.CRITIC, 6,
        "Check each claim below against the project and the evidence given. Reply with one line per claim, exactly " +
            "`CLAIM|<CONFIRMED|PLAUSIBLE|NEEDS_EVIDENCE|REFUTED>|<the claim>|<proof: a quoted line, a path or the command output>`. " +
            "REFUTED only when the code or the evidence contradicts the claim; quote the line that proves it. Never edit.",
    ),
    VERIFIER(
        "verifier", AgentRole.VERIFIER, 8,
        "Run the project's checks with run_checks and judge the change against the request. Reply `PASS|<evidence>` or `FAIL|<evidence>`.",
    ),
    ;

    /** Read-only kinds never get a write, exec or network tool, and run in Plan (the stricter mode always wins in the loop). */
    val readOnly: Boolean get() = this != WORKER && this != VERIFIER

    companion object {
        fun fromWire(name: String?): SubAgentKind? = entries.firstOrNull { it.wire.equals(name?.trim(), ignoreCase = true) }

        fun forRole(role: AgentRole): SubAgentKind = when (role) {
            AgentRole.EXPLORER -> EXPLORER
            AgentRole.WORKER, AgentRole.MAIN -> WORKER
            AgentRole.CRITIC -> CRITIC
            AgentRole.VERIFIER -> VERIFIER
        }
    }
}

/** How a child run is shaped from its parent: tools, mode and limits. Pure; tested without a provider. */
object SubAgentShapes {
    /** The child never gets more time or steps than the parent has, nor more than its kind's budget. */
    fun limits(kind: SubAgentKind, parent: LoopLimits, maxChildMillis: Long = 10 * 60_000L): LoopLimits = parent.copy(
        maxSteps = minOf(kind.maxSteps, parent.maxSteps).coerceAtLeast(1),
        maxRunMillis = minOf(parent.maxRunMillis, maxChildMillis),
    )

    /**
     * The child's start mode: read-only kinds start in Plan (a write, exec or delete is refused without a card even if a
     * tool slipped through); the worker and the verifier keep the parent's mode, so in « Demander » each of their non-read
     * calls goes through the same broker as the parent's. The loop applies the stricter of this and the live mode.
     */
    fun startMode(kind: SubAgentKind, parent: ProjectApprovalMode): ProjectApprovalMode =
        if (kind.readOnly) ProjectApprovalMode.PLAN else parent

    /**
     * The child's tools, taken from the parent's registry (same instances, so the same gate and rules apply):
     * - read-only kinds: READ tools, plus tools whose access depends on the call (str_replace_editor view) wrapped so
     *   that only their READ calls ever run;
     * - verifier: the read-only set plus [verifyTool] (the pre-detected check command, EXEC: it still asks in « Demander »);
     * - worker: every parent tool;
     * never `spawn_agent` (no grandchildren: RAM and budget on a 4 GB phone), never the parent's own andon and side-quest
     * notes (`ask_user`, `note_side_quest`: a child never puts a question card in front of the person; W1).
     */
    fun tools(kind: SubAgentKind, parent: ToolRegistry, verifyTool: Tool? = null): ToolRegistry {
        val all = parent.specs.mapNotNull { parent[it.name] }.filter { it.spec.name !in PARENT_ONLY }
        val chosen = when {
            kind == SubAgentKind.WORKER -> all
            else -> all.mapNotNull { t ->
                when {
                    t.spec.access == ToolAccess.READ -> if (t is CallAccess) ReadCallsOnly(t) else t
                    hasReadForm(t) -> ReadCallsOnly(t)
                    else -> null
                }
            } + listOfNotNull(verifyTool.takeIf { kind == SubAgentKind.VERIFIER })
        }
        return ToolRegistry(chosen)
    }

    /**
     * A tool whose access depends on the call and has a READ form (today: str_replace_editor `view`). Wrappers such as
     * RuleGuardedTool forward [CallAccess] for every tool, so the question is asked of a `view` call, not of the type.
     */
    private fun hasReadForm(t: Tool): Boolean =
        t is CallAccess && runCatching { t.accessFor(ToolCall("probe", t.spec.name, VIEW_PROBE)) == ToolAccess.READ }.getOrDefault(false)

    /** Tools only the top-level run has (W1: the production kit adds ask_user and note_side_quest to the parent). */
    private val PARENT_ONLY = setOf(SpawnAgentTool.NAME, NoteSideQuestTool.NAME, NativeAskUserTool.NAME, com.jarves.mh.outlaw.tool.builtin.RequestSecretTool.NAME, com.jarves.mh.outlaw.economy.RestoreTool.NAME)

    private const val VIEW_PROBE = """{"command":"view","path":"."}"""
}

/**
 * A tool whose access depends on the call, offered to a read-only child: its READ calls run (through the gate as usual),
 * any other call is refused here before preview or run. The spec says READ so the loop's read-only filter keeps it.
 */
class ReadCallsOnly(private val inner: Tool) : Tool, CallAccess {
    override val spec: ToolSpec get() = inner.spec.copy(access = ToolAccess.READ)

    override fun accessFor(call: ToolCall): ToolAccess =
        if (inner.accessFor(call) == ToolAccess.READ) ToolAccess.READ else ToolAccess.DESTRUCTIVE

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        check(inner.accessFor(call) == ToolAccess.READ) { "read-only sub-agent" }
        return inner.preview(call, context)
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        if (inner.accessFor(call) != ToolAccess.READ) {
            return ToolOutcome(
                "refused: this sub-agent is read-only; the action did not happen",
                "refusé : sous-agent en lecture seule",
                isError = true,
            )
        }
        return inner.run(call, context)
    }
}
