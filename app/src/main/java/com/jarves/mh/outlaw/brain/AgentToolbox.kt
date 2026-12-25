package com.jarves.mh.outlaw.brain

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.LinuxExec
import org.json.JSONObject
import java.io.File

/**
 * B4.3 (Guest 2026-10-29: « les agents doivent avoir leur propre outils, repo GitHub, skills ») — each agent's toolbox,
 * from its Cerveau's extension. Its folder lives in Linux, so every engine can open it: /root/outlaw-agents/<id>/
 * (on the phone: the guest home's outlaw-agents/<id>).
 *  - skills/<id-name>/SKILL.md: the pack's skills written as files (only the ones this class wrote are ever replaced or
 *    removed; a skill the person or the agent added stays), listed in the agent's brief by path;
 *  - repos/<owner>-<repo>: a repository cloned on the person's tap (git clone --depth 1);
 *  - MCP.md: the pack's MCP servers, listed for the agent (nothing is wired or started).
 * Tools are installed inside Linux with the pack's own line, also on the person's tap. Both reach the network, so both
 * go through the approval card every time (« Toujours » is never offered): nothing is ever installed or cloned silently.
 * Installed and cloned states come from real checks (dpkg/pip/npm/command -v, the clone's .git on disk), never a flag.
 */
object AgentToolbox {
    const val GUEST_ROOT = "/root/outlaw-agents"
    const val SKILLS = "skills"
    const val REPOS = "repos"
    const val MCP_FILE = "MCP.md"
    /** The skill folders this class wrote (one per line): only those are ever rewritten or removed. */
    const val SKILLS_MANIFEST = ".outlaw-skills"
    const val INSTALL_TIMEOUT_MS = 20 * 60_000L
    const val CLONE_TIMEOUT_MS = 10 * 60_000L
    const val CHECK_TIMEOUT_MS = 30_000L

    data class ToolState(val installed: Boolean, val version: String? = null)

    sealed interface Outcome {
        data object Done : Outcome
        /** The person said no (or no one answered): nothing ran. */
        data object Refused : Outcome
        data class Failed(val exitCode: Int, val tail: String) : Outcome
        /** Linux is not installed, or the pack's line is not one this class runs. */
        data object Unavailable : Outcome
    }

    fun safeId(agentId: String) = agentId.filter { it.isLetterOrDigit() || it == '-' }.ifEmpty { "x" }
    fun guestDir(agentId: String) = "$GUEST_ROOT/" + safeId(agentId)
    fun hostDir(guestHome: File, agentId: String) = File(File(guestHome, "outlaw-agents"), safeId(agentId))

    // ------------------------------------------------------------------ commands

    /** The command of a pack line: its first `backtick` span (the rest is the author's note), or the line itself. */
    fun command(install: String): String? {
        val m = Regex("`([^`]+)`").find(install)
        val c = (m?.groupValues?.get(1) ?: install).trim()
        return c.takeIf { it.isNotEmpty() && '\n' !in c && '`' !in c }
    }

    /** The script the install action runs (apt refreshes its lists first and never asks a question). */
    fun installScript(tool: PackTool): String? {
        val c = command(tool.install) ?: return null
        return if (tool.manager == "apt" || c.startsWith("apt") || c.contains("apt-get ")) {
            "export DEBIAN_FRONTEND=noninteractive; apt-get update -qq && $c"
        } else c
    }

    private fun args(c: String, after: Regex): List<String> {
        val m = after.find(c) ?: return emptyList()
        return c.substring(m.range.last + 1).trim().split(Regex("[\\s;&|]+")).takeWhile { it.isNotEmpty() && it != "&&" }
            .filter { !it.startsWith("-") && it != "install" && it != "sudo" }
    }

