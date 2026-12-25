package com.jarves.mh.outlaw.provider

/** Model tier inside one vendor: the cheap/fast one, the everyday one, the strongest one. */
enum class ModelTier { CHEAP, DEFAULT, STRONG }

/**
 * One-tap profiles « Éco », « Normal », « Max » (HA 55): model tier + thinking + quota pilot. A preset never changes
 * the approval mode (Demander / Auto / Plan stays the person's own choice: the 0.5 safety rule).
 */
data class Preset(
    val id: String,
    val labelFr: String,
    val labelEn: String,
    val tier: ModelTier,
    val thinking: ThinkingOverride,
    val quotaPilot: Boolean,
    val descriptionFr: String,
)

object Presets {
    val ECO = Preset("eco", "Éco", "Eco", ModelTier.CHEAP, ThinkingOverride.OFF, quotaPilot = true, descriptionFr = "Modèle rapide, sans réflexion : le moins de data et de quota.")
    val NORMAL = Preset("normal", "Normal", "Normal", ModelTier.DEFAULT, ThinkingOverride.AUTO, quotaPilot = false, descriptionFr = "Le bon modèle, réflexion réglée selon la tâche.")
    val MAX = Preset("max", "Max", "Max", ModelTier.STRONG, ThinkingOverride.HIGH, quotaPilot = false, descriptionFr = "Le modèle le plus fort, réflexion maximale.")
    val ALL = listOf(ECO, NORMAL, MAX)

    fun byId(id: String?): Preset = ALL.firstOrNull { it.id == id } ?: NORMAL

    /**
     * Preference patterns per vendor and tier, matched against the ids the key's model list returned (so a new model
     * id does not need an app update). Each pattern is a regex for the family with a version wildcard
     * (LT-4: « gemini-3-flash » never matched « gemini-3.8-flash », so Éco/Max silently kept the chosen model). An id
     * must match the WHOLE pattern, followed only by variant suffixes (-preview, -exp…, -latest, numbers/dates): so a
     * flash pattern never picks flash-lite, flash-image or a -tts model, and « gpt-5 » never picks gpt-5-mini. First
     * pattern with a match wins; inside one pattern the highest version wins, then a non-preview, then the greatest id.
     * An unknown codename with no family word is never guessed.
     */
    private val PATTERNS: Map<ProviderId, Map<ModelTier, List<String>>> = mapOf(
        ProviderId.GEMINI to mapOf(
            ModelTier.CHEAP to listOf("gemini-$V-flash-lite", "gemini-$V-flash"),
            ModelTier.DEFAULT to listOf("gemini-$V-flash", "gemini-$V-pro"),
            ModelTier.STRONG to listOf("gemini-$V-pro", "gemini-$V-flash"),
        ),
        ProviderId.DEEPSEEK to mapOf(
            ModelTier.CHEAP to listOf("deepseek-chat"),
            ModelTier.DEFAULT to listOf("deepseek-chat"),
            ModelTier.STRONG to listOf("deepseek-reasoner", "deepseek-chat"),
        ),
        ProviderId.ANTHROPIC to mapOf(
            ModelTier.CHEAP to listOf("claude-haiku", "claude-3-5-haiku"),
            ModelTier.DEFAULT to listOf("claude-sonnet"),
            ModelTier.STRONG to listOf("claude-opus", "claude-sonnet"),
        ),
        ProviderId.OPENAI to mapOf(
            ModelTier.CHEAP to listOf("gpt-$V-mini", "gpt-$V-codex-mini", "gpt-$V-nano"),
            ModelTier.DEFAULT to listOf("gpt-$V-codex", "gpt-$V"),
            ModelTier.STRONG to listOf("gpt-$V-codex", "gpt-$V-pro", "gpt-$V"),
        ),
    )

    /** F8: true when the vendor's levels are known by family (so Éco / Max can pick inside its list). */
    fun hasFamilies(provider: ProviderId): Boolean = PATTERNS.containsKey(provider)

    fun choose(provider: ProviderId, tier: ModelTier, available: List<String>): String? {
        val patterns = PATTERNS[provider]?.get(tier) ?: return available.firstOrNull()
        for (p in patterns) {
            val family = Regex("(?:$p)$VARIANT", RegexOption.IGNORE_CASE)
            val hits = available.filter { family.matches(it) }
            if (hits.isNotEmpty()) {
                return hits.sortedWith(
                    Comparator<String> { a, b -> compareVersions(versionOf(b), versionOf(a)) }
                        .thenBy { isPreview(it) }
                        .thenByDescending { it },
                ).first()
            }
        }
        return null
    }

    /** Version wildcard inside a family pattern: « 3 », « 2.5 », « 3.8 ». */
    private const val V = "\\d+(?:\\.\\d+)*"

    /** Suffixes a family id may carry without becoming another model: previews, experiments, aliases, numbers, dates. */
    private const val VARIANT = "(?:-(?:preview|exp[a-z0-9]*|latest|\\d[a-z0-9.]*))*"

    private fun isPreview(id: String): Boolean = id.contains("preview") || id.contains("exp")

    /**
     * The id's version numbers in order (« gemini-3.8-flash » → 3, 8; « claude-opus-4-1-20250805 » → 4, 1), read up to
     * a preview/exp marker or a date (a 20xx year or a run of 6+ digits), so a date never outranks a version.
     */
    private fun versionOf(id: String): List<Int> {
        val out = ArrayList<Int>()
        for (token in id.lowercase().split('-', '.')) {
            if (token == "preview" || token.startsWith("exp")) break
            if (token.isEmpty() || !token.all { it.isDigit() }) continue
            if (token.length >= 6 || (token.length == 4 && token.startsWith("20"))) break
            out += token.toIntOrNull() ?: break
        }
        return out
    }

    private fun compareVersions(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val c = a[i].compareTo(b[i])
            if (c != 0) return c
        }
        return a.size.compareTo(b.size)
    }

    /** Router options for a preset over the configured keys' model lists. */
    fun routerOptions(preset: Preset, chain: List<ProviderConfig>, available: Map<ProviderConfig, List<String>>): RouterOptions {
        require(chain.isNotEmpty())
        fun at(tier: ModelTier): ProviderConfig? {
            val head = chain.first()
            return choose(head.id, tier, available[head].orEmpty())?.let { head.copy(model = it) }
        }
        val first = if (preset.tier == ModelTier.DEFAULT) chain.first() else at(preset.tier) ?: chain.first()
        return RouterOptions(
            chain = listOf(first) + chain.drop(1),
            quotaPilot = preset.quotaPilot,
            cheap = at(ModelTier.CHEAP),
            strong = at(ModelTier.STRONG),
            thinking = preset.thinking,
        )
    }
}
