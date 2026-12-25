package com.jarves.mh.outlaw.brain

import org.json.JSONArray
import org.json.JSONObject

/**
 * v25 « vrais cerveaux » (a): one memory of an expert's invented working life, told in the first person — when, where,
 * what happened, and what it took from it ([lecon]), with the exception where that lesson does not hold ([sauf]).
 * Invented (`fictif`, origine « vie_inventee »), built on real cases; shown in the agent's Mémoire only. The exam A/B
 * (2 packs, N = 2) showed no gain when they were added to the brief, so they never are.
 */
data class Souvenir(
    val id: String,
    val type: String,
    val quand: String,
    val ou: String,
    val titre: String,
    val recit: String,
    val lecon: String,
    val sauf: String,
    val importance: Int,
) {
    companion object {
        const val TYPE_ERREUR = "erreur"
        const val TYPE_REUSSITE = "reussite"
        const val TYPE_PERSONNE = "personne"
        const val RECIT_MAX = 480
        const val LECON_MAX = 190
        const val SAUF_MAX = 140
    }
}

object Souvenirs {
    const val ASSET = "brain/souvenirs.json"
    private val TYPES = setOf("souvenir", Souvenir.TYPE_ERREUR, Souvenir.TYPE_REUSSITE, Souvenir.TYPE_PERSONNE)

    /** slug → its souvenirs, in the pack's order. Only an invented life (`fictif: true`) is read; a bad item is skipped. */
    fun parse(json: String): Map<String, List<Souvenir>> = runCatching {
        val packs = JSONObject(json).optJSONArray("packs") ?: return emptyMap()
        (0 until packs.length()).mapNotNull { i ->
            runCatching {
                val p = packs.getJSONObject(i)
                if (!p.optBoolean("fictif", false)) return@runCatching null
                val slug = p.getString("slug")
                val items = p.optJSONArray("souvenirs").objects { s ->
                    Souvenir(
                        id = s.getString("id"),
                        type = s.optString("type").takeIf { it in TYPES } ?: "souvenir",
                        quand = s.optString("quand").trim(), ou = s.optString("ou").trim(),
                        titre = s.need("titre"), recit = s.need("recit").let { BrainBrief.takeWhole(it, Souvenir.RECIT_MAX) },
                        lecon = s.need("lecon").let { BrainBrief.takeWhole(it, Souvenir.LECON_MAX) }, sauf = s.optString("sauf").trim().let { BrainBrief.takeWhole(it, Souvenir.SAUF_MAX) },
                        importance = s.optInt("importance", 2).coerceIn(1, 3),
                    )
                }.distinctBy { it.id }
                slug to items
            }.getOrNull()
        }.toMap()
    }.getOrDefault(emptyMap())

    private inline fun <T> JSONArray?.objects(f: (JSONObject) -> T): List<T> {
        if (this == null) return emptyList()
        val out = ArrayList<T>(length())
        for (i in 0 until length()) { val o = optJSONObject(i) ?: continue; runCatching { f(o) }.getOrNull()?.let(out::add) }
        return out
    }

    private fun JSONObject.need(key: String): String = optString(key).trim().also { require(it.isNotEmpty()) { key } }

    @Volatile private var cached: Map<String, List<Souvenir>>? = null

    fun load(context: android.content.Context): Map<String, List<Souvenir>> =
        cached ?: runCatching { context.assets.open(ASSET).use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            ?.let(::parse).orEmpty().also { if (it.isNotEmpty()) cached = it }

    /** The key a hidden souvenir is remembered by ([LessonStore.hideSouvenir]). */
    fun key(slug: String, s: Souvenir) = "$slug/${s.id}"
}
