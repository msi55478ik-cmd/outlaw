package com.jarves.mh.outlaw.brain

/**
 * The « Cerveau » block written in front of an agent's turn, inside its brief (never shown in the chat): the pack's core
 * expertise, then the 3 to 5 cases most relevant to what the person asked — borrowed real cases and the agent's own Vécu,
 * each labelled for what it is — then how to name a verified fix. Bounded: the whole block never exceeds [BUDGET_CHARS]
 * (≈ [BUDGET_CHARS] / 4 tokens), the core never exceeds [CORE_MAX], one case never exceeds [CASE_MAX]. Pure.
 *
 * B4.3 (v2 packs): the method ([ExpertPack.method], ≤ [METHOD_MAX]) stands in for the core it extends; then up to
 * [NEVER_MAX] « Jamais » and [HABITS_MAX] habits (the ones nearest the request first, then the pack's order; any the
 * agent's Mémoire already carries are left out, it is written in front of the turn too), the agent's skills, and the
 * K nearest cases. Never the whole pack: about 1.7k tokens at most.
 */
object BrainBrief {
    const val BUDGET_CHARS = 6_800
    const val CORE_MAX = 1_200
    const val METHOD_MAX = 2_400
    const val NEVER_MAX = 6
    const val HABITS_MAX = 4
    const val ITEM_MAX = 200
    const val CASE_MAX = 380
    const val MAX_CASES = 5
    const val MIN_CASES = 3

    data class Labels(
        val brain: String,
        val cases: String,
        val borrowed: String,
        val own: String,
        val problem: String,
        val cause: String,
        val fix: String,
        val rule: String,
        val vecuHint: String,
        val never: String = FR_NEVER,
        val habits: String = FR_HABITS,
        val skills: String = FR_SKILLS,
        val folder: String = FR_FOLDER,
        /** v25: one of the agent's own lessons, kept because tests or the person proved it. */
        val lesson: String = FR_LESSON,
    ) {
        companion object {
            val FR = Labels(
                brain = "Cerveau « %s » (méthode préinstallée, non validée ; ce n’est pas ton vécu) :",
                cases = "Cas proches de la demande :",
                borrowed = "cas réel emprunté",
                own = "ton vécu : correction vérifiée, cause non vérifiée",
                problem = "problème",
                cause = "cause",
                fix = "correction",
                rule = "règle",
                vecuHint = "Quand tu corriges un échec ou finis une tâche, termine par un bloc outlaw-lecon : {\"lecon\":\"…\",\"ce_qui_a_marche\":\"…\",\"ce_qui_a_rate\":\"…\",\"probleme\":\"…\",\"cause\":\"…\",\"correction\":\"…\"}. Il n’est gardé que si c’est vérifié (tests ou utilisateur).",
            )
        }
    }

    const val FR_NEVER = "Jamais (interdits de l’expert) :"
    const val FR_HABITS = "Habitudes de l’expert :"
    const val FR_FOLDER = "Ton dossier dans Linux : %s (skills/, repos/ pour les dépôts clonés, MCP.md)"
    const val FR_SKILLS = "Tes skills (ouvre le fichier quand la situation se présente) :"
    const val FR_LESSON = "ta leçon, vérifiée"

