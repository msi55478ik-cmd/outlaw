package com.jarves.mh.outlaw.ux

import java.io.File

/**
 * Scope 26 / MASTER_SPEC 6.3 — the slash palette. Built-ins (/review /test /commit /plan /compact /cost /undo /model),
 * project commands (`.outlaw/commands/<…>.md`, `.claude/commands/<…>.md`, `$ARGUMENTS` and `$1…$9`), the prompt library
 * (HA 70: `.outlaw/prompts/<…>.md` + the global library) and recipes (HA 72: `.outlaw/recipes/<…>.yaml`, `{{param}}`).
 */
object Commands {
    enum class Source { BUILTIN, PROJECT, CLAUDE, PROMPT, RECIPE }
    /** Built-ins the chat performs itself (no model call). */
    enum class Action { COMPACT, COST, UNDO, MODEL }
    const val SPEC = "spec"

    data class SlashCommand(
        val name: String,
        val description: String,
        val source: Source,
        val template: String? = null,
        val action: Action? = null,
        val params: List<Pair<String, String?>> = emptyList(),
    )

    sealed interface Resolved {
        /** Send [text] to the engine; [planMode] = run this turn in Plan (read-only, the plan becomes the todo list). */
        data class Prompt(val text: String, val command: String, val planMode: Boolean = false) : Resolved
        data class Act(val action: Action, val args: String) : Resolved
        data class Unknown(val name: String) : Resolved
    }

    /** The `/review` prompt: Codex's defect-first review rules, in French for the person's chat. */
    const val REVIEW_PROMPT: String =
        "Fais une revue de code des changements non commités (git status, git diff, indexé et non indexé). Si on te donne une " +
            "branche, compare ce qui serait fusionné : git merge-base HEAD <branche>, puis git diff <sha>. Lis d’abord les AGENTS.md " +
            "qui s’appliquent aux fichiers changés. Parcours tout le diff, sans t’arrêter au premier problème. Ne signale un problème " +
            "que s’il est introduit par ce changement, concret et actionnable, démontrable dans le code (scénario ou chemin d’appel), " +
            "et que l’auteur le corrigerait s’il le savait ; pas de spéculation, pas de problème déjà présent avant, pas de détail de " +
            "style, pas de changement voulu. Une entrée par problème, les plus graves d’abord, en mots simples : « Bloquant : " +
            "titre — chemin/fichier:ligne », puis un seul court paragraphe : le scénario et pourquoi c’est faux. Gravité, en un " +
            "mot : Bloquant (bloque tout), Urgent, À corriger, Mineur (mais utile). Si rien ne passe ces critères, dis « Aucun " +
            "problème trouvé. » sans en inventer. Termine par un avis global (correct ou non) et les tests qui manquent. Réponds " +
            "dans la langue de la personne. Ne modifie aucun fichier. \$ARGUMENTS"

    val BUILTINS: List<SlashCommand> = listOf(
        // v24: Codex's review rules (codex-rs/prompts/templates/review/rubric.md and the bundled review-agent skill,
        // Apache-2.0): only defects the change introduces, Codex's four P0–P3 levels said in plain words, every finding,
        // « Aucun problème trouvé » when none, in the person's language.
        SlashCommand("review", "Relire les changements non commités", Source.BUILTIN, REVIEW_PROMPT),
        SlashCommand("test", "Lancer les tests et corriger", Source.BUILTIN,
            "Trouve et lance les tests du projet (la commande demandera ton accord). S'il y a des échecs, explique la cause " +
                "et corrige-les, puis relance. \$ARGUMENTS"),
        SlashCommand("commit", "Préparer et faire un commit", Source.BUILTIN,
            "Lis git status et git diff (indexé et non indexé). Rédige un message de commit au format conventional commits " +
                "(type(portée): résumé ≤ 72 car., puis le pourquoi), montre-le, puis indexe et commite (chaque commande demande ton accord). \$ARGUMENTS"),
        SlashCommand("plan", "Planifier sans rien modifier", Source.BUILTIN,
            "Mode Plan : lis le projet et rédige un plan numéroté pour : \$ARGUMENTS. Ne modifie aucun fichier. " +
                "Écris le plan avec todo_write puis attends la validation."),
        SlashCommand(SPEC, "Cahier : exigences, conception, tâches (.outlaw/specs)", Source.BUILTIN, "\$ARGUMENTS"),
        SlashCommand("compact", "Résumer le contexte", Source.BUILTIN, action = Action.COMPACT),
        SlashCommand("cost", "Compteur de la session", Source.BUILTIN, action = Action.COST),
        SlashCommand("undo", "Annuler la dernière modification", Source.BUILTIN, action = Action.UNDO),
        SlashCommand("model", "Changer de modèle", Source.BUILTIN, action = Action.MODEL),
    )

