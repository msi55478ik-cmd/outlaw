package com.jarves.mh.atelier

/**
 * Validation of one Atelier file before it is applied (the invariants first, then the file's own schema). On an
 * invalid value the store keeps the old one and the agent / the person gets [Verdict.Invalid] with the reasons.
 * [themeCheck] is the readability gate on a theme (contrast of the applied palette); production passes
 * [com.jarves.mh.ui.theme.AtelierThemeApply.readabilityProblems].
 */
class AtelierSchema(
    private val promptIds: Set<String>,
    private val themeCheck: (DesignTokens) -> List<String> = { emptyList() },
) {
    sealed interface Verdict {
        /** [normalized]: the text to store (canonical JSON for the JSON files; text with a final newline otherwise). */
        data class Ok(val normalized: String?) : Verdict
        data class Invalid(val reasons: List<String>) : Verdict {
            val message: String get() = reasons.joinToString(" ; ")
        }
    }

    fun validate(path: String, content: String?): Verdict {
        AtelierInvariants.check(path, content)?.let { return Verdict.Invalid(listOf(it)) }
        if (content == null) return Verdict.Ok(null)
        return when {
            path == AtelierInvariants.THEME -> when (val p = DesignTokensSchema.parse(content)) {
                is DesignTokensSchema.Parsed.Invalid -> Verdict.Invalid(p.errors)
                is DesignTokensSchema.Parsed.Ok -> {
                    val problems = themeCheck(p.tokens)
                    if (problems.isNotEmpty()) Verdict.Invalid(problems) else Verdict.Ok(DesignTokensSchema.toJson(p.tokens))
                }
            }
            path == AtelierInvariants.LOOP -> when (val p = LoopConfigSchema.parse(content)) {
                is LoopConfigSchema.Parsed.Invalid -> Verdict.Invalid(p.errors)
                is LoopConfigSchema.Parsed.Ok -> Verdict.Ok(LoopConfigSchema.toJson(p.config))
            }
            else -> AtelierInvariants.PROMPT.matchEntire(path)?.let { m ->
                val id = m.groupValues[1]
                when {
                    id !in promptIds -> Verdict.Invalid(listOf("profil inconnu « $id » (profils : ${promptIds.sorted().joinToString()})"))
                    content.isBlank() -> Verdict.Invalid(listOf("prompt vide : supprime le fichier pour revenir au prompt d’origine"))
                    else -> Verdict.Ok(content.trimEnd() + "\n")
                }
            }
            ?: Verdict.Invalid(listOf("hors de l’Atelier : $path"))
        }
    }
}
