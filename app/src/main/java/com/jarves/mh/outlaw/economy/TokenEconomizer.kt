/*
 * Portions adapted from Microsoft TokenEconomizer (https://github.com/microsoft/TokenEconomizer, main of 2026-10-31;
 * paper arXiv 2610.22732), Copyright the TokenEconomizer authors, licensed under the Apache License, Version 2.0
 * (http://www.apache.org/licenses/LICENSE-2.0). Ported to Kotlin and changed for Outlaw: per Outlaw project instead of per agent settings file; a run of Outlaw's own agent loop is one session; a hidden tool stays callable and comes back through `restore_tool` (approvals never change: the gate is the loop's, not the registry's); state lives in the app's files, never in the person's repository.
 * See THIRD_PARTY_NOTICES.
 */
package com.jarves.mh.outlaw.economy

import com.jarves.mh.outlaw.agent.AgentLoop
import com.jarves.mh.outlaw.agent.AgentRole
import com.jarves.mh.outlaw.agent.RunInput
import com.jarves.mh.outlaw.agent.RunResult
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.AutoLine
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.tool.accessFor
import com.jarves.mh.tools.ApprovalKind
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * toolprune/stage.py evidence pruning: a tool offered in [EVIDENCE_RUNS] runs of a project and never used there is
 * hidden from that project's requests (smaller requests on 4G); a tool used once is protected for good, and the work
 * surface ([PROTECTED]) is never hidden.
 */
object ToolPrune {
    const val EVIDENCE_RUNS = 10

    /** tools.py PROTECTED_TOOLS on Outlaw's names, plus everything that asks, plans or loads other tools. */
    val PROTECTED = setOf(
        "read_file", "list_dir", "glob", "grep", "write_file", "edit_file", "str_replace_editor", "apply_patch", "delete_file",
        "shell", "process_list", "process_output", "process_stop", "ask_user", "todo_write", "skill", "tool_search",
        "request_secret", "spawn_agent", RestoreTool.NAME,
        // RV-v24 SHOULD 5: tools the system prompt itself points at stay offered.
        "load_skill", "memory", "session_search", "run_checks", "skill_create", "skill_patch",
    )

    fun hidden(offered: Map<String, Int>, used: Set<String>, names: Collection<String>): Set<String> =
        names.filter { it !in PROTECTED && it !in used && (offered[it] ?: 0) >= EVIDENCE_RUNS }.toSet()
}

/** One project's TokenEconomizer state, a small JSON file in the app's files (never in the repository). */
class EconomyStore(private val dir: File) {
    data class Project(
        val envelope: MutableList<Int> = ArrayList(),
        val offered: MutableMap<String, Int> = LinkedHashMap(),
        val used: MutableSet<String> = LinkedHashSet(),
        var facts: EnvFacts = EnvFacts(),
    )

    // v25: one lock per project FILE for the whole process — the run's store and the Mémoire screen's store share it,
    // so a fact the person deletes while a run ends is never written back by that run.
    private fun lockFor(projectId: String): Any = synchronized(LOCKS) { LOCKS.getOrPut(file(projectId).absolutePath) { Any() } }

    fun load(projectId: String): Project = synchronized(lockFor(projectId)) { read(projectId) }

    /** Reloads, applies [change], saves — under one lock per project, so two runs of one project both count (RV-v24 SHOULD 3). */
    fun update(projectId: String, change: (Project) -> Unit) = synchronized(lockFor(projectId)) {
        val p = read(projectId)
        runCatching { change(p) }
        write(projectId, p)
    }

    // RV-v24 SHOULD 4: each field on its own — one bad field never blanks the others.
    private fun read(projectId: String): Project {
        val f = file(projectId)
        val o = runCatching { if (f.isFile) JSONObject(f.readText()) else null }.getOrNull() ?: return Project()
        return Project(
            envelope = runCatching { o.optJSONArray("envelope")?.let { a -> (0 until a.length()).map { a.getInt(it) }.toMutableList() } }.getOrNull() ?: ArrayList(),
            offered = runCatching { o.optJSONObject("offered")?.let { m -> m.keys().asSequence().associateWith { m.getInt(it) }.toMutableMap() } }.getOrNull() ?: LinkedHashMap(),
            used = runCatching { o.optJSONArray("used")?.let { a -> (0 until a.length()).map { a.getString(it) }.toMutableSet() } }.getOrNull() ?: LinkedHashSet(),
            facts = runCatching { EnvFacts.fromJson(o.optJSONObject("facts")) }.getOrNull() ?: EnvFacts(),
        )
    }

