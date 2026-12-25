package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalModeSource
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.GateResult
import com.jarves.mh.outlaw.tool.SecretScan
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.tool.accessFor
import org.json.JSONObject

/**
 * The Gardien (HARNESS_ALL 66): in Auto mode, where WRITE and EXEC calls run without a card, a fast local reviewer looks
 * at each such call first. It may only REFUSE it or ESCALATE it to the person's card; it can never allow anything the
 * policy would ask about (NETWORK and DESTRUCTIVE always ask through the gate before the Gardien is even reached, and
 * in « Demander » or Plan it does nothing). Deterministic rules, no model call (4G, cost); clean-room, our own words.
 */
object Guardian {
    sealed interface Verdict {
        data object Pass : Verdict
        data class Escalate(val why: String) : Verdict
        data class Refuse(val why: String) : Verdict
    }

    private val refuseExec: List<Pair<Regex, String>> = listOf(
        Regex("""\brm\s+(?:-[a-zA-Z]*[rR][a-zA-Z]*\s+|-[a-zA-Z]*f[a-zA-Z]*\s+)*(?:--no-preserve-root\s+)?(?:/|~|\${'$'}HOME|/\*|\.\.)(?:\s|/?$|/\*)""") to "efface tout en dehors du projet",
        Regex("""\b(?:mkfs|fdisk|wipefs)\b|\bdd\s+if=.*\bof=/dev/""") to "écrit sur un disque",
        Regex(""":\(\)\s*\{\s*:\|:&\s*\};:""") to "bombe de processus",
        Regex("""(?:curl|wget)\b[^|;&]*\|\s*(?:sudo\s+)?(?:ba|z)?sh\b""") to "exécute un script téléchargé sans le lire",
    )

    private val escalateExec: List<Pair<Regex, String>> = listOf(
        Regex("""\bchmod\s+(?:-R\s+)?[0-7]*7[0-7]{0,2}7\b|\bchmod\s+-R\b""") to "change les droits de nombreux fichiers",
        Regex("""\bsudo\b|\bsu\s+-""") to "demande les droits administrateur",
        Regex("""(?:>|>>|tee)\s*~?/?(?:\S*/)?\.(?:ssh|gnupg|bashrc|profile|zshrc)\b""") to "modifie un fichier de connexion ou de shell",
        Regex("""\.git/hooks\b""") to "installe un hook git",
        Regex("""\b(?:printenv|env)\b\s*(?:>|\|)""") to "copie les variables d’environnement",
        Regex("""\bgit\s+(?:reset\s+--hard|clean\s+-[a-z]*f|checkout\s+--\s+\.)""") to "jette des modifications non enregistrées",
        Regex("""\bfind\b.*\s-delete\b|\bxargs\s+rm\b""") to "efface des fichiers en masse",
    )

    private val sensitivePath = Regex("""(?i)(?:^|/)(?:\.env(?:\.[\w-]+)?|id_rsa\w*|[\w-]+\.pem|[\w-]+\.key|[\w-]+\.keystore|[\w-]+\.jks|\.github/workflows/[^/]+|\.git/[^/]+.*|keystore\.properties|local\.properties)$""")

    fun review(call: ToolCall, access: ToolAccess): Verdict {
        val args = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrNull() ?: return Verdict.Pass
        if (access == ToolAccess.EXEC) {
            val cmd = args.optString("command")
            refuseExec.firstOrNull { it.first.containsMatchIn(cmd) }?.let { return Verdict.Refuse(it.second) }
            escalateExec.firstOrNull { it.first.containsMatchIn(cmd) }?.let { return Verdict.Escalate(it.second) }
        }
        if (access == ToolAccess.WRITE || access == ToolAccess.EXEC) {
            val paths = listOf("path", "file_path", "absolute_path", "target", "destination").mapNotNull { k -> args.optString(k).takeIf { it.isNotBlank() } }
            paths.firstOrNull { sensitivePath.containsMatchIn(it.trim()) }?.let { return Verdict.Escalate("touche un fichier sensible ($it)") }
            val text = listOf("content", "new_str", "new_string", "insert_text", "patch", "input", "file_text").joinToString("\n") { args.optString(it) }
            if (text.isNotBlank() && SecretScan.scanText(paths.firstOrNull() ?: "-", text).isNotEmpty()) return Verdict.Escalate("le texte écrit contient ce qui ressemble à une clé")
        }
        return Verdict.Pass
    }

    /** Wraps every tool of [tools] with the Gardien (H1b: around the run's registry). */
    fun guard(tools: ToolRegistry, gate: ToolGate, modes: ApprovalModeSource, onVerdict: (ToolCall, Verdict) -> Unit = { _, _ -> }): ToolRegistry =
        ToolRegistry(tools.specs.mapNotNull { tools[it.name] }.map { GuardedTool(it, gate, modes, onVerdict) })
}

class GuardedTool(
    private val inner: Tool,
    private val gate: ToolGate,
    private val modes: ApprovalModeSource,
    private val onVerdict: (ToolCall, Guardian.Verdict) -> Unit = { _, _ -> },
) : Tool, CallAccess {
    override val spec: ToolSpec get() = inner.spec
    override fun accessFor(call: ToolCall): ToolAccess = inner.accessFor(call)
    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview = inner.preview(call, context)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val access = accessFor(call)
        if (modes.modeFor(context.projectId) != ProjectApprovalMode.AUTO || (access != ToolAccess.WRITE && access != ToolAccess.EXEC)) {
            return inner.run(call, context)
        }
        val verdict = Guardian.review(call, access)
        onVerdict(call, verdict)
        return when (verdict) {
            Guardian.Verdict.Pass -> inner.run(call, context)
            is Guardian.Verdict.Refuse -> ToolOutcome(
                "refused: the Gardien blocked this call (${verdict.why}); the action did not happen",
                "Gardien : refusé (${verdict.why})",
                isError = true,
            )
            is Guardian.Verdict.Escalate -> {
                val cleared = gate.clear(ProjectApprovalMode.DEMANDER, access, buildAsk = {
                    val p = inner.preview(call, context)
                    ApprovalAsk(context.runId, context.projectSlug, call, p.copy(summary = "Gardien : ${verdict.why} · ${p.summary}", canAlwaysAllow = false))
                })
                if (cleared is GateResult.Cleared) {
                    kotlinx.coroutines.withContext(com.jarves.mh.outlaw.tool.ClearedPerCall(call, personSaidYes = cleared.asked && cleared.source?.byPerson == true,
                        viaNotification = cleared.source == com.jarves.mh.hooks.AllowSource.UNLOCKED_NOTIFICATION)) {
                        inner.run(call, context)
                    }
                }
                else ToolOutcome(
                    "refused: the Gardien asked the person (${verdict.why}) and the call was not allowed; the action did not happen",
                    "Gardien : non autorisé",
                    isError = true,
                )
            }
        }
    }
}
