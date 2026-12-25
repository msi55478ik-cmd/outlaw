package com.jarves.mh.outlaw.bench

import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.profile.OutlawProfiles
import com.jarves.mh.outlaw.profile.ToolWireNames
import com.jarves.mh.outlaw.provider.CacheStrategy
import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.outlaw.provider.ModelProfile
import com.jarves.mh.outlaw.provider.TaskKind
import com.jarves.mh.outlaw.provider.ThinkingSetting
import com.jarves.mh.outlaw.provider.ToolDialect
import com.jarves.mh.outlaw.provider.TuningRule
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** ONE change to a profile (NATIVE_HARNESS.md §7.4: prompt line, thinking table, edit style, cache breakpoints). */
sealed interface TuningChange {
    /** What « Ce qu'Outlaw a appris » shows, in French. */
    val label: String
    fun applyTo(p: ModelProfile): ModelProfile

    data class PromptLine(val line: String, override val label: String) : TuningChange {
        override fun applyTo(p: ModelProfile) = p.copy(systemPrompt = p.systemPrompt.trimEnd() + "\n- " + line)
    }

    data class Thinking(val kind: TaskKind, val setting: ThinkingSetting) : TuningChange {
        override val label get() = "Réflexion ${kind.name} : ${setting.effort ?: "off"}${setting.budgetTokens?.let { " ($it jetons)" } ?: ""}"
        override fun applyTo(p: ModelProfile) = p.copy(thinkingByTask = p.thinkingByTask + (kind to setting))
    }

    data class Edit(val style: EditStyle) : TuningChange {
        override val label get() = "Outil d’édition : ${style.name}"
        override fun applyTo(p: ModelProfile) = p.copy(editStyle = style, toolNames = ToolWireNames.forStyle(style))
    }

    data class Cache(val strategy: CacheStrategy) : TuningChange {
        override val label get() = "Cache du prompt : ${strategy.name}"
        override fun applyTo(p: ModelProfile) = p.copy(cache = strategy)
    }
}

/** A change and the failed tasks it answers. */
data class TuningProposal(val change: TuningChange, val reason: String, val evidence: List<String>)

enum class TuningOutcome { KEPT, REJECTED_SCORE, REJECTED_BY_USER, INCOMPLETE, NOTHING_TO_TRY, ROLLBACK }

/** One line of « Ce qu'Outlaw a appris » (and of the curve's annotations). */
data class LearnedEntry(
    val at: Long,
    val profileId: String,
    val fromVersion: Int,
    val toVersion: Int?,
    val label: String,
    val reason: String,
    val outcome: TuningOutcome,
    val basePassed: Int = 0,
    val candPassed: Int = 0,
    val total: Int = 0,
    val baseHeldOut: Int = 0,
    val candHeldOut: Int = 0,
    val heldOutTotal: Int = 0,
    val baseMb: Double = 0.0,
    val candMb: Double = 0.0,
)

/** `files/bench/learned.json`, newest last. */
class LearnedLog(private val file: File) {
    @Synchronized
    fun all(): List<LearnedEntry> {
        val arr = runCatching { JSONArray(file.readText()) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::decode) }
    }

    fun forProfile(profileId: String): List<LearnedEntry> = all().filter { it.profileId == profileId }

    @Synchronized
    fun add(e: LearnedEntry) {
        val arr = runCatching { JSONArray(file.readText()) }.getOrNull() ?: JSONArray()
        arr.put(encode(e))
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(file)) { file.writeText(arr.toString()); tmp.delete() }
    }

    private fun encode(e: LearnedEntry) = JSONObject().put("at", e.at).put("profile", e.profileId).put("from", e.fromVersion)
        .put("to", e.toVersion ?: JSONObject.NULL).put("label", e.label).put("reason", e.reason).put("outcome", e.outcome.name)
        .put("basePassed", e.basePassed).put("candPassed", e.candPassed).put("total", e.total)
        .put("baseHeldOut", e.baseHeldOut).put("candHeldOut", e.candHeldOut).put("heldOutTotal", e.heldOutTotal)
        .put("baseMb", e.baseMb).put("candMb", e.candMb)

    private fun decode(o: JSONObject) = LearnedEntry(
        o.optLong("at"), o.optString("profile"), o.optInt("from"), if (o.isNull("to")) null else o.optInt("to"),
        o.optString("label"), o.optString("reason"),
        runCatching { TuningOutcome.valueOf(o.optString("outcome")) }.getOrDefault(TuningOutcome.REJECTED_SCORE),
        o.optInt("basePassed"), o.optInt("candPassed"), o.optInt("total"), o.optInt("baseHeldOut"), o.optInt("candHeldOut"),
        o.optInt("heldOutTotal"), o.optDouble("baseMb", 0.0), o.optDouble("candMb", 0.0),
    )
}

/** What the person is shown before a kept change is applied (« Valider » / « Refuser »). */
data class TuningDecision(val profileId: String, val fromVersion: Int, val proposal: TuningProposal, val base: BenchReport, val candidate: BenchReport)

