package com.jarves.mh.outlaw.brain

import org.json.JSONArray
import org.json.JSONObject

/** v25: one worked example of a trade (an « exemplaire »): the task, the expert's approach, the solution, the traps avoided. */
data class ExpertExample(val title: String, val task: String, val approach: String, val solution: String, val traps: String)

/**
 * v25 « cerveaux d’experts » (Guest's levers, in his order: the per-expert exam first, then worked examples, then a
 * same-trade reviewer): what a trade's brief carries once its exam chose the expert layout — 3 worked examples (the one
 * nearest the request goes in) and the same-trade reviewer's checklist (written last, right before the task). Shipped as
 * brain/expert.json (scripts/build_brain_expert.py), only for the trades whose held-out exam gained with it.
 */
data class ExpertKit(val slug: String, val layout: String, val examples: List<ExpertExample>, val checklist: List<Pair<String, String>>) {
    /** The example nearest [request] (BM25 over its title and task), else the first; null when the kit has none. */
    fun example(request: String): ExpertExample? {
        if (examples.isEmpty()) return null
        val asCases = examples.mapIndexed { i, e -> BrainCase(i.toString(), e.title + " " + e.task, "", "", "") }
        return CaseSearch.rank(request, asCases, 1).firstOrNull()?.let { examples[it.id.toInt()] } ?: examples.first()
    }
}

object ExpertKits {
    const val ASSET = "brain/expert.json"
    /** The only layout the app knows besides the classic block. */
    const val LAYOUT_EXPERT = "v8"

    /** The kits in [json]; a malformed kit or item is skipped, an unknown layout is no kit; never throws. */
    fun parse(json: String): Map<String, ExpertKit> = runCatching {
        val packs = JSONObject(json).optJSONObject("packs") ?: return emptyMap()
        packs.keys().asSequence().mapNotNull { slug ->
            runCatching {
                val p = packs.getJSONObject(slug)
                val layout = p.optString("layout").takeIf { it == LAYOUT_EXPERT } ?: return@runCatching null
                val ex = p.optJSONArray("exemplaires").objects {
                    ExpertExample(it.optString("titre").trim().also { t -> require(t.isNotEmpty()) }, it.optString("tache"), it.optString("demarche"), it.optString("solution"), it.optString("pieges"))
                }
                val ck = p.optJSONArray("checklist").objects { it.optString("titre").trim().also { t -> require(t.isNotEmpty()) } to it.optString("texte").trim() }
                ExpertKit(slug, layout, ex, ck).takeIf { ex.isNotEmpty() || ck.isNotEmpty() }
            }.getOrNull()?.let { slug to it }
        }.toMap()
    }.getOrDefault(emptyMap())

    private inline fun <T> JSONArray?.objects(f: (JSONObject) -> T): List<T> {
        if (this == null) return emptyList()
        val out = ArrayList<T>(length())
        for (i in 0 until length()) { val o = optJSONObject(i) ?: continue; runCatching { f(o) }.getOrNull()?.let(out::add) }
        return out
    }

    @Volatile private var cached: Map<String, ExpertKit>? = null

    /** The shipped kits, read once (an unreadable asset is « no kit »: every trade keeps the classic block). */
    fun load(context: android.content.Context): Map<String, ExpertKit> =
        cached ?: runCatching { context.assets.open(ASSET).use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            ?.let(::parse).orEmpty().also { if (it.isNotEmpty()) cached = it }
}
