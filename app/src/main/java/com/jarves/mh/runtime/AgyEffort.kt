package com.jarves.mh.runtime

/**
 * One source of truth for agy's reasoning effort (critique M1): the effort a run uses, the value
 * passed as `--effort`, and (through the UI's label table) the label the person sees are all
 * derived here, so the pill can never show an effort that is not sent.
 *
 * agy 1.3.4 `--help`: `--effort low|medium|high|xhigh|max`. `agy models` ids may carry their own
 * effort as a suffix (`gemini-3.6-flash-high`); such an id owns its effort and gets no `--effort`
 * (a second, different value makes agy reject the selection as conflicting). An id listed without
 * a suffix has no effort ladder and gets no `--effort` either ([takesFlag]).
 */
object AgyEffort {
    /** Values agy's `--effort` flag accepts. */
    val FLAG_VALUES = listOf("low", "medium", "high", "xhigh", "max")

    /** Suffixes a model id may carry (agy lists some `-minimal` variants too). */
    val MODEL_SUFFIXES = listOf("minimal") + FLAG_VALUES

    /** The effort suffix of a model id, or null when the id carries none. */
    fun suffixOf(model: String): String? {
        val parts = model.trim().split('-').filter(String::isNotEmpty)
        if (parts.size < 2) return null
        return parts.last().lowercase().takeIf { it in MODEL_SUFFIXES }
    }

    /**
     * The ONE "has an effort ladder" rule (R3-M1), shared by the command line, the composer pill,
     * the model sheet and the Agent screen. Only agy's default model (blank id) takes `--effort`:
     * an id with a suffix owns its effort (its siblings are the ladder), and an id without one
     * (`claude-sonnet-5-5`) has no ladder in `agy models`, so no effort is sent or shown for it.
     */
    fun takesFlag(model: String): Boolean = model.isBlank()

    /** The effort a run really uses: the model's own suffix, else the chosen value when the model takes `--effort`, else null (agy's default). */
    fun effective(model: String, chosen: String): String? =
        suffixOf(model) ?: flagValue(model, chosen)

    /** The `--effort` value to pass, or null when the model owns its effort, has no ladder, or nothing valid was chosen. */
    fun flagValue(model: String, chosen: String): String? =
        chosen.takeIf { takesFlag(model) && it in FLAG_VALUES }

    /**
     * FL5 (phone: `agy models` lists `claude-sonnet-5-5-low|medium|high`, maybe the bare id too):
     * the id to run for [effort] in [model]'s family. A suffixed id swaps its suffix; a bare id with
     * suffixed siblings in [available] takes the sibling (before, a chip tapped on the bare id did
     * nothing). With no list yet, only a suffixed id can be swapped. Null = no such variant.
     */
    fun variantFor(model: String, effort: String, available: List<String>): String? {
        val id = model.trim()
        if (id.isEmpty() || effort !in MODEL_SUFFIXES) return null
        val suffix = suffixOf(id)
        val base = if (suffix != null) id.removeSuffix("-$suffix") else id
        val candidate = "$base-$effort"
        return when {
            available.isEmpty() -> candidate.takeIf { suffix != null }
            candidate in available -> candidate
            else -> null
        }
    }

    /** FL5: [model]'s family member in [available] for [effort], else its "medium", else its first; null when none is listed. */
    fun familyVariant(model: String, effort: String, available: List<String>): String? {
        val id = model.trim()
        if (id.isEmpty()) return null
        val base = suffixOf(id)?.let { id.removeSuffix("-$it") } ?: id
        val family = available.filter { it == base || (it.startsWith("$base-") && suffixOf(it) != null && it.removeSuffix("-${suffixOf(it)}") == base) }
        return family.firstOrNull { suffixOf(it) == effort } ?: family.firstOrNull { suffixOf(it) == "medium" } ?: family.firstOrNull()
    }

    /**
     * FL5: the cheapest model `agy models` lists, for the one-line account check after a sign-in:
     * a flash/lite id first, at its lowest effort suffix; null when nothing is listed.
     */
    fun cheapestModel(available: List<String>): String? {
        if (available.isEmpty()) return null
        fun rank(id: String) = suffixOf(id)?.let { RANK.indexOf(it) } ?: 2
        val light = available.filter { id -> listOf("flash", "lite", "mini", "haiku").any { it in id.lowercase() } }
        return (light.ifEmpty { available }).minWith(compareBy<String> { rank(it) }.thenBy { available.indexOf(it) })
    }

    private val RANK = listOf("minimal", "low", "medium", "high", "xhigh", "max")

    /**
     * The model and `--effort` choice for a side call (summary, reviewer, title: N-M5): the chat's
     * effort, capped at [cap]. A model id that owns its effort (`…-high`) is swapped for a sibling id
     * at or under the cap when agy listed one; otherwise it is kept as is (agy has no other way).
     * Returns the model and the chosen effort to hand to [flagValue].
     */
    fun sideCall(model: String, chosen: String, cap: String, available: List<String>): Pair<String, String> {
        val capRank = RANK.indexOf(cap).takeIf { it >= 0 } ?: RANK.indexOf("medium")
        val suffix = suffixOf(model)
        if (suffix != null) {
            if (RANK.indexOf(suffix) <= capRank) return model to cap
            val base = model.trim().removeSuffix("-$suffix")
            val sibling = available
                .filter { it.startsWith("$base-") && suffixOf(it)?.let { s -> RANK.indexOf(s) in 0..capRank } == true }
                .maxByOrNull { RANK.indexOf(suffixOf(it)!!) }
            return (sibling ?: model) to cap
        }
        val chosenRank = RANK.indexOf(chosen)
        val effort = if (chosen in FLAG_VALUES && chosenRank <= capRank) chosen else RANK[capRank]
        return model to effort
    }
}
