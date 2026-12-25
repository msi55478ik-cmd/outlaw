package com.jarves.mh.outlaw.agent

import com.jarves.mh.harness.VerifyPlanner
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalModeSource
import com.jarves.mh.outlaw.tool.PermissionRules
import com.jarves.mh.outlaw.tool.ShellTool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.LinuxExec
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject

/**
 * Goal mode (HARNESS_ALL 37): « continue jusqu'à ce que <condition> ». H1's loop calls [check] each time the agent stops;
 * Met needs real evidence:
 * - a command condition (`` `npm test` ``, `$ make check`, `cmd: …`) is run in the project's Linux, through the person's
 *   broker exactly as the same `shell` call would be ([CheckClearance]: DENY rules, NETWORK/DESTRUCTIVE ask even in
 *   Auto, the Gardien in Auto), Met only on its real exit 0;
 * - « les tests passent / ça compile / build OK » means the run's fixed check ([plan]), same rule;
 * - any other condition is judged by a separate read-only verifier sub-agent (never the main agent), Met only on its
 *   `PASS|<evidence>` with evidence.
 */
class GoalMode(
    private val exec: LinuxExec,
    private val gate: ToolGate,
    private val modes: ApprovalModeSource,
    private val plan: VerifyPlan?,
    private val hub: SubAgentHub? = null,
    private val runner: OutlawSubAgentRunner? = null,
    private val evidence: RunEvidence? = null,
    private val timeoutMs: Long = 10 * 60_000L,
    /** The project's DENY rules (the same supplier the run's tools use). */
    rules: (ToolContext) -> PermissionRules = { PermissionRules.load(it.hostWorkspace) },
    guardian: Boolean = true,
) : GoalCheck {
    private val n = AtomicInteger()
    private val clearance = CheckClearance(gate, modes, rules, guardian)

    override suspend fun check(context: ToolContext, goal: GoalSpec): GoalVerdict {
        val command = commandOf(goal.condition) ?: if (meansChecksPass(goal.condition)) plan?.command else null
        if (command != null) return runCommand(context, command)
        val parent = hub?.get(context.runId)
        val r = runner
        if (parent == null || r == null) return GoalVerdict.NotMet("impossible de vérifier « ${goal.condition} » ici : écris-le comme une commande, par exemple `npm test`")
        val report = r.spawnKind(
            parent.input, SubAgentKind.VERIFIER,
            "Is this goal met in the project right now? Goal: ${goal.condition}\nCheck it yourself (read the files, run the checks if useful). " +
                "Reply PASS|<the evidence you saw> only if it is met, else FAIL|<what is missing>.",
            parent.emit,
        )
        val line = report.findings.lastOrNull { it.startsWith("PASS|") || it.startsWith("FAIL|") }
        return when {
            report.end !in setOf(RunEnd.DONE, RunEnd.VERIFIED, RunEnd.UNVERIFIED) -> GoalVerdict.NotMet("le vérificateur de l’objectif n’a pas terminé (${report.end})")
            line != null && line.startsWith("PASS|") && line.length > 6 -> GoalVerdict.Met("vérifié par un agent séparé : ${line.removePrefix("PASS|").trim()}")
            line != null -> GoalVerdict.NotMet(line.removePrefix("FAIL|").removePrefix("PASS|").trim())
            else -> GoalVerdict.NotMet("le vérificateur de l’objectif n’a rendu aucun verdict PASS/FAIL")
        }
    }

    private suspend fun runCommand(context: ToolContext, command: String): GoalVerdict {
        val call = ToolCall("goal-${n.incrementAndGet()}", "goal_check", JSONObject().put("command", command).toString())
        // RV-H4 MUST 2: the shell's per-call access (NETWORK/DESTRUCTIVE ask even in Auto), DENY rules, Gardien in Auto.
        when (val cleared = clearance.clear(context, call, command, "Vérifier l’objectif : $command")) {
            is CheckClearance.Result.Blocked -> return GoalVerdict.NotMet("la vérification `$command` n’a pas été lancée (${cleared.reason.name.lowercase()})")
            is CheckClearance.Result.Refused -> return GoalVerdict.NotMet("la vérification `$command` n’a pas été lancée (${cleared.why})")
            is CheckClearance.Result.Cleared -> Unit
        }
        val r = exec.run(listOf("sh", "-c", ShellTool.scrubbed(command)), ExecDir(context.hostWorkspace, context.guestWorkspace), ShellTool.SCRUB_ENV, timeoutMs = timeoutMs)
        // RV-H4c SHOULD 3: a goal command proves « les tests passent » only when it IS the run's fixed check.
        evidence?.recordCheck(context.runId, command, r.exitCode, r.timedOut, fixed = plan?.command?.trim() == command.trim())
        return if (r.exitCode == 0 && !r.timedOut) {
            GoalVerdict.Met("$command → exit 0 · " + r.output.lines().map { it.trim() }.lastOrNull { it.isNotEmpty() }.orEmpty().take(160))
        } else {
            GoalVerdict.NotMet("$command → ${if (r.timedOut) "timeout" else "exit ${r.exitCode}"}\n" + VerifyPlanner.focusLog(r.output, 3_000))
        }
    }

    companion object {
        private val backticks = Regex("""^`([^`]+)`$""")
        private val prefixed = Regex("""^(?:\$|cmd:|commande\s*:)\s*(.+)$""", RegexOption.IGNORE_CASE)
        private val checksPass = Regex(
            """(?i)\b(?:les\s+)?tests?\s+(?:passent|pass(?:es)?|sont\s+verts|green)\b|ça\s+compile|\bcompiles?\b|\bbuild\s+(?:ok|passe|passes|réussi)\b""",
        )
        private val goalPrefix = Regex("""^\s*/(?:goal|objectif)\s+(.+)""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

        fun commandOf(condition: String): String? {
            val c = condition.trim()
            backticks.matchEntire(c)?.let { return it.groupValues[1].trim().ifEmpty { null } }
            prefixed.matchEntire(c)?.let { return it.groupValues[1].trim().ifEmpty { null } }
            return null
        }

        fun meansChecksPass(condition: String): Boolean = checksPass.containsMatchIn(condition)

        /**
         * LoopOptions.goalFor for the composer's goal mode: a prompt starting with `/goal <condition>` (or `/objectif`)
         * on its first line. The rest of the prompt is the work; the condition is the first line's text.
         */
        fun fromPrompt(prompt: String, maxRounds: Int = 5): GoalSpec? {
            val m = goalPrefix.find(prompt) ?: return null
            val condition = m.groupValues[1].lineSequence().first().trim()
            return if (condition.isEmpty()) null else GoalSpec(condition, maxRounds)
        }
    }
}