    /** What to look for to know the tool is there: (kind, name). */
    fun probe(tool: PackTool): Pair<String, String> {
        val c = command(tool.install).orEmpty()
        val nameWord = tool.name.trim().split(Regex("[\\s/]+")).last().lowercase().filter { it.isLetterOrDigit() || it in "-_." }
        return when (tool.manager) {
            "apt" -> "dpkg" to (args(c, Regex("apt(-get)?\\s+install")).firstOrNull() ?: nameWord)
            "pip" -> "pip" to (args(c, Regex("pip3?\\s+install")).firstOrNull()?.let { it.replace(Regex("[\\[<>=!~].*$"), "") } ?: nameWord)
            "npm" -> "npm" to (args(c, Regex("npm\\s+(install|i)")).firstOrNull()?.let { a -> if (a.startsWith("@")) "@" + a.drop(1).substringBefore('@') else a.substringBefore('@') } ?: nameWord)
            "cargo" -> "cmd" to (args(c, Regex("cargo\\s+install")).firstOrNull() ?: nameWord)
            "go" -> "cmd" to (args(c, Regex("go\\s+install")).firstOrNull()?.substringBefore('@')?.split('/')?.filter { !Regex("v\\d+").matches(it) }?.lastOrNull() ?: nameWord)
            else -> "cmd" to nameWord
        }
    }

    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** One line of shell that prints « OUTLAW_TOOL <key> OK <version> » or « OUTLAW_TOOL <key> NO ». */
    fun checkScript(key: String, tool: PackTool): String {
        val (kind, name) = probe(tool)
        val n = q(name)
        val v = when (kind) {
            "dpkg" -> "dpkg-query -W -f='\${Status} \${Version}' $n 2>/dev/null | sed -n 's/^install ok installed //p'"
            "pip" -> "python3 -m pip show $n 2>/dev/null | sed -n 's/^Version: //p'"
            "npm" -> "npm ls -g --depth=0 $n 2>/dev/null | grep -o -- $n'@[^ ]*' | head -n1 | sed 's/.*@//'"
            else -> "( p=\$(command -v $n || ls \$HOME/.local/bin/$n \$HOME/.cargo/bin/$n \$HOME/go/bin/$n 2>/dev/null | head -n1); [ -n \"\$p\" ] && { \"\$p\" --version 2>/dev/null | head -n1 | grep -o '[0-9][0-9A-Za-z.+:~-]*' | head -n1; [ -n \"\$p\" ] && echo present; } )"
        }
        return "r=\$($v | head -n1); if [ -n \"\$r\" ]; then echo \"OUTLAW_TOOL $key OK \$r\"; else echo \"OUTLAW_TOOL $key NO\"; fi"
    }

    /** The states found in the output of the joined [checkScript]s (a tool missing from the output is not installed). */
    fun parseChecks(output: String): Map<String, ToolState> =
        Regex("OUTLAW_TOOL (\\S+) (OK|NO)(?: (\\S+))?").findAll(output).associate { m ->
            val ok = m.groupValues[2] == "OK"
            m.groupValues[1] to ToolState(ok, m.groupValues[3].takeIf { ok && it.isNotEmpty() && it != "present" }?.take(24))
        }

    private val GITHUB = Regex("^https://github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\\.git)?/?$")

    /** The folder a repo is cloned to, under the agent's repos/ (null for anything but a plain GitHub repo URL). */
    fun repoDir(repo: PackRepo): String? = GITHUB.matchEntire(repo.url.trim())?.let { m ->
        (m.groupValues[1] + "-" + m.groupValues[2]).takeIf { ".." !in it }
    }

    fun cloneScript(agentId: String, repo: PackRepo): String? {
        val dir = repoDir(repo) ?: return null
        val url = repo.url.trim().removeSuffix("/")
        val dest = guestDir(agentId) + "/" + REPOS + "/" + dir
        return "mkdir -p ${q(guestDir(agentId) + "/" + REPOS)} && if [ -d ${q("$dest/.git")} ]; then git -C ${q(dest)} pull --ff-only; " +
            "else git clone --depth 1 ${q(url)} ${q(dest)}; fi"
    }