    /** Every command the palette shows for a project, built-ins first; a project command never hides a built-in. */
    fun list(root: File?, globalPrompts: File? = null): List<SlashCommand> {
        val out = LinkedHashMap<String, SlashCommand>()
        BUILTINS.forEach { out[it.name] = it }
        fun addMd(dir: File?, source: Source) {
            dir?.listFiles { f -> f.isFile && f.name.endsWith(".md") }?.sortedBy { it.name }?.forEach { f ->
                val name = slug(f.nameWithoutExtension)
                if (name.isEmpty() || name in out) return@forEach
                val (front, body) = frontMatter(runCatching { f.readText() }.getOrDefault(""))
                val desc = front["description"] ?: body.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(80).orEmpty()
                out[name] = SlashCommand(name, desc, source, body.trim())
            }
        }
        if (root != null) {
            addMd(File(root, ".outlaw/commands"), Source.PROJECT)
            addMd(File(root, ".claude/commands"), Source.CLAUDE)
            addMd(File(root, ".outlaw/prompts"), Source.PROMPT)
            File(root, ".outlaw/recipes").listFiles { f -> f.isFile && (f.name.endsWith(".yaml") || f.name.endsWith(".yml")) }
                ?.sortedBy { it.name }?.forEach { f ->
                    val r = Recipes.parse(runCatching { f.readText() }.getOrDefault("")) ?: return@forEach
                    val name = slug(f.nameWithoutExtension)
                    if (name.isNotEmpty() && name !in out) out[name] = SlashCommand(name, r.description.ifBlank { r.title }, Source.RECIPE, r.prompt, params = r.params)
                }
        }
        addMd(globalPrompts, Source.PROMPT)
        return out.values.toList()
    }

    /** The palette entries matching what follows `/` in the composer. */
    fun complete(all: List<SlashCommand>, typed: String): List<SlashCommand> {
        val q = typed.removePrefix("/").substringBefore(' ').lowercase()
        return all.filter { it.name.startsWith(q) } + all.filter { !it.name.startsWith(q) && q.length >= 2 && q in it.name }
    }

    /** null when [input] is not a slash command (it is then sent as typed). */
    fun resolve(input: String, all: List<SlashCommand>, root: File? = null): Resolved? {
        val t = input.trimStart()
        if (!t.startsWith("/") || t.startsWith("//")) return null
        val typedName = t.removePrefix("/").substringBefore(' ').substringBefore('\n')
        val name = typedName.lowercase()
        if (name.isEmpty() || !name.all { it.isLetterOrDigit() || it == '-' || it == '_' }) return null
        val args = t.removePrefix("/").drop(typedName.length).trim()
        val cmd = all.firstOrNull { it.name == name } ?: return Resolved.Unknown(name)
        cmd.action?.let { return Resolved.Act(it, args) }
        if (name == SPEC && cmd.source == Source.BUILTIN) return Resolved.Prompt(SpecWorkflow.commandPrompt(args, root), name)
        val template = cmd.template.orEmpty()
        val text = if (cmd.source == Source.RECIPE) Recipes.fill(template, cmd.params, args) else substitute(template, args)
        return Resolved.Prompt(text.trim(), name, planMode = name == "plan")
    }

