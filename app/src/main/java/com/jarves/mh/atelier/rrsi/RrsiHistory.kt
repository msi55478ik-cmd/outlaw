// Ported from RRSI (Regularized Recursive Self-Improvement of Agent Harnesses), https://github.com/google-research/rrsi
// at be50316e, Copyright 2026 The rrsi Authors / Google LLC, Apache License 2.0 (see THIRD_PARTY_NOTICES). Modified:
// translated from Python to Kotlin and adapted to Outlaw's Atelier (one file per edit, French reasons, no LLM critic).

package com.jarves.mh.atelier.rrsi

import java.io.File
import org.json.JSONObject

/**
 * The edit history L_t (rrsi/history.py), one JSON line per edit of the agent loop made through the Atelier:
 * (t, component, hypothesis, file, ΔS, ΔC, accepted, outcome). From it, as in the paper:
 *   T_t = tried components;  g_t(l) = max ΔS of l over the last [RrsiConfig.nPrune] rounds (−∞ when none);
 *   U_t = K \ T_t (untried);  σ_t = stall flag;  B_t = { l ∈ T_t : g_t(l) ≤ 0 } (prune set).
 * The proposer (the agent) reads [render] through `outlaw_config op=history`, so a falsified hypothesis — a change
 * measured below the noise, refused or undone by the person — is not redrawn. Pure apart from the file; synchronized.
 */
class RrsiHistory(private val file: File, private val cfg: RrsiConfig = RrsiConfig(), private val clock: () -> Long = System::currentTimeMillis) {
    data class Edit(
        val t: Int,
        val atMillis: Long,
        val component: String,
        val hypothesis: String,
        val path: String,
        val deltaS: Double?,
        val deltaC: Double?,
        /** a = 1 only for an edit that became the live harness. */
        val accepted: Boolean,
        /** kept | refused-critic | refused-floor | refused-cost | declined | undone | unmeasured */
        val outcome: String,
        val change: Int? = null,
    )

    private val lock = Any()

    fun all(): List<Edit> = synchronized(lock) { load() }

    fun append(component: String, hypothesis: String, path: String, deltaS: Double?, deltaC: Double?, accepted: Boolean, outcome: String, change: Int? = null): Edit = synchronized(lock) {
        val t = (load().maxOfOrNull { it.t } ?: -1) + 1
        val e = Edit(t, clock(), component, hypothesis.replace('\n', ' ').take(200), path, deltaS, deltaC, accepted, outcome, change)
        file.parentFile?.mkdirs()
        file.appendText(toJson(e).toString() + "\n")
        e
    }

    /** Marks the kept edit that produced Atelier change [change] as undone by the person (a falsified hypothesis). */
    fun markUndone(change: Int) = synchronized(lock) {
        val edits = load()
        val e = edits.lastOrNull { it.change == change && it.accepted } ?: return@synchronized
        append(e.component, "annulé par la personne : ${e.hypothesis}", e.path, null, null, accepted = false, outcome = "undone", change = change)
    }

    fun tried(): Set<String> = all().map { it.component }.toSet()

    fun untried(): List<String> = tried().let { t -> RrsiComponents.K.filter { it !in t } }

    /** g_t(l) over the last nPrune rounds; −∞ when nothing measured. */
    fun yieldOf(component: String): Double {
        val edits = all()
        val now = edits.maxOfOrNull { it.t } ?: return Double.NEGATIVE_INFINITY
        return edits.filter { it.component == component && now - it.t <= cfg.nPrune && it.deltaS != null }.maxOfOrNull { it.deltaS!! } ?: Double.NEGATIVE_INFINITY
    }

    /** B_t: tried components whose recent measured yield is ≤ 0 (−∞ = never helped), plus any with only undone edits. */
    fun pruneSet(): List<String> = tried().filter { l ->
        val g = yieldOf(l)
        val edits = all().filter { it.component == l }
        (g <= 0.0 && edits.any { it.deltaS != null }) || (edits.isNotEmpty() && edits.all { it.outcome == "undone" || !it.accepted })
    }.sorted()

    /** σ_t: the last [window] measured incumbent moves add up to no more than delta. */
    fun stalled(window: Int = 3): Boolean {
        val kept = all().filter { it.accepted && it.deltaS != null }.takeLast(window)
        return kept.size == window && kept.sumOf { it.deltaS!! } <= cfg.delta
    }

    /** What the agent reads before proposing (proposal-side regularisation). */
    fun render(maxEdits: Int = 15): String = buildString {
        val edits = all()
        if (edits.isEmpty()) { append("Historique RRSI : aucune modification de la boucle d’agent encore."); return@buildString }
        append("Historique RRSI des modifications de la boucle d’agent (récent d’abord) :\n")
        edits.takeLast(maxEdits).asReversed().forEach { e ->
            append("- t").append(e.t).append(" · ").append(e.component).append(" · ").append(e.path).append(" · ").append(e.outcome)
            e.deltaS?.let { append(" · ΔS ").append("%+.3f".format(java.util.Locale.ROOT, it)) }
            e.deltaC?.let { append(" · ΔC ").append("%+.1f%%".format(java.util.Locale.ROOT, it * 100)) }
            append(" · ").append(e.hypothesis).append('\n')
        }
        val prune = pruneSet()
        if (prune.isNotEmpty()) append("À élaguer (n’aident plus) : ").append(prune.joinToString()).append('\n')
        val u = untried().filter { it == "config" || it == "prompt" || it == "skill" }
        if (u.isNotEmpty()) append("Jamais essayés via l’Atelier : ").append(u.joinToString()).append('\n')
        if (stalled()) append("Recherche au point mort : essaie un autre composant que les derniers.\n")
        append("Ne repropose pas une hypothèse refusée, sous le bruit ou annulée.")
    }.trimEnd()

    private fun load(): List<Edit> {
        if (!file.isFile) return emptyList()
        return file.readLines().mapNotNull { l ->
            val o = runCatching { JSONObject(l) }.getOrNull() ?: return@mapNotNull null
            fun d(k: String) = if (o.has(k) && !o.isNull(k)) o.optDouble(k) else null
            Edit(
                o.optInt("t"), o.optLong("at"), o.optString("component"), o.optString("hypothesis"), o.optString("path"),
                d("dS"), d("dC"), o.optBoolean("a"), o.optString("outcome"), if (o.has("change") && !o.isNull("change")) o.optInt("change") else null,
            )
        }
    }

    private fun toJson(e: Edit): JSONObject = JSONObject().put("t", e.t).put("at", e.atMillis).put("component", e.component)
        .put("hypothesis", e.hypothesis).put("path", e.path).put("dS", e.deltaS ?: JSONObject.NULL).put("dC", e.deltaC ?: JSONObject.NULL)
        .put("a", e.accepted).put("outcome", e.outcome).put("change", e.change ?: JSONObject.NULL)
}
