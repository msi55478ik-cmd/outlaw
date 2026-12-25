package com.jarves.mh.outlaw.ux

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.agent.AgentLoop
import com.jarves.mh.outlaw.agent.AgentRole
import com.jarves.mh.outlaw.agent.RunInput
import com.jarves.mh.outlaw.agent.RunResult
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.provider.ModelProvider
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalModeSource
import com.jarves.mh.outlaw.tool.GateResult
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolPolicy
import com.jarves.mh.outlaw.tool.ToolRegistry
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Lane H8 — the UX hooks of the « Outlaw » engine, registered by [com.jarves.mh.outlaw.agent.OutlawNativeRunFactory]:
 * tools (todo_write, skill, per-hunk review on every WRITE tool, repo hooks), the provider (BudgetGuard) and the loop
 * ([UxLoop]: !cmd, /commands, @mentions, the repo catalogue, todo reminders, recap, suggested replies, run notifier).
 */
class OutlawUx(
    stateDir: File,
    val budget: BudgetGuard? = null,
    val globalPrompts: File? = null,
    /** v24: the phone's Linux home (host folder) for the person's `~/.agents/skills`; null in tests. */
    guestHome: (() -> File?)? = null,
    /** v24: the folder holding the skills Outlaw ships (Codex's samples, extracted from the APK); null in tests. */
    systemSkills: (() -> File?)? = null,
    /** Called when a main run ends (the Android notifier; null in tests). */
    val onEnded: ((runId: String, projectSlug: String, end: RunEnd, recap: String, detail: String) -> Unit)? = null,
    val endLabels: (RunEnd) -> String = ::defaultLabel,
    /** 0.2.5 ROOT STEER 1: the agent a run works for (its daily budget is checked before each call); null = none. */
    val agentOfRun: (runId: String) -> String? = { null },
) {
    // F4: the global skills (Mémoire et skills with no project) are offered to every run, project or not.
    val extensions = RepoExtensions(File(stateDir, "ux"), com.jarves.mh.outlaw.hermes.HermesKit.globalRootIn(File(stateDir, "hermes")), guestHome, systemSkills)

    fun tools(
        base: ToolRegistry,
        context: ToolContext,
        rules: (ToolContext) -> com.jarves.mh.outlaw.tool.PermissionRules = { com.jarves.mh.outlaw.tool.PermissionRules.load(it.hostWorkspace) },
    ): ToolRegistry {
        val hooks = runCatching { extensions.hooks(context.hostWorkspace) }.getOrDefault(emptyList())
        // v24: Codex's view_image beside the todo and skill tools, behind the project's rules like read_file (RV-v24 MUST 2).
        val extras = listOf(TodoTool(), SkillTool(extensions), com.jarves.mh.outlaw.tool.RuleGuardedTool(com.jarves.mh.outlaw.tool.fs.ViewImageTool(), rules))
        return UxToolRegistry(base, extras) { t ->
            val reviewed = if (t.spec.name in HunkReviewTool.WRITE_TOOLS) HunkReviewTool(t) else t
            if (hooks.any { it.matcher.matches(t.spec.name) }) RepoHookTool(reviewed, hooks) else reviewed
        }
    }

    fun provider(inner: ModelProvider, sessionKey: String, runId: String? = null): ModelProvider =
        budget?.wrap(inner, sessionKey, runId?.let { r -> runCatching { agentOfRun(r) }.getOrNull() }) ?: inner

    fun loop(inner: AgentLoop, tools: ToolRegistry, gate: ToolGate, modes: ApprovalModeSource): AgentLoop = UxLoop(inner, this, tools, gate, modes)

    companion object {
        fun defaultLabel(end: RunEnd): String = EngineTexts.current.let { t ->
            when (end) {
                RunEnd.VERIFIED -> t.endVerified
                RunEnd.DONE, RunEnd.UNVERIFIED -> t.endDone
                RunEnd.PARKED -> t.endParked
                RunEnd.CANCELLED -> t.endCancelled
                else -> t.endFailed
            }
        }
    }
}

