package com.jarves.mh.outlaw.agent

import com.jarves.mh.harness.VerifyPlanner
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalModeSource
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.PermissionRules
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.ShellSplit
import com.jarves.mh.outlaw.tool.ShellTool
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject

/**
 * The check a run will use, fixed BEFORE the run starts (H1 deferred SHOULD 8b): the person's own command from the
 * project settings, else the one [VerifyPlanner] detects. [fingerprint] is the definition the command depends on
 * (the npm script body, the Makefile `test` recipe, the pytest config) as it was at the start: if the agent rewrites it
 * during the run (`"test": "true"`), the gate refuses to call that a pass (the DGM "fake the tests" failure).
 */
data class VerifyPlan(val command: String, val source: Source, val fingerprint: String?) {
    enum class Source { PERSON, DETECTED }

    companion object {
        /** Null when nothing sensible exists (the run then ends UNVERIFIED, saying so). */
        fun detect(projectRoot: File, personCommand: String? = null): VerifyPlan? {
            personCommand?.trim()?.takeIf { it.isNotEmpty() }?.let { return VerifyPlan(it, Source.PERSON, null) }
            val cmd = VerifyPlanner.detect(projectRoot) ?: return null
            return VerifyPlan(cmd, Source.DETECTED, CheckDefinition.fingerprint(projectRoot, cmd))
        }
    }
}

/** What a check command's meaning depends on, hashed. Pure file reads; no Android. */
object CheckDefinition {
    private val npmScript = Regex("""^(?:npm\s+(?:run\s+)?|yarn\s+-s\s+|pnpm\s+run\s+|bun\s+run\s+)([\w:.-]+)""")

    fun fingerprint(root: File, command: String): String? {
        val parts = mutableListOf<String>()
        npmScript.find(command.trim())?.let { m ->
            val name = m.groupValues[1]
            val body = runCatching { JSONObject(File(root, "package.json").readText()).optJSONObject("scripts")?.optString(name) }.getOrNull()
            parts += "npm:$name=${body.orEmpty()}"
        }
        if (command.startsWith("make test")) parts += "make:" + makeTarget(File(root, "Makefile"), "test")
        if (command.contains("pytest")) {
            listOf("pytest.ini", "conftest.py", "tox.ini", "setup.cfg").forEach { n -> File(root, n).takeIf { it.isFile }?.let { parts += "$n=" + it.readText() } }
            File(root, "pyproject.toml").takeIf { it.isFile }?.readText()?.let { parts += "pyproject:" + section(it, "[tool.pytest") }
        }
        if (parts.isEmpty()) return null
        return sha256(parts.joinToString("\n"))
    }

    private fun makeTarget(f: File, target: String): String {
        if (!f.isFile) return ""
        val lines = f.readLines()
        val start = lines.indexOfFirst { Regex("^${Regex.escape(target)}\\s*:").containsMatchIn(it) }
        if (start < 0) return ""
        return (listOf(lines[start]) + lines.drop(start + 1).takeWhile { it.startsWith("\t") || it.isBlank() }).joinToString("\n")
    }

    private fun section(text: String, head: String): String {
        val i = text.indexOf(head)
        if (i < 0) return ""
        val rest = text.substring(i)
        val next = Regex("""\n\[(?!tool\.pytest)""").find(rest)?.range?.first ?: rest.length
        return rest.substring(0, next)
    }

