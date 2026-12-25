package com.jarves.mh.ui.design

/**
 * Fakes for lanes that build on lane T's components (M, A, N, F1, P, S): immutable sample states in the
 * French UI copy of the drawings, so a lane's screenshot tests can start before its own data exists.
 */
object OutlawComponentSamples {
    private val noop: () -> Unit = {}

    val approve = ButtonSpec("Autoriser", noop, ButtonKind.Primary)
    val refuse = ButtonSpec("Refuser", noop, ButtonKind.Secondary)
    val disabled = ButtonSpec("Envoyer", noop, ButtonKind.Primary, enabled = false)
    val danger = ButtonSpec("Effacer la clé", noop, ButtonKind.Danger)
    val quiet = ButtonSpec("Plus tard", noop, ButtonKind.Quiet)

    val pills: List<PillState> = listOf(
        PillState.NeedsYou("Attend ta validation", "2\u00a0min"),
        PillState.Busy("Modifie\u00a0App.kt"),
        PillState.Neutral("En file"),
        PillState.Diff(added = 12, removed = 3),
        PillState.Done("Terminé"),
    )

    val chips: List<Pair<String, Boolean>> = listOf(
        "Demander\u00a0·\u00a0Gemini\u00a03 Pro" to false,
        "Auto" to true,
        "Effort\u00a0: moyen" to false,
    )

    val toggleOn = RowTrailing.Toggle(checked = true, onCheckedChange = {})
    val toggleOff = RowTrailing.Toggle(checked = false, onCheckedChange = {})
}