/**
 * PB1-3 (RV-H8 SHOULD 6) — every user-visible word the engine writes itself (meter line, budget park, /cost /compact
 * /undo /model answers, `!cmd` refusal, end labels, per-hunk summaries, Doctor's disk lines). The defaults are the French
 * words (the engine without Android, the tests); [com.jarves.mh.ui.OutlawEngineWiring] replaces [current] from
 * res/values-<locale>/strings_pb1.xml with the phone's locale, so every locale reads its own words.
 */
data class EngineTexts(
    val locale: java.util.Locale = java.util.Locale.FRANCE,
    val tokensK: String = "%1${'$'}.1f k",
    val meter: String = "%1${'$'}s jetons · %2${'$'}.1f Mo · %3${'$'}.2f ${'$'}",
    val meterCache: String = "cache %1${'$'}d",
    val park: String = "Budget atteint · continuer\u00A0?",
    /** 0.2.5 ROOT STEER 1: the agent's own day is spent (its daily budget), not the project's cap. */
    val agentPark: String = "Budget du jour de l’agent atteint · continuer\u00A0?",
    val overTokens: String = "jetons",
    val overCost: String = "coût",
    val overData: String = "données",
    val cmdCost: String = "Compteur de la session : %1${'$'}s",
    val notMeasured: String = "non mesuré",
    val cmdCompact: String = "/compact : le contexte est résumé automatiquement à l’approche de la limite ; utilise « Résumer » dans le menu du fil pour le faire maintenant.",
    val cmdUndo: String = "/undo : utilise « Annuler » sur la dernière modification (point de reprise) dans le fil.",
    val cmdModel: String = "/model : choisis le modèle dans le sélecteur du compositeur.",
    val bangRefused: String = "(refusé : la commande n’a pas été lancée)",
    val shellUnavailable: String = "shell indisponible",
    val refused: String = "Refusé",
    val error: String = "Erreur",
    val endVerified: String = "Terminé · Vérifié",
    val endDone: String = "Terminé",
    val endParked: String = "En pause",
    val endCancelled: String = "Arrêté",
    val endFailed: String = "Échec",
    val hunksAllRejected: String = "Modification refusée (%1${'$'}d blocs)",
    val hunksSomeRejected: String = "%1${'$'}d bloc(s) refusé(s)",
    val hunksStale: String = "Modification non appliquée : fichier modifié depuis la revue",
    val diskFree: String = "%1${'$'}.1f Go libres",
    val diskFreed: String = "%1${'$'}.0f Mo libérés",
    val diskFreeOf: String = "%1${'$'}.1f Go libres sur %2${'$'}.1f",
    /** PB1-5 (RV-H8c S1): /compact typed while a run is going (never a silent swallow). */
    val compactBusy: String = "Résumé impossible pendant une exécution : relance /compact quand elle sera finie.",
) {
    /** [pattern] formatted in this texts' locale; a broken translation falls back to the pattern itself. */
    fun fmt(pattern: String, vararg args: Any?): String = runCatching { String.format(locale, pattern, *args) }.getOrDefault(pattern)

    companion object {
        @Volatile var current: EngineTexts = EngineTexts()
    }
}

/** The run's tools plus H8's own; [wrap] is applied to every base tool as it is resolved (the gate sees the same access). */
class UxToolRegistry(private val base: ToolRegistry, extras: List<Tool>, private val wrap: (Tool) -> Tool) : ToolRegistry {
    private val extra: Map<String, Tool> = extras.associateBy { it.spec.name }
    override val specs: List<ToolSpec> get() = base.specs.filter { it.name !in extra } + extra.values.map { it.spec }
    override operator fun get(name: String): Tool? = extra[name] ?: base[name]?.let(wrap)
}

/** HA 40 — `!cmd` in the composer: ShellTool through the run's ToolGate (« Demander » asks; Plan refuses; nothing auto-approves). */
object ShellBang {
    fun parse(prompt: String): String? {
        val t = prompt.trim()
        if (!t.startsWith("!") || t.startsWith("!!") || t.length < 2) return null
        return t.substring(1).trim().ifEmpty { null }
    }

