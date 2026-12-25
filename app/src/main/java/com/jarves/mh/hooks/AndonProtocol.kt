package com.jarves.mh.hooks

import org.json.JSONArray
import org.json.JSONObject

/**
 * ADR 0013 #3 + ADR 0007 §8 — andon « Je ne suis pas sûr ».
 *
 * `outlaw-ask "question" [option…]` (asset `outlaw/outlaw-ask.sh`, installed in the guest at [GUEST_SCRIPT]) writes
 * `requests/<slug>__q<id>.json` = `{"type":"question","question":…,"options":[…]}` through the SAME approval
 * file protocol and polls `replies/` for `{"answer":"…"}` for at most [ApprovalProtocol.WAIT_SECONDS]; it prints the
 * answer on stdout and exits 0. No answer in time → it prints [TIMEOUT_TEXT] and exits 0. A question never carries
 * allow semantics: its reply has no `decision` field.
 */
object AndonProtocol {
    const val TYPE = "question"
    const val GUEST_SCRIPT = "/usr/local/bin/outlaw-ask"
    const val ASSET = "outlaw/outlaw-ask.sh"
    const val MAX_QUESTION_CHARS = 600
    const val MAX_OPTIONS = 4
    /** 0.2.5 (CopilotKit / AG-UI human in the loop): a plan proposed as steps, the person ticks the ones to run. */
    const val MAX_STEPS = 8
    const val MAX_ANSWER_CHARS = 2000

    /** Printed by the script at 600 s without an answer (ADR 0007 §8), verbatim. */
    const val TIMEOUT_TEXT = "pas de réponse — choisis l'option la plus prudente et dis-le dans ton résumé"

    /** The rules line every agent gets (ADR 0014 rules pack carries it; lane I owns that file). */
    const val RULE_TEXT = "Si un choix est irréversible ou ambigu, ne devine pas : lance `outlaw-ask \"ta question\" [option…]` " +
        "et suis la réponse imprimée. Mets `*` devant l’option que tu recommandes."

    data class Question(
        val id: String,
        val slug: String,
        val question: String,
        val options: List<String>,
        val createdAt: Long,
        /** 0.2.1 (Antigravity: the recommended answer first): the option the agent marked `*option`, now [options]' first. */
        val recommended: String? = null,
        /** 0.2.5: `"multiple": true` = the options are plan steps, ticked (several) rather than picked (one). */
        val multiple: Boolean = false,
    )

    /**
     * 0.2.1: the agent marks its recommended option with a leading `*` (or « (recommandé) » / « (recommended) » at the
     * end); the mark is removed and that option goes first. Only the first marked option counts.
     */
    fun recommendedFirst(raw: List<String>): Pair<List<String>, String?> {
        val marks = listOf("(recommandé)", "(recommandée)", "(recommended)")
        var rec: String? = null
        val clean = raw.map { o ->
            val t = o.trim()
            val stripped = when {
                t.startsWith("*") -> t.removePrefix("*").trim()
                marks.any { t.endsWith(it, ignoreCase = true) } -> t.dropLast(marks.first { t.endsWith(it, ignoreCase = true) }.length).trim()
                else -> null
            }
            if (stripped != null && stripped.isNotEmpty() && rec == null) rec = stripped
            stripped?.takeIf { it.isNotEmpty() } ?: t
        }.filter { it.isNotEmpty() }.distinct()
        return if (rec == null) clean to null else (listOf(rec!!) + clean.filter { it != rec }) to rec
    }

    fun isQuestion(body: String): Boolean = runCatching { JSONObject(body).optString("type") == TYPE }.getOrDefault(false)

    fun parse(fileName: String, body: String, createdAt: Long): Question? {
        if (!fileName.endsWith(".json")) return null
        val id = fileName.removeSuffix(".json")
        val slug = id.substringBefore(ApprovalProtocol.SEP, "").ifEmpty { return null }
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (o.optString("type") != TYPE) return null
        val q = o.optString("question").trim().take(MAX_QUESTION_CHARS).ifEmpty { return null }
        val opts = o.optJSONArray("options") ?: JSONArray()
        val raw = (0 until opts.length()).map { opts.optString(it).trim() }.filter { it.isNotEmpty() }
        if (o.optBoolean("multiple", false)) {
            val steps = raw.distinct().take(MAX_STEPS)
            if (steps.isNotEmpty()) return Question(id, slug, q, steps, createdAt, null, multiple = true)
        }
        val (options, recommended) = recommendedFirst(raw)
        return Question(id, slug, q, options.take(MAX_OPTIONS), createdAt, recommended)
    }

    /**
     * 0.2.5: what the agent reads back from a steps question — the ticked steps in plan order with their numbers, then
     * the skipped ones (none skipped = no « skipped » part).
     */
    fun stepsAnswer(chosen: List<String>, all: List<String>): String {
        val numbered = all.mapIndexed { i, s -> "${i + 1}. $s" }
        val picked = all.indices.filter { all[it] in chosen }.map { numbered[it] }
        val skipped = all.indices.filter { all[it] !in chosen }.map { numbered[it] }
        val head = "chosen steps: " + picked.joinToString(" | ")
        return if (skipped.isEmpty()) head else head + " — skipped: " + skipped.joinToString(" | ")
    }

    /** The reply the script prints: the answer only, single line kept as typed (newlines kept, trimmed, capped). */
    fun answerJson(answer: String): String = JSONObject().put("answer", answer.trim().take(MAX_ANSWER_CHARS)).toString() + "\n"
}