    /**
     * The block for one turn, or "" when the agent has no pack and no Vécu. Ends with a newline when not empty.
     * [memory] is the agent's Mémoire as written in front of the same turn (its « Jamais » and habits are not repeated);
     * [skills] are the agent's skill files as « name — path ».
     */
    fun compose(
        pack: ExpertPack?, vecu: List<BrainCase>, request: String, labels: Labels = Labels.FR,
        memory: String = "", skills: List<String> = emptyList(), folder: String? = null,
        /** v25: the agent's own proven lessons ([LessonStore]); they join its own pool beside its Vécu. */
        lessons: List<Lesson> = emptyList(),
        /** v25: the pack's expert kit when its exam chose the expert layout ([ExpertKit.layout]); null = the classic block. */
        expert: ExpertKit? = null,
    ): String {
        val own = vecu + lessons.map { it.asBrainCase() }
        if (pack != null && expert != null && expert.slug == pack.slug) return expertLayout(pack, expert, own, request, labels, memory, skills, folder)
        if (pack == null && own.isEmpty()) return ""
        val sb = StringBuilder()
        if (pack != null) {
            sb.append(labels.brain.format(pack.role)).append('\n')
            if (pack.method.isNotBlank()) sb.append(cut(pack.method.trim(), METHOD_MAX)).append('\n')
            else sb.append(cut(pack.core.trim(), CORE_MAX)).append('\n')
            val never = nearest(pack.never.map { it.text }, request, NEVER_MAX, memory)
            if (never.isNotEmpty()) {
                sb.append(labels.never).append('\n')
                never.forEach { sb.append("- ").append(cut(it, ITEM_MAX)).append('\n') }
            }
            val habits = nearest(pack.habits.map { it.habit }, request, HABITS_MAX, memory)
            if (habits.isNotEmpty()) {
                sb.append(labels.habits).append('\n')
                habits.forEach { sb.append("- ").append(cut(it, ITEM_MAX)).append('\n') }
            }
        }
        if (folder != null) sb.append(labels.folder.format(folder)).append('\n')
        if (skills.isNotEmpty()) {
            sb.append(labels.skills).append('\n')
            skills.take(SKILLS_MAX).forEach { sb.append("- ").append(cut(it, ITEM_MAX)).append('\n') }
        }
        val pool = pack?.cases.orEmpty() + own
        val ranked = CaseSearch.rank(request, pool, MAX_CASES)
        val lines = ranked.map { cut(line(it, labels), CASE_MAX) }
        val tail = labels.vecuHint
        val room = BUDGET_CHARS - sb.length - tail.length - labels.cases.length - 4
        var used = 0
        val kept = ArrayList<String>()
        for (l in lines) {
            if (used + l.length + 1 > room) break
            kept += l; used += l.length + 1
        }
        if (kept.isNotEmpty()) {
            sb.append(labels.cases).append('\n')
            kept.forEach { sb.append(it).append('\n') }
        }
        sb.append(tail).append('\n')
        return if (sb.length > BUDGET_CHARS) cut(sb.toString(), BUDGET_CHARS - 1) + "\n" else sb.toString()
    }

    const val SKILLS_MAX = 15

    /** Up to [n] of [items]: those sharing words with [request] first (BM25), then the rest in the pack's order; none
     *  that [memory] already carries. */
    fun nearest(items: List<String>, request: String, n: Int, memory: String = ""): List<String> {
        val pool = items.map(String::trim).filter { it.isNotEmpty() && !memory.contains(it) }
        if (pool.isEmpty()) return emptyList()
        val asCases = pool.mapIndexed { i, t -> BrainCase(i.toString(), t, "", "", "") }
        val hits = CaseSearch.rank(request, asCases, n).map { pool[it.id.toInt()] }
        return (hits + pool).distinct().take(n)
    }

    // ---- v25 expert layout ------------------------------------------------------------------------------------------

    const val EXPERT_BUDGET_CHARS = 11_000
    const val EXPERT_NEVER_MAX = 4
    const val EXPERT_HABITS_MAX = 3
    const val EXPERT_ITEM_MAX = 170
    const val EXPERT_CASES = 3
    const val EXPERT_CASE_MAX = 300
    const val EXAMPLE_MAX = 2_000
    const val CHECKLIST_MAX = 1_600

    /**
     * The rules of the layout the per-expert exam kept (bench « v8 »), minus its two exam-only lines (« write exactly the
     * named file, no project tree » and « your turns are counted »): in a real project they would be wrong.
     */
    const val EXPERT_RULES = "Règles d’exécution (elles passent avant tout le reste) :\n" +
        "- Lance ton code et tes commandes, lis la sortie, puis réponds. Un chiffre se recompte par un second chemin.\n" +
        "- Ne modifie pas les fichiers qu’on te dit de laisser. N’ajoute pas de fichiers que personne n’a demandés, sauf un test qui prouve ta correction.\n" +
        "- Livre comme l’expert livre : quand tu corriges ou produis quelque chose, dis ce qui le prouve (test, commande à lancer, sortie obtenue) et ce que tu n’as pas pu lancer ou vérifier ici.\n" +
        "- Texte en français : apostrophe ’, espace insécable avant : ; ? ! et %, guillemets « » avec espaces insécables, longueurs demandées respectées.\n"
    const val EXAMPLE_HEAD = "Exemple résolu par l’expert (même métier, autre tâche : imite la démarche, pas les chiffres) — %s"
    const val CHECKLIST_HEAD = "Avant de rendre, relis ton travail point par point (corrige ce qui ne passe pas) :"