    /** `$ARGUMENTS` = everything after the name; `$1…$9` = its words; a template without `$ARGUMENTS` gets them appended. */
    fun substitute(template: String, args: String): String {
        val words = args.split(Regex("\\s+")).filter { it.isNotEmpty() }
        var out = template
        for (i in 9 downTo 1) out = out.replace("\$$i", words.getOrNull(i - 1).orEmpty())
        return if ("\$ARGUMENTS" in template) out.replace("\$ARGUMENTS", args) else if (args.isBlank()) out else "$out\n\n$args"
    }

    fun frontMatter(text: String): Pair<Map<String, String>, String> {
        if (!text.startsWith("---")) return emptyMap<String, String>() to text
        val end = text.indexOf("\n---", 3)
        if (end < 0) return emptyMap<String, String>() to text
        val map = text.substring(3, end).lines().mapNotNull { l ->
            val i = l.indexOf(':')
            if (i <= 0) null else l.substring(0, i).trim().lowercase() to l.substring(i + 1).trim().trim('"', '\'')
        }.toMap()
        return map to text.substring(end + 4).trimStart('\n')
    }

    fun slug(name: String) = name.lowercase().replace(Regex("[^a-z0-9_-]+"), "-").trim('-')
}

/** HA 72 — recipes: a small YAML subset (title, description, parameters with key/default, prompt: | block). */
object Recipes {
    data class Recipe(val title: String, val description: String, val prompt: String, val params: List<Pair<String, String?>>)

    fun parse(yaml: String): Recipe? {
        var title = ""
        var description = ""
        val prompt = StringBuilder()
        val params = ArrayList<Pair<String, String?>>()
        var inPrompt = false
        var inParams = false
        var current: String? = null
        for (raw in yaml.lines()) {
            val l = raw.trimEnd()
            if (inPrompt) {
                if (l.isEmpty() || l.startsWith(" ") || l.startsWith("\t")) { prompt.append(l.trim()).append('\n'); continue }
                inPrompt = false
            }
            val top = !l.startsWith(" ") && !l.startsWith("-")
            if (top) inParams = false
            when {
                l.startsWith("title:") -> title = value(l)
                l.startsWith("description:") -> description = value(l)
                l.startsWith("prompt:") -> { val v = value(l); if (v == "|" || v == ">" || v.isEmpty()) inPrompt = true else prompt.append(v) }
                l.startsWith("parameters:") -> inParams = true
                inParams && l.trim().startsWith("- key:") -> { current = value(l.trim().removePrefix("- ")); params += current to null }
                inParams && l.trim().startsWith("default:") && current != null ->
                    params[params.size - 1] = current to value(l.trim())
            }
        }
        if (prompt.isBlank()) return null
        return Recipe(title, description, prompt.toString().trim(), params)
    }

    private fun value(line: String) = line.substringAfter(':').trim().trim('"', '\'')

    /** `{{key}}` from `key=value` words in [args]; missing ones take their default; the rest of the args is appended. */
    fun fill(template: String, params: List<Pair<String, String?>>, args: String): String {
        val given = Regex("""(\w+)=("[^"]*"|\S+)""").findAll(args).associate { it.groupValues[1] to it.groupValues[2].trim('"') }
        var out = template
        params.forEach { (k, d) -> out = out.replace("{{$k}}", given[k] ?: d.orEmpty()) }
        given.forEach { (k, v) -> out = out.replace("{{$k}}", v) }
        val rest = args.replace(Regex("""(\w+)=("[^"]*"|\S+)"""), "").trim()
        return if (rest.isEmpty()) out else "$out\n\n$rest"
    }
}