    suspend fun run(command: String, input: RunInput, tools: ToolRegistry, gate: ToolGate, modes: ApprovalModeSource, emit: suspend (EngineEvent) -> Unit): RunResult {
        val runId = input.runId
        val ctx = input.context
        emit(EngineEvent.RunStarted(runId))
        val history = input.history + ModelMessage.User("!$command")
        val tool = tools["shell"] ?: run {
            val unavailable = EngineTexts.current.shellUnavailable
            emit(EngineEvent.RunEnded(runId, RunEnd.FAILED, unavailable))
            return RunResult(RunEnd.FAILED, history, 0, unavailable)
        }
        val call = ToolCall("bang-" + UUID.randomUUID().toString().take(8), tool.spec.name, JSONObject().put("command", command).toString())
        val mode = ToolPolicy.stricter(input.startMode, modes.modeFor(ctx.projectId))
        emit(EngineEvent.ToolStarted(runId, call, command))
        val cleared = gate.clearCall(
            mode, tool, call,
            buildAsk = { ApprovalAsk(runId, ctx.projectSlug, call, tool.preview(call, ctx)) },
            onAsking = { ask -> emit(EngineEvent.AwaitingApproval(runId, call, ask.preview.summary)) },
        )
        val text: String
        when (cleared) {
            is GateResult.Blocked -> {
                emit(EngineEvent.Refused(runId, call, cleared.detail.ifBlank { cleared.reason.name }))
                emit(EngineEvent.ToolFinished(runId, call, EngineTexts.current.refused, failed = true))
                text = "$ $command\n" + EngineTexts.current.bangRefused
            }
            is GateResult.Cleared -> {
                if (cleared.asked) emit(EngineEvent.Approved(runId, call))
                val out = runCatching { tool.run(call, ctx) }.getOrElse { com.jarves.mh.outlaw.tool.ToolOutcome(it.message.orEmpty(), EngineTexts.current.error, isError = true) }
                emit(EngineEvent.ToolFinished(runId, call, out.summary, out.isError))
                if (out.changedPaths.isNotEmpty()) emit(EngineEvent.FilesChanged(runId, out.changedPaths))
                text = "$ $command\n${out.content.take(12_000)}"
            }
        }
        emit(EngineEvent.Text(runId, "```\n$text\n```"))
        emit(EngineEvent.RunEnded(runId, RunEnd.DONE, "!"))
        return RunResult(RunEnd.DONE, history + ModelMessage.Assistant("Sortie de la commande lancée par la personne :\n$text"), 0, "!")
    }
}

