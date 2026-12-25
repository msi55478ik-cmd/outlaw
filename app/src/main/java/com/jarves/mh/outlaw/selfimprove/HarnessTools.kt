package com.jarves.mh.outlaw.selfimprove

import com.jarves.mh.outlaw.context.ContextBudget
import com.jarves.mh.outlaw.context.ContextManager
import com.jarves.mh.outlaw.context.PreparedContext
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.ShellTool
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * `propose_harness_change`: the agent proposes ONE small change to its own harness (rules, vaccins, OUTLAW.md, skills,
 * PRoot script tools). Nothing changes now: the proposal is queued in app-private storage, later scored on the frozen
 * bench in a sandbox and shown to the person, who alone can keep it. READ: it touches neither the project nor the live
 * harness. Refused while the OFF switch is on.
 */
class ProposeHarnessChangeTool(private val queue: ProposalQueue, private val store: HarnessStore) : Tool {
    override val spec = ToolSpec(
        NAME,
        "Propose one small, general improvement to your own harness after you saw a recurring failure: a rule " +
            "(rules/<name>.md, one rule per line, ≤ 400 chars), a vaccin (vaccins/<name>.md), OUTLAW.md, a skill " +
            "(skills/<name>/SKILL.md) or a script tool (tools/<name>.sh|py|js + tools/<name>.json with a description). " +
            "Nothing changes now: it is tested on a benchmark you cannot see and kept only if the score rises and the person validates it.",
        """{"type":"object","properties":{"summary":{"type":"string"},"evidence":{"type":"string"},"cause":{"type":"string"},""" +
            """"predicted_gain":{"type":"string"},"risk":{"type":"string"},"files":{"type":"array","items":{"type":"object","properties":""" +
            """{"path":{"type":"string"},"content":{"type":["string","null"]}},"required":["path"]}}},"required":["summary","files"],"additionalProperties":false}""",
        ToolAccess.READ,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, NAME, NAME)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        if (store.off) return ToolOutcome("refused: self-improvement is switched OFF by the person", "auto-amélioration : OFF", isError = true)
        val o = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrNull()
            ?: return ToolOutcome("error: arguments must be a JSON object", "$NAME : arguments invalides", isError = true)
        val arr = o.optJSONArray("files")
        val files = LinkedHashMap<String, String?>()
        if (arr != null) for (i in 0 until arr.length()) {
            val f = arr.optJSONObject(i) ?: continue
            files[f.optString("path").trim()] = if (!f.has("content") || f.isNull("content")) null else f.optString("content")
        }
        val p = Proposal(
            UUID.randomUUID().toString(), o.optString("summary").trim().take(300), files,
            o.optString("evidence").take(2_000), o.optString("cause").take(1_000), o.optString("predicted_gain").take(500), o.optString("risk").take(500),
        )
        return queue.add(p).fold(
            onSuccess = { ToolOutcome("queued (${it.id}); it will be tested on the bench and shown to the person; nothing changed now", "amélioration proposée : ${it.summary.take(60)}") },
            onFailure = { ToolOutcome("refused: ${it.message}; nothing was queued", "proposition refusée", isError = true) },
        )
    }

    companion object {
        const val NAME = "propose_harness_change"
    }
}

/** `load_skill`: the full text of one harness skill (the prompt carries only the index). READ. */
class LoadSkillTool(private val active: () -> File) : Tool {
    override val spec = ToolSpec(
        NAME, "Load the full instructions of one of your skills (names are listed in the system prompt).",
        """{"type":"object","properties":{"name":{"type":"string"}},"required":["name"],"additionalProperties":false}""", ToolAccess.READ,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, NAME, NAME)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome = withContext(Dispatchers.IO) {
        val name = runCatching { JSONObject(call.argumentsJson).optString("name").trim() }.getOrDefault("")
        val f = HarnessSurface.resolve(active(), "skills/$name/SKILL.md")
        if (name.isEmpty() || f == null || !f.isFile) ToolOutcome("error: no skill named '$name'", "skill inconnu", isError = true)
        else ToolOutcome(f.readText(), "skill $name")
    }

    companion object {
        const val NAME = "load_skill"
    }
}

/**
 * A kept PRoot script tool (`tools/<name>.sh|py|js` + manifest). It runs in the project's Linux with its arguments as
 * one JSON string in argv[1]; it is EXEC, so the approval gate asks in « Demander » and refuses in Plan, every run.
 */