    /** The clone's commit (7 chars) read from its .git on disk, or null when it is not cloned. */
    fun clonedAt(hostDir: File, repo: PackRepo): String? = runCatching {
        val git = File(File(File(hostDir, REPOS), repoDir(repo) ?: return null), ".git")
        if (!git.isDirectory) return null
        val head = File(git, "HEAD").readText().trim()
        val sha = if (head.startsWith("ref: ")) {
            val ref = head.removePrefix("ref: ").trim()
            File(git, ref).takeIf { it.isFile }?.readText()?.trim()
                ?: File(git, "packed-refs").takeIf { it.isFile }?.readLines()?.firstOrNull { it.endsWith(" $ref") }?.substringBefore(' ')
        } else head
        sha?.takeIf { Regex("[0-9a-f]{7,64}").matches(it) }?.take(7) ?: "HEAD"
    }.getOrNull()

    // ------------------------------------------------------------------ files

    fun skillDir(skill: PackSkill): String =
        (skill.id.lowercase() + "-" + BrainAuto.fold(skill.name).replace(Regex("[^a-z0-9]+"), "-").trim('-')).take(60).trim('-')

    fun skillMarkdown(skill: PackSkill, labels: Labels = Labels.FR): String = buildString {
        append("# ").append(skill.name.trim()).append("\n\n")
        if (skill.whenToUse.isNotBlank()) append(labels.whenToUse).append(" ").append(skill.whenToUse.trim()).append("\n\n")
        if (skill.steps.isNotEmpty()) {
            append("## ").append(labels.steps).append("\n\n")
            skill.steps.forEach { append(it.trim()).append('\n') }
            append('\n')
        }
        if (skill.command.isNotBlank()) append("## ").append(labels.command).append("\n\n").append(skill.command.trim()).append("\n\n")
        if (skill.check.isNotBlank()) append("## ").append(labels.check).append("\n\n").append(skill.check.trim()).append('\n')
    }

    fun mcpMarkdown(pack: ExpertPack, labels: Labels = Labels.FR): String = buildString {
        append("# MCP\n\n")
        pack.toolbox.mcp.forEach { m ->
            append("- ").append(m.name)
            if (m.install.isNotBlank()) append(" — ").append(m.install.trim())
            if (m.exposes.isNotBlank()) append(" — ").append(m.exposes.trim())
            if (m.url.isNotBlank()) append(" — ").append(m.url.trim())
            append('\n')
        }
        append('\n').append(labels.mcpNote).append('\n')
    }

    data class Labels(val whenToUse: String, val steps: String, val command: String, val check: String, val mcpNote: String) {
        companion object {
            val FR = Labels(
                whenToUse = "Quand :", steps = "Étapes", command = "Commande", check = "Vérification",
                mcpNote = "Serveurs MCP utiles à ce métier (non branchés : demande avant d’en lancer un, il passe par l’approbation).",
            )
        }
    }

    /**
     * Writes [pack]'s skills (and its MCP list) in the agent's folder under [guestHome]; the skills of a previous pack
     * that this class wrote go, anything else stays. [pack] null takes ours out. Returns the skill folders now ours.
     */
    fun syncFiles(guestHome: File, agentId: String, pack: ExpertPack?): List<String> = runCatching {
        val dir = hostDir(guestHome, agentId)
        val skills = File(dir, SKILLS)
        val manifest = File(skills, SKILLS_MANIFEST)
        val before = manifest.takeIf { it.isFile }?.readLines()?.map(String::trim)?.filter { it.isNotEmpty() && '/' !in it && ".." !in it }.orEmpty()
        val want = pack?.toolbox?.skills.orEmpty().associateBy(::skillDir)
        (before - want.keys).forEach { File(skills, it).deleteRecursively() }
        want.forEach { (name, s) ->
            val f = File(File(skills, name), "SKILL.md")
            val text = skillMarkdown(s)
            if (!f.isFile || f.readText() != text) { f.parentFile?.mkdirs(); f.writeText(text) }
        }
        if (want.isNotEmpty() || before.isNotEmpty()) { skills.mkdirs(); manifest.writeText(want.keys.joinToString("\n")) }
        val mcp = File(dir, MCP_FILE)
        if (pack != null && pack.toolbox.mcp.isNotEmpty()) { dir.mkdirs(); mcp.writeText(mcpMarkdown(pack)) } else mcp.delete()
        want.keys.toList()
    }.getOrDefault(emptyList())

