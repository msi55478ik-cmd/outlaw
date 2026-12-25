package com.jarves.mh.outlaw.provider

/**
 * F8 (beta 4): « Éco / Normal / Max » for the native Outlaw engine, made real. [OutlawKeySource][com.jarves.mh.outlaw.agent.OutlawKeySource]
 * hands this the working keys it would use (best status class only: an unreachable key never serves Max while a working
 * one exists) with each key's model list, and this picks the key and model a run takes:
 *  - [ModelTier.DEFAULT] (Normal): the first key and its everyday model, exactly as before F8;
 *  - [ModelTier.CHEAP] (Éco): each key's cheap model, and the one with the lowest list price wins;
 *  - [ModelTier.STRONG] (Max): each key's strong model, and the one with the highest list price wins (price is the only
 *    strength measure the app has offline; [CostTable] holds the vendors' public prices).
 * A key whose vendor has no model of that level keeps its everyday model; a list that could not be read keeps the
 * vendor's default id. A model with no known price only wins when no candidate has one. Inside a tie the key ranking wins.
 */
object OutlawTierRouting {
    data class Candidate(val key: ProviderKey, val models: List<String>?)
    data class Pick(val key: ProviderKey, val model: String)

    /** Antigravity's shared Gemini key has no model list here: generally available ids every Gemini key serves. */
    val SHARED_GEMINI_MODELS: Map<ModelTier, String> = mapOf(
        ModelTier.CHEAP to "gemini-2.5-flash-lite",
        ModelTier.DEFAULT to "gemini-2.5-flash",
        ModelTier.STRONG to "gemini-2.5-pro",
    )

    private val prices = CostTable()

    /** The model [key] serves at [tier] from its list [ids]; [fallback] when the list was not read or offers nothing. */
    fun modelFor(key: ProviderKey, tier: ModelTier, ids: List<String>?, fallback: String): String {
        if (ids == null) return fallback
        if (tier != ModelTier.DEFAULT && Presets.hasFamilies(key.provider)) {
            Presets.choose(key.provider, tier, ids)?.let { return it }
        }
        return Presets.choose(key.provider, ModelTier.DEFAULT, ids) ?: fallback
    }

    fun pick(tier: ModelTier, candidates: List<Candidate>, fallback: (ProviderId) -> String): Pick? {
        if (candidates.isEmpty()) return null
        val picks = candidates.map { c -> Pick(c.key, modelFor(c.key, tier, c.models, fallback(c.key.provider))) }
        if (tier == ModelTier.DEFAULT || picks.size == 1) return picks.first()
        val priced = picks.mapNotNull { p -> prices.priceFor(p.model)?.let { p to it.inputPerMTok + it.outputPerMTok } }
        if (priced.isEmpty()) return picks.first()
        // minBy / maxBy keep the first of equals, so the key ranking breaks ties.
        return if (tier == ModelTier.CHEAP) priced.minBy { it.second }.first else priced.maxBy { it.second }.first
    }

    /** The picker's live value: « Max · claude-opus-4-1 », or the level alone before any run took a model. */
    fun value(label: String, model: String?): String = if (model.isNullOrBlank()) label else "$label · $model"
}