    private fun write(projectId: String, p: Project) {
        runCatching {
            dir.mkdirs()
            val o = JSONObject().put("v", 2)
                .put("envelope", JSONArray(p.envelope.takeLast(Envelope.KEEP)))
                .put("offered", JSONObject(p.offered as Map<*, *>))
                .put("used", JSONArray(p.used.toList()))
                .put("facts", p.facts.toJson())
            val f = file(projectId)
            val tmp = File(dir, f.name + ".tmp")
            tmp.writeText(o.toString())
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }

    /** v25: the facts the project's Mémoire shows ([EnvFacts.learned]). */
    fun learned(projectId: String): List<EnvFacts.Fact> = runCatching { load(projectId).facts.learned() }.getOrDefault(emptyList())

    /** v25: the person deletes one learned fact; true when it was there. */
    fun forget(projectId: String, factId: String): Boolean {
        var removed = false
        update(projectId) { p -> removed = p.facts.forget(factId) }
        return removed
    }

    private fun file(projectId: String) = File(dir, sha(projectId).take(24) + ".json")

    companion object {
        private val LOCKS = HashMap<String, Any>()

        /** The economy folder of the app's native engine (OutlawEngineWiring's state dir + « economy »). */
        fun forApp(filesDir: File) = EconomyStore(File(File(filesDir, "outlaw/engine"), "economy"))
    }
    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

/**
 * Microsoft TokenEconomizer's three mechanisms around Outlaw's own agent loop, per project: micro-skills (environment
 * facts learned from recurring failures, added to the run's context once they held up — kept in the app's files, never
 * written into the project), tool pruning (tools never used in this project hidden, one call away), and the
 * failure-loop guard (a redirect when the run spirals). Nothing here calls a model; nothing here can approve anything.
 */
class TokenEconomizer(stateDir: File) {
    private val store = EconomyStore(stateDir)

    /** Opens the economy of one main run over [tools]. */
    fun open(context: ToolContext, tools: ToolRegistry): Session {
        val p = store.load(context.projectId)
        val names = tools.specs.map { it.name }
        val hidden = ToolPrune.hidden(p.offered, p.used, names)
        val facts = runCatching { p.facts.injectable() }.getOrDefault(emptyList())
        return Session(context, tools, hidden, names, facts, p.envelope.toList())
    }

    inner class Session internal constructor(
        private val context: ToolContext,
        inner: ToolRegistry,
        hidden: Set<String>,
        private val offeredAtStart: List<String>,
        facts: List<EnvFacts.Fact>,
        envelope: List<Int>,
    ) {
        val guard = SpiralGuard(Envelope.of(envelope))
        private val used = LinkedHashSet<String>()
        private val obs = ArrayList<CommandObserver.Obs>()
        private var calls = 0
        /** The fact ids in this run's context (TokenEconomizer's `injected`): fixed for the whole run. */
        private val injected: Set<String> = facts.map { it.id }.toSet()
        /** The block added to this run's system prompt; empty when no fact qualifies. */
        val factsBlock: String = if (facts.isEmpty()) "" else EnvFacts.HEADER + "\n" + facts.joinToString("\n") { "- " + it.claim() }
        val registry = PrunedToolRegistry(inner, hidden) { call, outcome, c -> observe(call, outcome, c) }

        @Synchronized
        private fun observe(call: ToolCall, outcome: ToolOutcome, c: ToolContext): String? {
            // RV-v24 SHOULD 1: a sub-agent's calls are not this run's (its own loop, its own noise).
            if (c.runId != context.runId) return null
            used += call.name
            calls++
            if (call.name == "shell") {
                val cmd = runCatching { JSONObject(call.argumentsJson).optString("command") }.getOrDefault("")
                if (cmd.isNotBlank()) CommandObserver.observe(calls, cmd, outcome.content, !outcome.isError)?.let { obs += it }
            }
            return guard.record(call.name, call.argumentsJson, outcome.content, outcome.isError)
        }

        /** Folds the finished run into the project's state (reloaded under the project's lock). */
        fun finish(end: RunEnd?) {
            val (usedNow, obsNow, turns) = synchronized(this) { Triple(used.toSet(), obs.toList(), guard.totalTurns) }
            store.update(context.projectId) { p ->
                offeredAtStart.forEach { n -> p.offered[n] = (p.offered[n] ?: 0) + 1 }
                p.used += usedNow
                // envelope.py: only runs that ended well (the agent stopped on its own, no failed check) feed the envelope.
                if (end == RunEnd.VERIFIED || end == RunEnd.DONE) { p.envelope += turns; while (p.envelope.size > Envelope.KEEP) p.envelope.removeAt(0) }
                if (end != RunEnd.CANCELLED) runCatching { p.facts.update(obsNow, injected) }
            }
        }
    }
}

/**
 * The run's tools with the never-used ones of this project hidden from the request (a [RestoreTool] lists them and
 * brings any back at once), each call observed after it ran. Visibility only: [get] still answers a hidden tool, every
 * call still passes the loop's ToolGate with the tool's own access, and the wrapped tool keeps its per-call access and
 * its « Fait automatiquement » line.
 */
class PrunedToolRegistry(
    private val inner: ToolRegistry,
    hidden: Set<String>,
    private val onResult: (ToolCall, ToolOutcome, ToolContext) -> String?,
) : ToolRegistry {
    private val hidden = LinkedHashSet(hidden)
    private val restore = RestoreTool(this)

    val hiddenNames: List<String> @Synchronized get() = hidden.toList()

    @Synchronized
    fun restore(name: String): Boolean = hidden.remove(name)

    override val specs: List<ToolSpec>
        @Synchronized get() {
            val base = inner.specs.filter { it.name !in hidden }
            return if (hidden.isEmpty()) base else base + restore.spec
        }

    override fun get(name: String): Tool? {
        if (name == RestoreTool.NAME) return restore
        val t = inner[name] ?: return null
        // A hidden tool the model calls by name comes back for the rest of the run (it passes the gate like any call).
        synchronized(this) { hidden.remove(name) }
        return observed(t)
    }

    private fun observed(t: Tool): Tool = if (t is AutoLine) ObservedAutoLineTool(t, onResult) else ObservedTool(t, onResult)
}

private open class ObservedTool(val inner: Tool, private val onResult: (ToolCall, ToolOutcome, ToolContext) -> String?) : Tool, CallAccess {
    override val spec: ToolSpec get() = inner.spec
    override fun accessFor(call: ToolCall): ToolAccess = inner.accessFor(call)
    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview = inner.preview(call, context)
    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val out = inner.run(call, context)
        val note = runCatching { onResult(call, out, context) }.getOrNull()
        return if (note == null) out else out.copy(content = out.content + "\n\n" + note)
    }
}

private class ObservedAutoLineTool(inner: Tool, onResult: (ToolCall, ToolOutcome, ToolContext) -> String?) : ObservedTool(inner, onResult), AutoLine {
    override fun autoLine(): String = (inner as AutoLine).autoLine()
}

/** `restore_tool` — brings back a tool hidden in this project because it was never used here. READ: it only changes the list. */
class RestoreTool(private val registry: PrunedToolRegistry) : Tool {
    override val spec: ToolSpec
        get() = ToolSpec(
            NAME,
            "Some tools are hidden in this project because they were never used here: " + registry.hiddenNames.joinToString(", ") +
                ". Call this with one of those names to get it back from your next step (its approvals are unchanged).",
            """{"type":"object","properties":{"name":{"type":"string"}},"required":["name"]}""",
            ToolAccess.READ,
        )

    override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, "Outil", NAME)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val name = runCatching { JSONObject(call.argumentsJson).optString("name") }.getOrDefault("").trim()
        return if (registry.restore(name)) ToolOutcome("$name is available again from your next step.", "Outil rétabli")
        else ToolOutcome("'$name' is not a hidden tool. Hidden: ${registry.hiddenNames.joinToString().ifEmpty { "none" }}.", "Outil introuvable", isError = true)
    }

    companion object { const val NAME = "restore_tool" }
}

/** Runs [inner] and folds the finished main run into its [TokenEconomizer.Session] (sub-agent runs pass straight through). */
class EconomyLoop(private val inner: AgentLoop, private val session: TokenEconomizer.Session) : AgentLoop {
    override suspend fun run(input: RunInput, emit: suspend (EngineEvent) -> Unit): RunResult {
        if (input.parentRunId != null || input.role != AgentRole.MAIN) return inner.run(input, emit)
        var end: RunEnd? = null
        try {
            return inner.run(input, emit).also { end = it.end }
        } finally {
            withContextNonCancellable { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { session.finish(end) } }
        }
    }

    private suspend fun withContextNonCancellable(block: suspend () -> Unit) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { block() } }
}