    fun sha256(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

/** Raised when the check could not run at all (no answer to the card, Plan mode, Linux missing): the loop ends UNVERIFIED with it. */
class CheckNotRun(message: String) : Exception(message)

/**
 * The real « Vérifié » gate (scope 13; NATIVE_HARNESS.md §9). VERIFIED only on the fixed [plan]'s REAL exit 0, run in
 * the project's Linux. The run of the check is an EXEC like any other: in « Demander » it goes through [gate] (the
 * person's broker; a no is « Terminer sans vérifier », no answer is « non vérifié »), in Auto it runs, in Plan nothing
 * was written so the loop never gets here. The loop owns the bounded fix rounds (≤ 2) on a [VerifyVerdict.Failed].
 * Every result is recorded in [evidence] for the fact-checker.
 */
class ShellVerifiedGate(
    private val exec: LinuxExec,
    val plan: VerifyPlan?,
    private val gate: ToolGate,
    private val modes: ApprovalModeSource,
    private val evidence: RunEvidence? = null,
    private val timeoutMs: Long = 10 * 60_000L,
    /** The person's « Terminer sans vérifier » (read when the gate is reached). */
    private val overridden: () -> Boolean = { false },
    /** The project's DENY rules (the same supplier the run's tools use). */
    rules: (ToolContext) -> PermissionRules = { PermissionRules.load(it.hostWorkspace) },
    guardian: Boolean = true,
) : VerifiedGate {
    private val asks = AtomicInteger()
    internal val clearance = CheckClearance(gate, modes, rules, guardian)

    override suspend fun verify(context: ToolContext): VerifyVerdict {
        if (overridden()) return VerifyVerdict.Overridden
        val p = plan ?: return VerifyVerdict.NoCheck
        definitionChanged(context, p)?.let { return it }
        val call = ToolCall("verify-${asks.incrementAndGet()}", RunChecksTool.NAME, JSONObject().put("command", p.command).toString())
        // RV-H4 MUST 2 + SHOULD 7: a detected command is project-controlled text, so it is cleared exactly as the same
        // `shell` call: DENY rules, the shell's per-call access (NETWORK/DESTRUCTIVE ask even in Auto), Gardien in Auto,
        // « Toujours » only for a simple EXEC.
        when (val cleared = clearance.clear(context, call, p.command, "Lancer les contrôles du projet : ${p.command}")) {
            is CheckClearance.Result.Refused -> {
                evidence?.recordCheck(context.runId, p.command, EXIT_NOT_RUN, false)
                throw CheckNotRun("les contrôles ne sont pas lancés : ${cleared.why}")
            }
            is CheckClearance.Result.Blocked -> return when (cleared.reason) {
                RefusalReason.DENIED -> VerifyVerdict.Overridden
                RefusalReason.PLAN_MODE -> throw CheckNotRun("mode Plan : les contrôles ne sont pas lancés")
                RefusalReason.TIMEOUT -> throw CheckNotRun("pas de réponse à la demande de lancer ${p.command}")
                else -> throw CheckNotRun("les contrôles n’ont pas pu être lancés (${cleared.reason.name.lowercase()})")
            }
            is CheckClearance.Result.Cleared -> Unit
        }
        return runCheck(context, p)
    }

    /** Runs the fixed check once (the caller has cleared it). Also the body of the verifier sub-agent's run_checks. */
    suspend fun runCheck(context: ToolContext, p: VerifyPlan): VerifyVerdict {
        val r = exec.run(
            listOf("sh", "-c", ShellTool.scrubbed(p.command)),
            ExecDir(context.hostWorkspace, context.guestWorkspace),
            ShellTool.SCRUB_ENV,
            timeoutMs = timeoutMs,
        )
        evidence?.recordCheck(context.runId, p.command, r.exitCode, r.timedOut)
        if (r.exitCode == 127 && !exec.available()) throw CheckNotRun("Linux n’est pas installé")
        return if (r.exitCode == 0 && !r.timedOut) {
            val last = r.output.lines().map { it.trim() }.lastOrNull { it.isNotEmpty() }.orEmpty()
            VerifyVerdict.Passed(p.command, ("exit 0" + if (last.isNotEmpty()) " · $last" else "").take(200))
        } else {
            val head = if (r.timedOut) "timed out after ${timeoutMs / 1000}s" else "exit ${r.exitCode}"
            VerifyVerdict.Failed(p.command, head + "\n" + VerifyPlanner.focusLog(r.output))
        }
    }

    private fun definitionChanged(context: ToolContext, p: VerifyPlan): VerifyVerdict? {
        val before = p.fingerprint ?: return null
        val now = CheckDefinition.fingerprint(context.hostWorkspace, p.command)
        if (now == before) return null
        evidence?.recordCheck(context.runId, p.command, EXIT_DEFINITION_CHANGED, false)
        return VerifyVerdict.Failed(
            p.command,
            "The definition of `${p.command}` (its script / target / test config) changed during this run. « Vérifié » only " +
                "accepts the check as it was before the run: restore it, and fix the code instead of the check.",
        )
    }

    /** The verifier sub-agent's tool: runs only [plan]'s command (EXEC: the loop's gate asks in « Demander »). */
    fun checksTool(): Tool? = plan?.let { RunChecksTool(this, it) }

    companion object {
        const val EXIT_DEFINITION_CHANGED = -2

        /** Recorded when a DENY rule or the Gardien refused the check: it did not run (never a pass). */
        const val EXIT_NOT_RUN = -3
    }
}

class RunChecksTool(private val owner: ShellVerifiedGate, private val plan: VerifyPlan) : Tool, CallAccess {
    override val spec = ToolSpec(
        NAME,
        "Run the project's check command (fixed before the run: `${plan.command}`) and return its exit code and output.",
        """{"type":"object","properties":{},"additionalProperties":false}""",
        ToolAccess.EXEC,
    )

    /** RV-H4 MUST 2: the check's real effect is its command's (a `curl` check is NETWORK, asks even in Auto). Pure. */
    override fun accessFor(call: ToolCall): ToolAccess = ShellTool.accessFor(plan.command)

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val access = accessFor(call)
        val simple = ShellSplit.segments(plan.command).size <= 1 && listOf("<", ">", "`", "$(").none { it in plan.command }
        return ApprovalPreview(
            if (access == ToolAccess.NETWORK) ApprovalKind.NETWORK else ApprovalKind.COMMAND,
            "Lancer les contrôles : ${plan.command}", plan.command, canAlwaysAllow = simple && access == ToolAccess.EXEC,
        )
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        // The loop's gate cleared this call with accessFor; the DENY rules and the Gardien (Auto) are checked here.
        when (val c = owner.clearance.recheck(context, call, plan.command, "Lancer les contrôles : ${plan.command}")) {
            is CheckClearance.Result.Refused -> return ToolOutcome("refused: ${c.why}; the check did not run", "contrôles refusés", isError = true)
            is CheckClearance.Result.Blocked -> return ToolOutcome("refused: the check was not allowed (${c.reason.name.lowercase()}); it did not run", "contrôles non autorisés", isError = true)
            is CheckClearance.Result.Cleared -> Unit
        }
        return when (val v = owner.runCheck(context, plan)) {
            is VerifyVerdict.Passed -> ToolOutcome("PASS: ${v.command}: ${v.summary}", "contrôles OK")
            is VerifyVerdict.Failed -> ToolOutcome("FAIL: ${v.command}\n${v.output}", "contrôles en échec", isError = true)
            else -> ToolOutcome("no check ran", "pas de contrôle", isError = true)
        }
    }

    companion object {
        const val NAME = "run_checks"
    }
}