/** H8's wrapper of the main loop. Sub-agent runs (parentRunId != null) pass straight through. */
class UxLoop(
    private val inner: AgentLoop,
    private val ux: OutlawUx,
    private val tools: ToolRegistry,
    private val gate: ToolGate,
    private val modes: ApprovalModeSource,
) : AgentLoop {
    override suspend fun run(input: RunInput, emit: suspend (EngineEvent) -> Unit): RunResult {
        if (input.parentRunId != null || input.role != AgentRole.MAIN) return inner.run(input, emit)
        val root = input.context.hostWorkspace
        ShellBang.parse(input.prompt)?.let { return ShellBang.run(it, input, tools, gate, modes, emit) }
        var prompt = input.prompt
        var startMode = input.startMode
        when (val r = Commands.resolve(prompt, Commands.list(root, ux.globalPrompts), root)) {
            is Commands.Resolved.Prompt -> {
                prompt = r.text
                if (r.planMode) startMode = ToolPolicy.stricter(startMode, ProjectApprovalMode.PLAN)
            }
            is Commands.Resolved.Act -> return action(r, input, emit)
            is Commands.Resolved.Unknown, null -> Unit
        }
        prompt = Mentions.expand(prompt, root, lastRun = { Recap.last(input.context.projectId) }).prompt
        // v24 (Codex): `$skill-name` attaches that skill's SKILL.md to this turn.
        // RV-v24 SHOULD 6: no scan on a turn that names no skill.
        if ('$' in prompt) runCatching {
            val all = ux.extensions.skills(root)
            SkillMentions.expand(prompt, all) { s -> ux.extensions.guestPath(s.file, root, input.context.guestWorkspace) }
        }.getOrNull()?.let { prompt = it }
        if (input.history.isEmpty()) runCatching { ux.extensions.catalogue(root) }.getOrNull()?.let { prompt = "$prompt\n\n$it" }

        val runId = input.runId
        Recap.start(runId, input.prompt)
        val reminders = ConcurrentLinkedQueue<String>()
        var steps = 0
        val toolNames = ArrayList<String>()
        val steering: suspend () -> List<String> = {
            val mine = generateSequence { reminders.poll() }.toList()
            (input.steering?.invoke().orEmpty()) + mine
        }
        val wrapped = input.copy(startMode = startMode, prompt = prompt, steering = steering)
        val myEmit: suspend (EngineEvent) -> Unit = { e ->
            when (e) {
                is EngineEvent.StepStarted -> {
                    steps++
                    Recap.stepStarted(runId)
                    if (steps % TodoBoard.REMIND_EVERY == 0) TodoBoard.reminder(runId)?.let { reminders += it }
                    emit(e)
                }
                is EngineEvent.Text -> { Recap.text(runId, e.text); emit(e) }
                is EngineEvent.ToolStarted -> { Recap.step(runId, "${e.call.name}: ${e.detail.take(120)}"); toolNames += e.call.name; emit(e) }
                is EngineEvent.FilesChanged -> { Recap.files(runId, e.paths); emit(e) }
                is EngineEvent.ToolFinished -> {
                    emit(e)
                    if (e.call.name == TodoTool.NAME) emit(EngineEvent.Note(runId, TodoBoard.NOTE_TITLE, TodoBoard.toJson(TodoBoard.get(runId))))
                }
                is EngineEvent.RunEnded -> { beforeEnd(input, startMode, e, toolNames, emit); emit(e) }
                else -> emit(e)
            }
        }
        return try { inner.run(wrapped, myEmit) } finally { Recap.forget(runId) }
    }

    private suspend fun beforeEnd(input: RunInput, mode: ProjectApprovalMode, e: EngineEvent.RunEnded, toolNames: List<String>, emit: suspend (EngineEvent) -> Unit) {
        val runId = input.runId
        val trace = Recap.trace(runId) ?: return
        if (mode == ProjectApprovalMode.PLAN && TodoBoard.get(runId).isEmpty()) {
            val plan = TodoBoard.fromPlan(trace.lastText)
            if (plan.isNotEmpty()) { TodoBoard.set(runId, plan); emit(EngineEvent.Note(runId, TodoBoard.NOTE_TITLE, TodoBoard.toJson(plan))) }
        }
        val stops = runCatching { ux.extensions.hooks(input.context.hostWorkspace) }.getOrDefault(emptyList()).filter { it.event == "Stop" }.mapNotNull { it.context }
        if (stops.isNotEmpty()) emit(EngineEvent.Note(runId, "Hook du projet", stops.joinToString("\n")))
        val chips = Suggestions.after(e.end, toolNames, trace.files.size, trace.lastText)
        if (chips.isNotEmpty()) emit(EngineEvent.Note(runId, Suggestions.NOTE_TITLE, Suggestions.toJson(chips)))
        val recap = Recap.line(trace, e.end, ux.endLabels(e.end))
        Recap.remember(input.context.projectId, recap)
        emit(EngineEvent.Note(runId, RECAP_TITLE, recap))
        // 0.2.0 AB3: the notification shows the start of the answer.
        RunAnswers.put(runId, trace.lastText)
        runCatching { ux.onEnded?.invoke(runId, input.context.projectSlug, e.end, recap, e.detail) }
    }

    private suspend fun action(r: Commands.Resolved.Act, input: RunInput, emit: suspend (EngineEvent) -> Unit): RunResult {
        val runId = input.runId
        val t = EngineTexts.current
        val text = when (r.action) {
            Commands.Action.COST -> t.fmt(t.cmdCost, ux.budget?.meter(input.context.projectId)?.line() ?: t.notMeasured)
            Commands.Action.COMPACT -> t.cmdCompact
            Commands.Action.UNDO -> t.cmdUndo
            Commands.Action.MODEL -> t.cmdModel
        }
        emit(EngineEvent.RunStarted(runId))
        emit(EngineEvent.Text(runId, text))
        emit(EngineEvent.RunEnded(runId, RunEnd.DONE, "/" + r.action.name.lowercase()))
        return RunResult(RunEnd.DONE, input.history, 0, text)
    }

    companion object { const val RECAP_TITLE = "outlaw.recap" }
}