    /** The agent's skills as the brief lists them: « name — /root/outlaw-agents/<id>/skills/<dir>/SKILL.md ». */
    fun skillLines(guestHome: File, agentId: String): List<String> = runCatching {
        val skills = File(hostDir(guestHome, agentId), SKILLS)
        skills.listFiles().orEmpty().filter { File(it, "SKILL.md").isFile }.sortedBy { it.name }.map { d ->
            val title = File(d, "SKILL.md").useLines { l -> l.firstOrNull { it.startsWith("# ") }?.removePrefix("# ")?.trim() } ?: d.name
            title.take(80) + " — " + guestDir(agentId) + "/" + SKILLS + "/" + d.name + "/SKILL.md"
        }
    }.getOrDefault(emptyList())

    // ------------------------------------------------------------------ actions

    /** The approval card for one network action: never « Toujours », the exact command shown. */
    fun ask(agentId: String, actionId: String, summary: String, script: String): ApprovalAsk = ApprovalAsk(
        runId = "toolbox-" + safeId(agentId) + "-" + actionId,
        projectSlug = "outlaw-agents",
        call = ToolCall("toolbox-" + actionId, "agent_toolbox", JSONObject().put("agent", agentId).put("command", script).toString()),
        preview = ApprovalPreview(ApprovalKind.NETWORK, summary, script, canAlwaysAllow = false),
    )

    /** Every tool's state in one Linux call; empty when Linux is not installed. */
    suspend fun states(exec: LinuxExec, tools: List<PackTool>): Map<String, ToolState> {
        if (tools.isEmpty() || !exec.available()) return emptyMap()
        val script = tools.joinToString("\n") { checkScript(it.id, it) }
        val r = exec.run(listOf("sh", "-c", script), exec.toolsDir(), timeoutMs = CHECK_TIMEOUT_MS)
        return parseChecks(r.output).let { found -> tools.associate { it.id to (found[it.id] ?: ToolState(false)) } }
    }

    suspend fun install(exec: LinuxExec, port: ApprovalPort, agentId: String, tool: PackTool, summary: String): Outcome {
        val script = installScript(tool) ?: return Outcome.Unavailable
        if (!exec.available()) return Outcome.Unavailable
        return runApproved(exec, port, ask(agentId, tool.id, summary, script), script, exec.toolsDir(), INSTALL_TIMEOUT_MS)
    }

    suspend fun clone(exec: LinuxExec, port: ApprovalPort, agentId: String, repo: PackRepo, summary: String): Outcome {
        val script = cloneScript(agentId, repo) ?: return Outcome.Unavailable
        if (!exec.available()) return Outcome.Unavailable
        return runApproved(exec, port, ask(agentId, repo.id, summary, script), script, exec.toolsDir(), CLONE_TIMEOUT_MS)
    }

    private suspend fun runApproved(exec: LinuxExec, port: ApprovalPort, ask: ApprovalAsk, script: String, dir: ExecDir, timeout: Long): Outcome {
        val verdict = runCatching { port.ask(ask) }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else null }
        if (verdict !is ApprovalVerdict.Allowed) return Outcome.Refused
        val r = exec.run(listOf("sh", "-c", script), dir, timeoutMs = timeout)
        return if (r.exitCode == 0) Outcome.Done else Outcome.Failed(r.exitCode, r.output.trim().takeLast(300))
    }
}
