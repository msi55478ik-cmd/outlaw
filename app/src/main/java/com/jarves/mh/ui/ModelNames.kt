package com.jarves.mh.ui

/**
 * Human names for agy model ids (`gemini-3.6-flash-high`, `claude-sonnet-4-6`,
 * `claude-opus-4-6-thinking`, `gpt-oss-120b-medium`). Effort suffixes are split off so the
 * model sheet can group variants of one model and show effort as its own control.
 */
internal data class ModelName(val id: String, val family: String, val label: String, val effort: String?)

/**
 * The label for an agy effort value, or null for anything unknown (never a made-up "Max").
 * Pair it with [com.jarves.mh.runtime.AgyEffort.effective] so the label shown is the effort sent.
 */
internal fun agyEffortLabelRes(effort: String?): Int? = when (effort) {
    "minimal" -> com.jarves.mh.R.string.l03_effort_minimal
    "low" -> com.jarves.mh.R.string.chat_effort_low
    "medium" -> com.jarves.mh.R.string.chat_effort_medium
    "high" -> com.jarves.mh.R.string.chat_effort_high
    "xhigh" -> com.jarves.mh.R.string.chat_effort_xhigh
    "max" -> com.jarves.mh.R.string.chat_effort_max
    else -> null
}

internal object ModelNames {
    val efforts = listOf("minimal", "low", "medium", "high", "xhigh", "max")
    private val upper = setOf("gpt", "oss", "glm", "ai")

    fun parse(id: String): ModelName {
        val parts = id.trim().split('-').filter(String::isNotEmpty)
        val effort = parts.lastOrNull()?.lowercase()?.takeIf { it in efforts && parts.size > 1 }
        val core = if (effort != null) parts.dropLast(1) else parts
        return ModelName(id, core.joinToString("-"), label(core), effort)
    }

    private val vendors = setOf("claude", "gemini", "gpt")

    /**
     * A shorter display name for tight spots (minor 7, the composer pill at 150 % text): the vendor
     * word goes and the version follows the family, so the part that tells models apart survives:
     * "Claude Sonnet 4.6" → "Sonnet 4.6", "Gemini 3.6 Flash" → "Flash 3.6", "GPT OSS 120B" → "OSS 120B".
     */
    fun compact(label: String): String {
        val words = label.trim().split(' ').filter(String::isNotEmpty)
        if (words.size < 2 || words.first().lowercase() !in vendors) return label
        val rest = words.drop(1)
        val versionFirst = rest.size >= 2 && rest.first().first().isDigit() && rest[1].first().isLetter()
        return (if (versionFirst) listOf(rest[1], rest[0]) + rest.drop(2) else rest).joinToString(" ")
    }

    private fun label(parts: List<String>): String {
        val out = mutableListOf<String>()
        var i = 0
        while (i < parts.size) {
            val part = parts[i]
            if (part.all(Char::isDigit)) {
                // Consecutive bare numbers are one version: claude-sonnet-4-6 -> "4.6".
                val numbers = mutableListOf(part)
                while (i + 1 < parts.size && parts[i + 1].all(Char::isDigit)) numbers += parts[++i]
                out += numbers.joinToString(".")
            } else {
                out += when {
                    part.lowercase() in upper -> part.uppercase()
                    part.first().isDigit() -> part.uppercase()
                    else -> part.replaceFirstChar { it.titlecase(java.util.Locale.ROOT) }
                }
            }
            i++
        }
        return out.joinToString(" ")
    }
}
