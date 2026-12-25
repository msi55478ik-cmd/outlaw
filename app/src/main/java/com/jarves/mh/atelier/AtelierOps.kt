package com.jarves.mh.atelier

import org.json.JSONArray
import org.json.JSONObject

/**
 * The `outlaw_config` operations, shared by the native engine's tool ([OutlawConfigTool]) and the guest bridge that
 * Antigravity reaches through its MCP server ([AtelierBridge]). Reads (`list`, `get`, `diff`, `history`) answer at
 * once; writes (`set`, `delete`, `undo`, `revert`) are applied by [write] ONLY after the caller's approval gate said yes
 * — this class never decides that. Answers are plain text for the model, in French like the app.
 */
class AtelierOps(
    private val store: AtelierStore,
    /** The shipped text of a path when it has none in the Atelier (the default theme / loop JSON, the asset prompt). */
    private val defaults: (String) -> String?,
    /** Prompt profile ids (`prompts/<id>.md`), for `list`. */
    private val promptIds: List<String>,
    /** RRSI's critic, judge and edit history for the agent-loop files (null = none, e.g. theme-only tests). */
    val evaluator: AtelierEvaluator? = null,
) {
    data class Request(val op: String, val path: String?, val content: String?, val change: Int?, val summary: String?)

    /** What the approval card shows for a write: one sentence, the file, the diff. Or why the write is refused already. */
    sealed interface Preview {
        data class Ready(val summary: String, val path: String, val diff: String) : Preview
        data class Refused(val reason: String) : Preview
    }

    companion object {
        val READS = setOf("list", "get", "diff", "history")
        val WRITES = setOf("set", "delete", "undo", "revert")
        const val TOOL_NAME = "outlaw_config"
        const val DESCRIPTION =
            "Outlaw Studio : lit et modifie Outlaw lui-même depuis le chat. Fichiers : theme.json (couleurs, polices, tailles, " +
                "coins, espacement, mise en page ; appliqué tout de suite), loop.json (réglages de la boucle d’agent ; tools.deny / " +
                "tools.ask ne font que restreindre), prompts/<profil>.md (prompt système d’un profil). op = list | get | diff | " +
                "history (lecture) ou set | delete | undo | revert (modification, montrée avant d’être appliquée — diff compris — à " +
                "la personne qui accepte ou refuse ; rechargée à chaud ensuite, chaque changement a un bouton Annuler). Valeur " +
                "invalide = rien n’est changé et la raison est renvoyée. Sans cette commande : le dossier .outlaw-harness du projet " +
                "(ou /workspace/outlaw-harness) contient tout Outlaw Studio, lisible et modifiable avec tes outils de fichiers ; " +
                "lis son MANIFEST.md. Le mode d’approbation, le hook d’approbation, la liste « Toujours autorisé », les moteurs, " +
                "les clés et les serveurs MCP ne sont pas modifiables."
        val SCHEMA: String = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("op", JSONObject().put("type", "string").put("enum", JSONArray(listOf("list", "get", "diff", "history", "set", "delete", "undo", "revert"))))
                    .put("path", JSONObject().put("type", "string").put("description", "theme.json, loop.json ou prompts/<profil>.md"))
                    .put("content", JSONObject().put("type", "string").put("description", "set / diff : le nouveau contenu complet du fichier"))
                    .put("change", JSONObject().put("type", "integer").put("description", "undo : le numéro du changement ; revert : la version à restaurer"))
                    .put("summary", JSONObject().put("type", "string").put("description", "une phrase pour la personne : ce que change la modification")),
            )
            .put("required", JSONArray(listOf("op")))
            .toString()

        fun parse(argumentsJson: String): Request? {
            val o = runCatching { JSONObject(argumentsJson) }.getOrNull() ?: return null
            val op = o.optString("op").trim().lowercase()
            if (op !in READS && op !in WRITES) return null
            fun s(k: String) = if (o.has(k) && !o.isNull(k)) o.optString(k) else null
            val change = if (o.has("change") && !o.isNull("change")) (o.opt("change") as? Number)?.toInt() ?: o.optString("change").toIntOrNull() else null
            return Request(op, s("path")?.trim(), s("content"), change, s("summary")?.trim())
        }

        fun isWrite(r: Request) = r.op in WRITES
    }

    /** Answers a read operation. */
    fun read(r: Request): String = when (r.op) {
        "list" -> list()
        "get" -> r.path?.let(::get) ?: "path manquant"
        "diff" -> diff(r)
        "history" -> history()
        else -> "opération de modification : passe par l’approbation"
    }

    /** Builds the approval card for a write (nothing is written), or refuses it before anyone is asked. */
    fun preview(r: Request): Preview = when (r.op) {
        "set", "delete" -> {
            val path = r.path ?: return Preview.Refused("path manquant")
            val content = if (r.op == "delete") null else r.content ?: return Preview.Refused("content manquant pour set")
            when (val v = store.check(path, content)) {
                is AtelierSchema.Verdict.Invalid -> Preview.Refused("valeur refusée, rien n’a changé : ${v.message}")
                is AtelierSchema.Verdict.Ok -> {
                    val now = store.read(path)
                    if (now == v.normalized) return Preview.Refused("déjà cette valeur, rien à changer")
                    val diff = TextDiff.unified(now ?: defaults(path).orEmpty(), v.normalized ?: defaults(path).orEmpty(), path)
                    val objections = evaluator?.screen(path, diff).orEmpty()
                    if (objections.isNotEmpty()) Preview.Refused("le critique refuse ce changement, rien n’a changé : ${objections.joinToString(" ; ")}")
                    else Preview.Ready(r.summary?.ifBlank { null } ?: defaultSummary(r.op, path), path, diff)
                }
            }
        }
        "undo" -> {
            val c = r.change?.let(store::change) ?: return Preview.Refused("changement ${r.change ?: "?"} introuvable (voir op=history)")
            if (c.kind == "factory") Preview.Refused("rien à annuler pour la version d’origine")
            else Preview.Ready("Annuler le changement ${c.n} : ${c.summary}", c.path, if (c.path == "*") "" else TextDiff.unified(c.after.orEmpty(), c.before ?: defaults(c.path).orEmpty(), c.path))
        }
        "revert" -> {
            val n = r.change ?: return Preview.Refused("change (numéro de version) manquant")
            if (store.history().none { it.n == n }) Preview.Refused("version $n introuvable (voir op=history)")
            else Preview.Ready("Revenir à la version $n de l’Atelier", "*", "")
        }
        else -> Preview.Refused("opération inconnue ${r.op}")
    }

    /**
     * RRSI's measured verdict on a set / delete of an agent-loop file (null = not measured: no bench, the theme, or
     * another op). Runs the bench when one is wired, so it is called once, before the card.
     */
    suspend fun judge(r: Request): com.jarves.mh.atelier.rrsi.RrsiSelection.Decision? {
        val ev = evaluator ?: return null
        if (r.op != "set" && r.op != "delete") return null
        val path = r.path ?: return null
        val normalized = when (val v = store.check(path, if (r.op == "delete") null else r.content ?: return null)) {
            is AtelierSchema.Verdict.Invalid -> return null
            is AtelierSchema.Verdict.Ok -> v.normalized
        }
        val incumbent = store.files()
        val candidate = incumbent.toMutableMap().also { m -> if (normalized == null) m.remove(path) else m[path] = normalized }
        return ev.judge(path, incumbent, candidate)
    }

    /** Applies a write the person (or the mode) cleared. [author] = "agent:<engine>"; [decision] = [judge]'s verdict. */
    fun write(r: Request, author: String, decision: com.jarves.mh.atelier.rrsi.RrsiSelection.Decision? = null): String {
        if (decision != null && !decision.admissible) {
            evaluator?.record(r.path.orEmpty(), r.summary.orEmpty(), decision, false, if (decision.reason.contains("plancher")) "refused-floor" else "refused-cost")
            return "refusé par la sélection RRSI, l’ancienne valeur est gardée : ${decision.reason}"
        }
        val result = when (r.op) {
            "set" -> store.apply(r.path.orEmpty(), r.content ?: return "content manquant", author, r.summary?.ifBlank { null } ?: defaultSummary("set", r.path.orEmpty()))
            "delete" -> store.apply(r.path.orEmpty(), null, author, r.summary?.ifBlank { null } ?: defaultSummary("delete", r.path.orEmpty()))
            "undo" -> store.undo(r.change ?: return "change manquant", author)
            "revert" -> store.revertTo(r.change ?: return "change manquant", author)
            else -> return "opération inconnue ${r.op}"
        }
        if (result is AtelierStore.Result.Applied) {
            when (r.op) {
                "set", "delete" -> evaluator?.record(result.change.path, result.change.summary, decision, true, if (decision == null) "unmeasured" else "kept", result.change.n)
                "undo" -> r.change?.let { evaluator?.undone(it) }
            }
        }
        return when (result) {
            is AtelierStore.Result.Applied -> "appliqué : changement ${result.change.n} (${result.change.summary}). La personne peut l’annuler d’un geste ; op=undo change=${result.change.n} le défait aussi."
            AtelierStore.Result.Unchanged -> "rien à changer : c’était déjà cette valeur"
            is AtelierStore.Result.Invalid -> "refusé, l’ancienne valeur est gardée : ${result.message}"
        }
    }

    /** The newest change that is neither the factory baseline nor an undo, and not undone yet (for « undo » without a number). */
    fun lastUndoable(): Int? {
        val h = store.history()
        val undone = h.filter { it.kind == "undo" }.mapNotNull { it.target }.toSet()
        return h.firstOrNull { it.kind != "undo" && it.kind != "factory" && it.n !in undone }?.n
    }

    private fun defaultSummary(op: String, path: String): String = when {
        op == "delete" -> "Remettre $path d’origine"
        path == AtelierInvariants.THEME -> "Modifier le thème"
        path == AtelierInvariants.LOOP -> "Modifier les réglages de la boucle d’agent"
        else -> "Modifier le prompt ${path.removePrefix("prompts/").removeSuffix(".md")}"
    }

    private fun list(): String = buildString {
        val files = store.files()
        append("Fichiers de l’Atelier (version ").append(store.state.value.current).append(") :\n")
        fun line(p: String, what: String) = append("- ").append(p).append(if (p in files) " (modifié)" else " (d’origine)").append(" — ").append(what).append('\n')
        line(AtelierInvariants.THEME, "thème, appliqué tout de suite")
        line(AtelierInvariants.LOOP, "boucle d’agent, lue au prochain lancement d’agent")
        promptIds.forEach { line("prompts/$it.md", "prompt système du profil $it") }
        append("Règles, vaccins, skills et outils : le harnais d’auto-amélioration (dossier harness/ de Outlaw Studio, ")
        append("chaque proposition est testée sur le banc puis validée par la personne).\n")
        append("theme.json : {\"schema\":1, \"colors\":{\"dark\":{rôle:\"#RRGGBB\"},\"light\":{…}}, \"typography\":{\"scale\":0.85–1.4,")
        append("\"family\":\"inter|system|serif|mono\"}, \"shape\":{\"radiusScale\":0–2}, \"spacing\":{\"density\":\"compact|standard|comfortable\"}, ")
        append("\"layout\":{\"tabBarLabels\":bool}}. Rôles : ").append(DesignTokensSchema.COLOR_ROLES.joinToString()).append(".\n")
        append("loop.json : {\"schema\":1, \"maxSteps\":1–200, \"maxToolCallsPerStep\":1–16, \"maxRunMinutes\":1–120, ")
        append("\"maxToolOutputChars\":2000–64000, \"retries\":0–8, \"tools\":{\"deny\":[…],\"ask\":[…]}}.")
    }

    private fun get(path: String): String {
        if (!AtelierInvariants.isSurface(path)) return AtelierInvariants.check(path, null) ?: "hors de l’Atelier : $path"
        val live = store.read(path)
        return if (live != null) "$path (modifié) :\n$live" else "$path (d’origine) :\n${defaults(path) ?: "(n’existe pas encore)"}"
    }

    private fun diff(r: Request): String {
        val path = r.path ?: return "path manquant"
        val content = r.content ?: return "content manquant"
        return when (val v = store.check(path, content)) {
            is AtelierSchema.Verdict.Invalid -> "invalide, ne serait pas appliqué : ${v.message}"
            is AtelierSchema.Verdict.Ok -> TextDiff.unified(store.read(path) ?: defaults(path).orEmpty(), v.normalized.orEmpty(), path).ifEmpty { "aucune différence" }
        }
    }

    private fun history(): String = buildString {
        append("Historique (récent d’abord) :\n")
        store.history().take(30).forEach { c ->
            append("- ").append(c.n).append(" · ").append(c.kind).append(" · ").append(c.path).append(" · ").append(c.author).append(" · ").append(c.summary).append('\n')
        }
        evaluator?.let { append('\n').append(it.history.render()) }
    }.trimEnd()
}

/** A small line diff (LCS) for the approval card and `op=diff`; enough for config files of a few hundred lines. */
object TextDiff {
    private const val MAX_LINES = 600

    fun unified(before: String, after: String, path: String): String {
        if (before == after) return ""
        val a = before.lines().take(MAX_LINES)
        val b = after.lines().take(MAX_LINES)
        val n = a.size
        val m = b.size
        val lcs = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
            lcs[i][j] = if (a[i] == b[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        }
        val out = StringBuilder("--- a/").append(path).append("\n+++ b/").append(path).append('\n')
        var i = 0
        var j = 0
        while (i < n || j < m) {
            when {
                i < n && j < m && a[i] == b[j] -> { out.append(' ').append(a[i]).append('\n'); i++; j++ }
                j < m && (i >= n || lcs[i][j + 1] >= lcs[i + 1][j]) -> { out.append('+').append(b[j]).append('\n'); j++ }
                else -> { out.append('-').append(a[i]).append('\n'); i++ }
            }
        }
        return out.toString().trimEnd()
    }
}