    /**
     * v25 « cerveaux d’experts »: the block the per-expert exam kept for this trade (persona, whole method, execution
     * rules, habits, ONE worked example of the same trade nearest the request, the nearest cases, « Jamais », how to name
     * a lesson, then the same-trade reviewer's checklist last, right before the task). Bounded at [EXPERT_BUDGET_CHARS].
     */
    private fun expertLayout(
        pack: ExpertPack, kit: ExpertKit, own: List<BrainCase>, request: String, labels: Labels,
        memory: String, skills: List<String>, folder: String?,
    ): String {
        val sb = StringBuilder()
        val role = pack.role.trim().let { r -> r.take(1).lowercase() + r.drop(1) }
        sb.append(if (pack.persona.isNotBlank()) "Tu es ${pack.persona.trim()}, $role.\n" else "Tu es l’expert « ${pack.role.trim()} ».\n")
        sb.append("Méthode :\n").append(cut((pack.method.ifBlank { pack.core }).trim(), METHOD_MAX)).append("\n\n")
        sb.append(EXPERT_RULES).append('\n')
        val habits = nearest(pack.habits.map { it.habit }, request, EXPERT_HABITS_MAX, memory)
        if (habits.isNotEmpty()) {
            sb.append(labels.habits).append('\n')
            habits.forEach { sb.append("- ").append(cut(it, EXPERT_ITEM_MAX)).append('\n') }
        }
        if (folder != null) sb.append(labels.folder.format(folder)).append('\n')
        if (skills.isNotEmpty()) {
            sb.append(labels.skills).append('\n')
            skills.take(SKILLS_MAX).forEach { sb.append("- ").append(cut(it, ITEM_MAX)).append('\n') }
        }
        kit.example(request)?.let { sb.append(exampleBlock(it)) }
        val ranked = CaseSearch.rank(request, pack.cases + own, EXPERT_CASES)
        if (ranked.isNotEmpty()) {
            sb.append(labels.cases).append('\n')
            ranked.forEach { sb.append(cut(line(it, labels), EXPERT_CASE_MAX)).append('\n') }
        }
        val never = nearest(pack.never.map { it.text }, request, EXPERT_NEVER_MAX, memory)
        if (never.isNotEmpty()) {
            sb.append(labels.never).append('\n')
            never.forEach { sb.append("- ").append(cut(it, EXPERT_ITEM_MAX)).append('\n') }
        }
        sb.append(labels.vecuHint).append('\n')
        // Code review SHOULD 5: the reviewer's checklist is never what an over-long brief loses — the head is cut instead.
        val checklist = checklistBlock(kit.checklist)
        val room = EXPERT_BUDGET_CHARS - checklist.length - 1
        val head = if (sb.length > room) cut(sb.toString(), room) + "\n" else sb.toString()
        return head + checklist
    }

    private fun exampleBlock(e: ExpertExample): String {
        val head = EXAMPLE_HEAD.format(e.title) + "\n"
        val fixed = StringBuilder()
        if (e.task.isNotBlank()) fixed.append("Tâche : ").append(e.task.trim()).append('\n')
        if (e.approach.isNotBlank()) fixed.append("Démarche : ").append(e.approach.trim()).append('\n')
        val room = EXAMPLE_MAX - head.length - fixed.length - e.traps.length - 40
        if (e.solution.isNotBlank() && room > 200) fixed.append("Solution : ").append(cut(e.solution.trim(), room)).append('\n')
        if (e.traps.isNotBlank()) fixed.append("Pièges évités : ").append(e.traps.trim()).append('\n')
        return cut(head + fixed, EXAMPLE_MAX).trimEnd('\n') + "\n"
    }

    private fun checklistBlock(items: List<Pair<String, String>>): String {
        if (items.isEmpty()) return ""
        val sb = StringBuilder(CHECKLIST_HEAD).append('\n')
        val per = maxOf(60, (CHECKLIST_MAX - sb.length) / items.size - 6)
        items.forEach { (t, x) -> sb.append("- ").append(t).append(" : ").append(cut(x, maxOf(20, per - t.length))).append('\n') }
        return sb.toString()
    }

    private fun line(c: BrainCase, l: Labels): String = if (c.type == Lesson.TYPE_LESSON) "- [${l.lesson}] ${c.rule.trim()}".replace('\n', ' ') else buildString {
        append("- [").append(if (c.own) l.own else l.borrowed + " " + c.id).append("] ")
        if (c.title.isNotBlank() && !c.own) append(c.title.trim()).append(" — ")
        append(l.problem).append(" : ").append((c.symptom.ifBlank { c.title }).trim())
        if (c.cause.isNotBlank()) append(" ; ").append(l.cause).append(" : ").append(c.cause.trim())
        append(" ; ").append(l.fix).append(" : ").append(c.fix.trim())
        if (c.rule.isNotBlank()) append(" ; ").append(l.rule).append(" : ").append(c.rule.trim())
    }.replace('\n', ' ')

    private fun cut(s: String, max: Int) = if (s.length <= max) s else takeWhole(s, max - 1).trimEnd() + "…"

    /** The first [n] chars of [s], one fewer when the cut would split a surrogate pair (critic N1). */
    fun takeWhole(s: String, n: Int): String = if (n in 1 until s.length && s[n - 1].isHighSurrogate()) s.take(n - 1) else s.take(n)
}
