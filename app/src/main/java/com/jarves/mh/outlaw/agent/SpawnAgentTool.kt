package com.jarves.mh.outlaw.agent

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.tools.ApprovalKind
import org.json.JSONObject

/**
 * `spawn_agent` (NATIVE_HARNESS.md §9): the main agent hands one bounded sub-task to a child agent and gets its answer
 * back as this tool's reply. Access per call ([CallAccess]): explorer, critic, fact_checker and verifier are READ (they
 * run read-only, in Plan, or ask for their one check command); worker is WRITE (its spawn asks in « Demander » and is
 * refused in Plan; each of its own writes asks again through the same broker). The spec declares the widest: WRITE.
 */
class SpawnAgentTool(
    private val runner: OutlawSubAgentRunner,
    private val hub: SubAgentHub,
) : Tool, CallAccess {
    override val spec = ToolSpec(
        NAME,
        "Start a sub-agent on one bounded sub-task and get its answer back. Roles: explorer (reads the project to answer " +
            "one question), critic (reviews a change, returns findings), fact_checker (checks claims against the code), " +
            "verifier (runs the project's checks), worker (does a sub-task that edits files; each edit still needs approval). " +
            "Several explorer/critic calls in one answer run in parallel. Give the full context in task: the sub-agent " +
            "sees nothing else.",
        """{"type":"object","properties":{"role":{"type":"string","enum":["explorer","worker","critic","fact_checker","verifier"]},""" +
            """"task":{"type":"string","description":"The whole sub-task, with the files and facts it needs."}},""" +
            """"required":["role","task"],"additionalProperties":false}""",
        ToolAccess.WRITE,
    )

    override fun accessFor(call: ToolCall): ToolAccess {
        val kind = parse(call)?.first ?: return ToolAccess.WRITE
        return if (kind == SubAgentKind.WORKER) ToolAccess.WRITE else ToolAccess.READ
    }

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val (kind, task) = parse(call) ?: (SubAgentKind.WORKER to "")
        return ApprovalPreview(
            kind = ApprovalKind.OTHER,
            summary = "Sous-agent ${kind.wire} : ${task.take(160)}",
            commandOrPath = "spawn_agent ${kind.wire}",
            canAlwaysAllow = kind != SubAgentKind.WORKER,
        )
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val (kind, task) = parse(call)
            ?: return ToolOutcome(
                """error: arguments must be {"role": "explorer|worker|critic|fact_checker|verifier", "task": "…"}""",
                "spawn_agent : arguments invalides",
                isError = true,
            )
        if (task.isBlank()) return ToolOutcome("error: task is empty", "spawn_agent : tâche vide", isError = true)
        val parent = hub[context.runId]
            ?: return ToolOutcome("error: sub-agents are not available in this run", "sous-agents indisponibles", isError = true)
        val report = runner.spawnKind(parent.input, kind, task, parent.emit)
        val failed = report.summary.startsWith("refused:")
        return ToolOutcome(
            content = report.summary,
            summary = "${kind.wire} : ${report.end.name.lowercase()}" + if (report.findings.isNotEmpty()) " · ${report.findings.size} points" else "",
            isError = failed,
        )
    }

    private fun parse(call: ToolCall): Pair<SubAgentKind, String>? {
        val o = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrNull() ?: return null
        val kind = SubAgentKind.fromWire(o.optString("role")) ?: return null
        return kind to o.optString("task").trim()
    }

    companion object {
        const val NAME = "spawn_agent"
    }
}
