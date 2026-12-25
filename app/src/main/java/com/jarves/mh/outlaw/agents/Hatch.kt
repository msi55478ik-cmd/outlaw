package com.jarves.mh.outlaw.agents

/**
 * OUTLAW 0.2.0 « Éclore » (Grok Bot Hatch / dr eggbot, notes-grok-hatch.md): a new agent is made from three answers
 * — what it is for, what it must never do, which folders or tools it may use — then the app proposes a name, a flat
 * avatar (shape + colour, never a built-in mascot's) and shows the whole card. Nothing is created before « Créer ».
 * Rights are never copied: Internet, keys and folders outside a project are asked each time, whatever the answers say.
 * Pure: unit-tested.
 */
data class HatchAnswers(val purpose: String = "", val never: String = "", val access: String = "")

data class HatchProposal(
    val name: String,
    val title: String,
    val purpose: String,
    val never: List<String>,
    val access: String,
    val face: AgentFace,
) {
    /** The role the agent's brief carries: what it is for, then what it may use (as the person wrote it). */
    val role: String get() = if (access.isBlank()) purpose else purpose + "\n" + Hatch.ACCESS_PREFIX + access
}

object Hatch {
    /** The questions, in order (purpose, never, access); the proposal comes after the last. */
    const val QUESTIONS = 3
    const val MAX_NEVER = 6
    private const val ITEM_CHARS = 80

    /** Short first names that read well in every language the app speaks. */
    val NAMES = listOf("Léa", "Noé", "Iris", "Malo", "Nina", "Sacha", "Lou", "Hugo", "Zoé", "Milo", "Alba", "Côme", "Inès", "Élio")

    /** « jamais de mail ; ne paie rien, et ne supprime rien » → three lines; empty pieces dropped, at most [MAX_NEVER]. */
    fun neverList(text: String): List<String> =
        text.split(Regex("""\s*(?:\n|;|•|,\s*(?:et|and)\s+|,|\s+(?:et|and)\s+)\s*"""))
            .map { it.trim().trim('-', '–', '—', '.', ' ').take(ITEM_CHARS) }
            .filter { it.length > 1 }
            .map { it.replaceFirstChar { c -> c.uppercaseChar() } }
            .distinct()
            .take(MAX_NEVER)

    /** The grey tag under the name: the purpose's first three words (« Trier mes mails »). */
    fun titleOf(purpose: String): String =
        purpose.trim().split(Regex("""\s+""")).filter { it.isNotBlank() }.take(3).joinToString(" ")
            .trimEnd('.', ',', ';', ':', '!', '?').take(28).replaceFirstChar { it.uppercaseChar() }

    /**
     * The proposal: a free name (none of [taken], case ignored), and a flat avatar whose shape no other agent wears when
     * one is left, in a colour picked from the purpose (stable: the same answers give the same card).
     */
    fun propose(a: HatchAnswers, taken: Set<String>, takenFaces: Collection<AgentFace> = emptyList()): HatchProposal {
        val purpose = a.purpose.trim().take(600)
        val seed = (purpose.lowercase().hashCode() and 0x7fffffff)
        val lower = taken.map { it.trim().lowercase() }.toSet()
        val name = (NAMES.indices).map { NAMES[(seed + it) % NAMES.size] }.firstOrNull { it.lowercase() !in lower }
            ?: (NAMES[seed % NAMES.size] + " " + (taken.size + 1))
        val usedShapes = takenFaces.map { it.shape }.toSet()
        val shapes = FaceShape.entries.filter { it !in usedShapes }.ifEmpty { FaceShape.entries }
        val colors = AgentHue.CLASSIC.filter { it != AgentHue.GRAPHITE }
        val face = AgentFace(shapes[seed % shapes.size], FaceExpression.CALM, colors[(seed / 7) % colors.size])
        return HatchProposal(name, titleOf(purpose), purpose, neverList(a.never), a.access.trim().take(300), face)
    }

    /** EC3: an agent's ```outlaw-action``` {"kind":"agent",…} block as a proposal (null when it is not one). */
    fun fromAction(action: AgentAction, taken: Set<String>, takenFaces: Collection<AgentFace> = emptyList()): HatchProposal? {
        if (action.kind != KIND) return null
        val base = propose(HatchAnswers(purpose = action.body.ifBlank { action.title }, never = action.never.orEmpty()), taken, takenFaces)
        val asked = action.name?.trim()?.take(40)?.takeIf { it.isNotEmpty() && it.lowercase() !in taken.map { t -> t.lowercase() } }
        return base.copy(name = asked ?: base.name)
    }

    const val KIND = "agent"
    const val ACCESS_PREFIX = "Accès : "
}
