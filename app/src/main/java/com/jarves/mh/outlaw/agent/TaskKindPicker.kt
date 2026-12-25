package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.provider.ModelProfile
import com.jarves.mh.outlaw.provider.TaskKind
import com.jarves.mh.outlaw.provider.ThinkingSetting
import java.util.Locale

/**
 * Picks the [TaskKind] of each model step (scope 33, NATIVE_HARNESS.md §4/§7.3). Lane H1.
 *
 * The profile turns the kind into a thinking setting ([ModelProfile.thinkingFor]); so a quick question does not pay for
 * deep thinking on 4G, while a bug hunt gets it. Rules, first match wins:
 *  1. the person's override for this run (« Réflexion : élevée » chip) — always wins;
 *  2. the role: VERIFIER → VERIFY, CRITIC → CRITIC, EXPLORER → EXPLORE;
 *  3. Plan mode → PLAN;
 *  4. a step right after a failed check (Vérifié or the goal) → DEBUG;
 *  5. step 1: the request's words (fr/en/es) — bug/crash/erreur → DEBUG, plan/architecture → PLAN,
 *     explique/pourquoi/où → EXPLORE, a short question without code words → CHAT; else EDIT;
 *  6. later steps keep the first step's kind, except EXPLORE that becomes EDIT once the agent starts writing.
 * Pure and deterministic (the same inputs give the same kind), so the request prefix stays cacheable.
 */
object TaskKindPicker {
    data class StepFacts(
        val step: Int,
        val prompt: String,
        val role: AgentRole,
        val mode: ProjectApprovalMode,
        val firstKind: TaskKind?,
        val afterFailedCheck: Boolean,
        val wroteSomething: Boolean,
        val override: TaskKind? = null,
    )

    private val debugWords = listOf(
        "bug", "crash", "plante", "erreur", "error", "exception", "stacktrace", "stack trace", "ne marche pas", "marche pas",
        "fonctionne pas", "doesn't work", "broken", "cassé", "casse", "fix", "corrige", "répare", "repare", "debug", "débogue",
        "failing", "échoue", "echoue", "fallo", "arregla",
    )
    private val planWords = listOf(
        "plan", "architecture", "conçois", "concois", "design", "spec", "étapes", "etapes", "roadmap", "comment faire pour",
    )
    private val exploreWords = listOf(
        "explique", "explain", "pourquoi", "why", "où est", "ou est", "where is", "comment marche", "how does", "qu'est-ce que",
        "c'est quoi", "what does", "résume", "resume", "lis ", "read ", "trouve", "find", "cherche", "search", "explica",
    )
    private val codeWords = listOf(
        "fichier", "file", "code", "fonction", "function", "classe", "class", "test", "build", "compile", "gradle", "projet",
        "project", "app", "écran", "ecran", "screen", "ajoute", "add", "crée", "cree", "create", "modifie", "change", "écris", "ecris",
        "write", "implémente", "implemente", "implement", "refactor",
    )

    fun pick(facts: StepFacts): TaskKind {
        facts.override?.let { return it }
        when (facts.role) {
            AgentRole.VERIFIER -> return TaskKind.VERIFY
            AgentRole.CRITIC -> return TaskKind.CRITIC
            AgentRole.EXPLORER -> return TaskKind.EXPLORE
            AgentRole.MAIN, AgentRole.WORKER -> Unit
        }
        if (facts.mode == ProjectApprovalMode.PLAN) return TaskKind.PLAN
        if (facts.afterFailedCheck) return TaskKind.DEBUG
        val first = facts.firstKind
        if (facts.step <= 1 || first == null) return fromPrompt(facts.prompt)
        if (first == TaskKind.EXPLORE && facts.wroteSomething) return TaskKind.EDIT
        return first
    }

    fun fromPrompt(prompt: String): TaskKind {
        // IH28 (DR-IH27 NIT-1): phone keyboards and pasted text type the typographic ’; fold it to ' so « qu’est-ce que »,
        // « c’est quoi », « doesn’t work » match the keyword lists above (written with the straight ').
        val p = prompt.lowercase(Locale.ROOT).replace('’', '\'')
        fun has(words: List<String>) = words.any { p.contains(it) }
        return when {
            has(debugWords) -> TaskKind.DEBUG
            has(planWords) -> TaskKind.PLAN
            has(exploreWords) -> TaskKind.EXPLORE
            p.length < 120 && !has(codeWords) -> TaskKind.CHAT
            else -> TaskKind.EDIT
        }
    }

    /**
     * The effort word for a request when no profile is known (a provider default): the same scale the profiles use.
     * With a profile, [ModelProfile.thinkingFor] decides.
     */
    fun defaultThinking(kind: TaskKind): ThinkingSetting = when (kind) {
        TaskKind.CHAT, TaskKind.SUMMARIZE -> ThinkingSetting.OFF
        TaskKind.EXPLORE, TaskKind.EDIT, TaskKind.VERIFY -> ThinkingSetting("low", 2_048)
        TaskKind.PLAN, TaskKind.CRITIC -> ThinkingSetting("medium", 8_192)
        TaskKind.DEBUG -> ThinkingSetting("high", 16_384)
    }

    fun thinkingFor(profile: ModelProfile?, kind: TaskKind): ThinkingSetting =
        profile?.thinkingFor(kind) ?: defaultThinking(kind)
}