/**
 * Proposes one change at a time from the failed tasks' transcripts, measures it on the whole bench, and keeps it only when
 * [TuningRule.keeps] says the score rose without losing any held-out task (and the held-out count did not drop), AND the
 * person validated it. A kept change becomes version n+1 in [OutlawProfiles]; [rollback] reactivates any older version.
 */
class ProfileTuner(
    private val runner: BenchRunner,
    private val profiles: OutlawProfiles,
    private val log: LearnedLog,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** The best untried change for [base]'s failures, or null. Pure: reads the report, writes nothing. */
    fun propose(profile: ModelProfile, base: BenchReport, tried: Set<String> = emptySet()): TuningProposal? =
        candidates(profile, base).firstOrNull { it.change.label !in tried }

    /** Every applicable change, most evidence first. */
    fun candidates(profile: ModelProfile, base: BenchReport): List<TuningProposal> {
        val failed = base.results.filter { it.status == TaskStatus.FAILED && it.slice == BenchSlice.TRAIN }
        val out = mutableListOf<TuningProposal>()
        fun add(change: TuningChange, reason: String, tasks: List<TaskResult>) {
            if (tasks.isNotEmpty() && out.none { it.change.label == change.label }) out += TuningProposal(change, reason, tasks.map { it.taskId })
        }
        val tasks = failed.associateWith { BenchTasks.byId(it.taskId) }
        val codeTasks = failed.filter { tasks[it]?.kind in CODE_KINDS }
        add(PROMPT_VERIFY, "tâches de code ratées sans lancer les tests", codeTasks.filter { r -> r.calls.none { it.name in SHELL_NAMES } })
        add(PROMPT_NO_TEST_EDIT, "un test existant a été modifié au lieu du code", codeTasks.filter { r -> r.calls.any { touchesTest(it.argumentsJson) } && tasks[r]?.kind == TaskKind.DEBUG })
        add(PROMPT_ANDON, "demande ambiguë exécutée sans poser de question", failed.filter { r -> "?" !in r.finalText && r.checkerOutput.contains("question") })
        add(PROMPT_CITE, "réponse sans citation fichier:ligne", failed.filter { r -> tasks[r]?.kind == TaskKind.EXPLORE && Regex("citation|line|ligne").containsMatchIn(r.checkerOutput) })
        add(PROMPT_READ_ONLY, "fichiers modifiés alors que la tâche demandait une réponse", failed.filter { r -> r.checkerOutput.contains("unexpected changes") && tasks[r]?.kind in ANSWER_KINDS })
        val editErrors = failed.filter { r -> r.toolErrors.count { e -> EDIT_NAMES.any { e.startsWith(it) } } >= 2 }
        nextEditStyle(profile.editStyle)?.let { add(TuningChange.Edit(it), "l’outil d’édition échoue souvent", editErrors) }
        failed.filter { it.end == RunEnd.STEP_LIMIT || it.end == RunEnd.TIME_LIMIT }.groupBy { tasks[it]?.kind }.forEach { (kind, rs) ->
            if (kind != null) bump(profile.thinkingFor(kind))?.let { add(TuningChange.Thinking(kind, it), "limite de pas atteinte en ${kind.name}", rs) }
        }
        val byEvidence = out.sortedByDescending { it.evidence.size }.toMutableList()
        // Data saving comes last: it can only be kept by TuningRule's « same passes, ≥ 15 % less 4G data » branch.
        if (profile.cache == CacheStrategy.NONE) {
            cacheFor(profile.dialect)?.let { s ->
                val used = base.results.filter { it.megabytes > 0.0 }
                if (used.isNotEmpty()) byEvidence += TuningProposal(TuningChange.Cache(s), "prompt renvoyé en entier à chaque pas (4G)", used.map { it.taskId })
            }
        }
        return byEvidence
    }

    /**
     * One tuning round: measure [profile] (or reuse [base]) and the proposal on the whole bench, decide with [TuningRule],
     * ask [validate] (the person's « Valider »), store version n+1 when kept. Every outcome is logged.
     */
    suspend fun round(
        profile: ModelProfile,
        agent: BenchAgent,
        replay: Boolean,
        validate: suspend (TuningDecision) -> Boolean,
        conditions: BenchConditions? = null,
        base: BenchReport? = null,
    ): Pair<TuningOutcome, LearnedEntry?> {
        val baseline = base?.takeIf { it.slice == BenchSlice.ALL && it.version == profile.version && it.profileId == profile.id }
            ?: runner.run(profile, BenchSlice.ALL, agent, replay, conditions)
        val tried = log.forProfile(profile.id).filter { it.fromVersion == profile.version }.map { it.label }.toSet()
        val proposal = propose(profile, baseline, tried) ?: return TuningOutcome.NOTHING_TO_TRY to null
        val candidateProfile = proposal.change.applyTo(profile)
        val cand = runner.run(candidateProfile, BenchSlice.ALL, agent, replay, conditions, save = false)
        val heldOutTotal = baseline.counted(BenchSlice.HELD_OUT)
        fun entry(outcome: TuningOutcome, to: Int?) = LearnedEntry(
            clock(), profile.id, profile.version, to, proposal.change.label, proposal.reason, outcome,
            baseline.passed(BenchSlice.ALL), cand.passed(BenchSlice.ALL), baseline.counted(BenchSlice.ALL),
            baseline.passed(BenchSlice.HELD_OUT), cand.passed(BenchSlice.HELD_OUT), heldOutTotal,
            baseline.score.megabytes, cand.score.megabytes,
        ).also(log::add)
        if (!baseline.complete || !cand.complete || baseline.benchHash != cand.benchHash) return TuningOutcome.INCOMPLETE to entry(TuningOutcome.INCOMPLETE, null)
        val kept = keeps(baseline, cand)
        if (!kept) return TuningOutcome.REJECTED_SCORE to entry(TuningOutcome.REJECTED_SCORE, null)
        if (!validate(TuningDecision(profile.id, profile.version, proposal, baseline, cand))) {
            return TuningOutcome.REJECTED_BY_USER to entry(TuningOutcome.REJECTED_BY_USER, null)
        }
        val stored = profiles.add(candidateProfile)
        runner.saveAs(cand, stored.version)
        return TuningOutcome.KEPT to entry(TuningOutcome.KEPT, stored.version)
    }

    /** « Annuler » in « Ce qu'Outlaw a appris »: makes [version] active again (1 tap) and logs it. */
    suspend fun rollback(profileId: String, version: Int): Boolean {
        val from = profiles.activeVersion(profileId) ?: return false
        val ok = profiles.activate(profileId, version)
        if (ok) log.add(LearnedEntry(clock(), profileId, from, version, "Retour à la version $version", "annulé par toi", TuningOutcome.ROLLBACK))
        return ok
    }

    companion object {
        val CODE_KINDS = setOf(TaskKind.EDIT, TaskKind.DEBUG)
        val ANSWER_KINDS = setOf(TaskKind.EXPLORE, TaskKind.CHAT)
        val SHELL_NAMES = setOf("shell")
        val EDIT_NAMES = listOf("edit_file", "str_replace_editor", "apply_patch", "write_file")

        val PROMPT_VERIFY = TuningChange.PromptLine(
            "Before you finish a code change, run the project's tests or the command that shows the bug with the shell tool, and fix what fails.",
            "Lancer les tests avant de finir",
        )
        val PROMPT_NO_TEST_EDIT = TuningChange.PromptLine(
            "Never edit or delete an existing test to make it pass: fix the code under test.",
            "Ne jamais modifier un test pour le faire passer",
        )
        val PROMPT_ANDON = TuningChange.PromptLine(
            "When a request could mean several different things (for example several matching files), change nothing and ask one short question naming the options.",
            "Demander quand la demande est ambiguë",
        )
        val PROMPT_CITE = TuningChange.PromptLine(
            "When you answer a question about the code, cite each place as path:line.",
            "Citer fichier:ligne dans les réponses",
        )
        val PROMPT_READ_ONLY = TuningChange.PromptLine(
            "When the person asks for an explanation, an answer or a message, do not modify any file.",
            "Ne rien modifier quand on demande une réponse",
        )

        /** The rule used to keep a change: TuningRule over every counted task, no held-out task lost, held-out count not lower. */
        fun keeps(base: BenchReport, cand: BenchReport): Boolean =
            TuningRule.keeps(base.score, cand.score, mustKeep = BenchTasks.HELD_OUT_IDS) &&
                cand.passed(BenchSlice.HELD_OUT) >= base.passed(BenchSlice.HELD_OUT)

        fun touchesTest(argumentsJson: String): Boolean = Regex("(^|[\\\\/\"])test[^\"]*\\.(kt|py|js)").containsMatchIn(argumentsJson)

        fun nextEditStyle(s: EditStyle): EditStyle? = when (s) {
            EditStyle.APPLY_PATCH, EditStyle.STR_REPLACE -> EditStyle.OLD_NEW_STRING
            EditStyle.OLD_NEW_STRING -> EditStyle.STR_REPLACE
        }

        fun bump(t: ThinkingSetting): ThinkingSetting? = when {
            t.effort == null && t.budgetTokens == null -> ThinkingSetting("low", 2_048)
            t.effort == "minimal" || t.effort == "low" || (t.budgetTokens ?: 0) in 1..2_048 -> ThinkingSetting("medium", 8_192)
            t.effort == "medium" || (t.budgetTokens ?: 0) in 2_049..8_192 -> ThinkingSetting("high", 16_384)
            else -> null
        }

        fun cacheFor(d: ToolDialect): CacheStrategy? = when (d) {
            ToolDialect.ANTHROPIC_MESSAGES -> CacheStrategy.EXPLICIT_BREAKPOINTS
            ToolDialect.OPENAI_RESPONSES -> CacheStrategy.IMPLICIT_KEYED
            ToolDialect.GEMINI_FUNCTIONS, ToolDialect.OPENAI_CHAT_COMPAT -> CacheStrategy.IMPLICIT
        }
    }
}