class HarnessScriptTool(
    private val exec: LinuxExec,
    private val script: File,
    name: String,
    description: String,
    schema: String,
    private val timeoutMs: Long = 120_000,
) : Tool {
    override val spec = ToolSpec(PREFIX + name, description, schema, ToolAccess.EXEC)

    override suspend fun preview(call: ToolCall, context: ToolContext) =
        ApprovalPreview(ApprovalKind.COMMAND, "Outil appris ${spec.name} : ${call.argumentsJson.take(160)}", spec.name, canAlwaysAllow = false)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val body = withContext(Dispatchers.IO) { if (script.isFile) script.readText() else null }
            ?: return ToolOutcome("error: the tool's script is missing", "outil absent", isError = true)
        val args = call.argumentsJson.ifBlank { "{}" }
        val argv = when (script.extension) {
            "py" -> listOf("python3", "-c", body, args)
            "js" -> listOf("node", "-e", body, args)
            else -> listOf("sh", "-c", body, spec.name, args)
        }
        val r = exec.run(argv, ExecDir(context.hostWorkspace, context.guestWorkspace), ShellTool.SCRUB_ENV, timeoutMs = timeoutMs)
        val out = r.output.trimEnd().let { if (it.length > 16_000) it.take(12_000) + "\n…\n" + it.takeLast(3_000) else it }
        return ToolOutcome(
            "${out.ifEmpty { "(no output)" }}\n[${if (r.timedOut) "timed out" else "exit code ${r.exitCode}"}]",
            "${spec.name} → ${if (r.timedOut) "timeout" else r.exitCode.toString()}",
            isError = r.exitCode != 0 || r.timedOut,
        )
    }

    companion object {
        const val PREFIX = "h_"

        /** The kept tools of the active harness (a broken manifest is skipped, never guessed). */
        fun load(active: File, exec: LinuxExec): List<Tool> = HarnessSurface.files(active)
            .filter { it.startsWith("tools/") && it.endsWith(".json") }
            .mapNotNull { rel ->
                val name = rel.removePrefix("tools/").removeSuffix(".json")
                val m = runCatching { JSONObject(File(active, rel).readText()) }.getOrNull() ?: return@mapNotNull null
                val script = listOf("sh", "py", "js").map { File(active, "tools/$name.$it") }.firstOrNull { it.isFile } ?: return@mapNotNull null
                val schema = m.optJSONObject("parameters")?.toString() ?: """{"type":"object","properties":{},"additionalProperties":true}"""
                HarnessScriptTool(exec, script, name, m.optString("description").take(HarnessSurface.MAX_TOOL_DESCRIPTION), schema)
            }
    }
}

/**
 * The harness layer and lane H4's standing rules as one static system block. Pure over a directory and the run's tool
 * names: a rule that names a tool is rendered ONLY when that tool is in the run's registry (RV-H4 MUST 3: the prompt
 * never tells the model to call a tool it does not have, e.g. `ask_user` before the wire lane gives H4Kit its host).
 */
object HarnessPrompt {
    const val ASK_USER = "ask_user"

    /** Every tool name the rendered block can mention (the registry test checks each one it finds). */
    val NAMED_TOOLS = listOf(ASK_USER, "note_side_quest", "spawn_agent", LoadSkillTool.NAME)

    /** Andon, side quests, sub-agents: how the native agent should use lane H4's tools — only those it has. */
    fun rules(toolNames: Set<String>): String = buildString {
        append("# Working rules (Outlaw)\n")
        if (ASK_USER in toolNames) append("- Unsure about what the person wants, or blocked? Pull the andon cord: ask_user with 2–4 short choices instead of guessing.\n")
        if ("note_side_quest" in toolNames) append("- A bug you see that is not part of the task: note_side_quest, then keep going. Do not chase it.\n")
        if ("spawn_agent" in toolNames) append("- Big codebase question: spawn_agent explorer (several in one answer run in parallel).\n")
        append("- Never claim tests pass unless they ran after your last edit.")
    }

    /** [active] null = no harness (only the rules). */
    fun render(active: File?, version: Int?, toolNames: Set<String>, maxChars: Int = 8_000): String {
        val sb = StringBuilder()
        sb.append(rules(toolNames))
        if (active == null) return sb.toString()
        val files = HarnessSurface.files(active)
        fun read(rel: String) = runCatching { File(active, rel).readText().trim() }.getOrDefault("")
        val rules = files.filter { it.startsWith("rules/") }.map(::read).filter { it.isNotEmpty() }
        if (rules.isNotEmpty()) sb.append("\n\n# Learned rules${version?.let { " (harness v$it)" } ?: ""}\n").append(rules.joinToString("\n"))
        val vaccins = files.filter { it.startsWith("vaccins/") }.map(::read).filter { it.isNotEmpty() }
        if (vaccins.isNotEmpty()) sb.append("\n\n# Vaccins (known pitfalls on this phone)\n").append(vaccins.joinToString("\n"))
        if ("OUTLAW.md" in files) read("OUTLAW.md").takeIf { it.isNotEmpty() }?.let { sb.append("\n\n# Outlaw-wide memory\n").append(it) }
        val skills = files.filter { it.startsWith("skills/") }.map { rel ->
            val name = rel.removePrefix("skills/").substringBefore('/')
            "- $name: " + read(rel).lineSequence().map { it.trim().trimStart('#', ' ') }.firstOrNull { it.isNotEmpty() }.orEmpty().take(120)
        }
        if (skills.isNotEmpty() && LoadSkillTool.NAME in toolNames) {
            sb.append("\n\n# Skills (load_skill <name> for the full text)\n").append(skills.joinToString("\n"))
        }
        return if (sb.length <= maxChars) sb.toString() else sb.substring(0, maxChars) + "\n…"
    }
}

/**
 * Puts the active harness in front of the project context (H5's [inner] manager untouched). The block is rendered ONCE
 * per run and reused at every step: the prompt prefix stays byte-identical (provider cache) and a change kept during a
 * run only applies from the next mission (never mid-run, SELF_IMPROVING §3.1.6).
 */
class HarnessContextManager(
    private val inner: ContextManager,
    private val block: (ToolContext) -> String,
) : ContextManager {
    private val perRun = ConcurrentHashMap<String, String>()

    override suspend fun prepare(context: ToolContext, transcript: List<ModelMessage>, budget: ContextBudget): PreparedContext {
        val head = perRun.getOrPut(context.runId) { withContext(Dispatchers.IO) { block(context) } }
        val p = inner.prepare(context, transcript, budget.copy(reserveTokens = budget.reserveTokens + head.length / 3))
        return if (head.isBlank()) p else p.copy(system = head + "\n\n" + p.system, estimatedTokens = p.estimatedTokens + head.length / 3)
    }

    fun forget(runId: String) { perRun.remove(runId) }
}
