package com.jarves.mh.outlaw.ux

import java.io.File

/**
 * HA 49 — the spec-driven workflow: a « Cahier » per feature in `.outlaw/specs/<feature>/` with requirements.md,
 * design.md and tasks.md; tasks are `- [ ]` lines that tick themselves off; a task whose `(après N)` dependencies are
 * all done is ready, and ready tasks without dependencies between them can run in parallel.
 * HA 50 (engine side) — comments on passages of a plan/document, sent as ONE steer.
 */
object SpecWorkflow {
    data class SpecTask(val number: Int, val text: String, val done: Boolean, val after: List<Int>)
    data class Spec(val feature: String, val dir: File, val requirements: Boolean, val design: Boolean, val tasks: List<SpecTask>) {
        val ready: List<SpecTask> get() = tasks.filter { t -> !t.done && t.after.all { a -> tasks.firstOrNull { it.number == a }?.done != false } }
        val progress: String get() = "${tasks.count { it.done }}/${tasks.size}"
    }

    private val TASK = Regex("""^\s*-\s*\[([ xX])]\s*(?:(\d+)[.)]\s*)?(.+)$""")
    private val AFTER = Regex("""\((?:après|after)\s+([\d,\s]+)\)""", RegexOption.IGNORE_CASE)

    fun specsDir(root: File) = File(root, ".outlaw/specs")

    fun list(root: File): List<Spec> = specsDir(root).listFiles { f -> f.isDirectory }?.sortedBy { it.name }?.map { load(it) }.orEmpty()

    fun load(dir: File): Spec = Spec(
        dir.name,
        dir,
        File(dir, "requirements.md").isFile,
        File(dir, "design.md").isFile,
        parseTasks(File(dir, "tasks.md").takeIf { it.isFile }?.readText().orEmpty()),
    )

    fun parseTasks(md: String): List<SpecTask> {
        var n = 0
        return md.lines().mapNotNull { l ->
            val m = TASK.find(l) ?: return@mapNotNull null
            n++
            val num = m.groupValues[2].toIntOrNull() ?: n
            val after = AFTER.find(m.groupValues[3])?.groupValues?.get(1)?.split(',')?.mapNotNull { it.trim().toIntOrNull() }.orEmpty()
            SpecTask(num, m.groupValues[3].replace(AFTER, "").trim(), m.groupValues[1].isNotBlank(), after)
        }
    }

    /** Ticks task [number] in tasks.md (the « each task ticks itself off » step); false when not found. */
    fun tick(dir: File, number: Int, done: Boolean = true): Boolean {
        val f = File(dir, "tasks.md").takeIf { it.isFile } ?: return false
        var n = 0
        var hit = false
        val out = f.readLines().map { l ->
            val m = TASK.find(l) ?: return@map l
            n++
            val num = m.groupValues[2].toIntOrNull() ?: n
            if (num != number) l else { hit = true; l.replaceFirst(Regex("""\[[ xX]]"""), if (done) "[x]" else "[ ]") }
        }
        if (hit) f.writeText(out.joinToString("\n") + "\n")
        return hit
    }

    /** The prompt for one phase of a new or existing Cahier. */
    fun phasePrompt(feature: String, phase: String, idea: String = ""): String {
        val d = ".outlaw/specs/${slug(feature)}"
        return when (phase) {
            "requirements" -> "Rédige $d/requirements.md pour : $idea. Exigences numérotées au format « QUAND … ALORS … », critères d'acceptation testables. N'écris rien d'autre."
            "design" -> "Lis $d/requirements.md et rédige $d/design.md : architecture, fichiers touchés, données, risques. N'écris rien d'autre."
            else -> "Lis $d/requirements.md et $d/design.md et rédige $d/tasks.md : une tâche par ligne « - [ ] N. … (après M) » quand elle dépend d'une autre. Puis attends la validation."
        }
    }

    /**
     * RV-H8 MUST 4 — `/spec <fonctionnalité>`: a new Cahier is drafted in ONE run (requirements → design → tasks, through
     * the normal write tools, so « Demander » asks for each file); an existing Cahier with ready tasks runs the next one.
     * `/spec` alone runs the first ready task of any Cahier, or asks which feature to specify.
     */
    fun commandPrompt(args: String, root: File?): String {
        val feature = args.trim()
        val specs = root?.let { list(it) }.orEmpty()
        val existing = if (feature.isEmpty()) specs.firstOrNull { it.ready.isNotEmpty() } else specs.firstOrNull { it.dir.name == slug(feature) }
        if (existing != null && existing.tasks.isNotEmpty()) {
            val next = existing.ready.firstOrNull()
            return if (next != null) taskPrompt(existing, next)
            else "Cahier « ${existing.feature} » (.outlaw/specs/${existing.dir.name}) : toutes les tâches prêtes sont faites (${existing.progress}). Vérifie tasks.md et dis-moi ce qui reste."
        }
        if (feature.isEmpty()) return "Je veux un cahier des charges (.outlaw/specs/<fonctionnalité>/). Demande-moi d'abord quelle fonctionnalité spécifier, sans rien écrire."
        val d = ".outlaw/specs/${slug(feature)}"
        return "Cahier pour : $feature. Dans $d/ : 1) rédige $d/requirements.md (exigences numérotées « QUAND … ALORS … », critères testables) ; " +
            "2) puis $d/design.md (architecture, fichiers touchés, données, risques) ; 3) puis $d/tasks.md : une tâche par ligne " +
            "« - [ ] N. … (après M) » quand elle dépend d'une autre. Ne modifie aucun autre fichier, puis attends la validation."
    }

    /** The prompt that runs one ready task and ticks it. */
    fun taskPrompt(spec: Spec, task: SpecTask): String =
        "Cahier « ${spec.feature} » (.outlaw/specs/${spec.dir.name}) : réalise la tâche ${task.number} — ${task.text}. " +
            "Respecte requirements.md et design.md. Quand elle est faite et vérifiée, coche-la dans tasks.md (- [x])."

    fun slug(s: String) = Commands.slug(s).ifEmpty { "cahier" }

    /** HA 50 — one passage + the person's comment. */
    data class Comment(val passage: String, val text: String)

    /** All comments of a review as ONE steer (one request on 4G). */
    fun commentsSteer(target: String, comments: List<Comment>): String? {
        val kept = comments.filter { it.text.isNotBlank() }
        if (kept.isEmpty()) return null
        return buildString {
            append("Commentaires sur ").append(target).append(" (").append(kept.size).append(") — prends-les tous en compte :\n")
            kept.forEachIndexed { i, c -> append(i + 1).append(". « ").append(c.passage.trim().take(300)).append(" » → ").append(c.text.trim()).append('\n') }
        }
    }
}
