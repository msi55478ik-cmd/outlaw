package com.jarves.mh.ui.approval

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The Poste notice after the one-time move to « Demander » (ADR 0020 §9). Lane N renders it; lane A owns the state,
 * the actions and the strings (`a_mig_*`): « Tes projets passent en mode Demander : … », one « Remettre Auto » per
 * project, « Remettre Auto partout », « Compris ». Shown once, until answered; survives process death (the store).
 */
@Immutable
data class ModeMigrationUiState(val moved: List<MovedProject>, val agyKept: Boolean) {
    @Immutable
    data class MovedProject(val projectId: String, val name: String, val nowLibre: Boolean = false)

    val visible: Boolean get() = moved.isNotEmpty() || agyKept
}

interface ModeMigrationActions {
    /** Sets this project back to Auto as an explicit choice (`actModeChosenAt`) and removes it from the notice. */
    fun restoreAuto(projectId: String)

    fun restoreAutoEverywhere()

    /** « Compris »: keeps « Demander » and hides the notice for good. */
    fun acknowledge()
}

interface ModeMigrationPort {
    val notice: StateFlow<ModeMigrationUiState?>
    val actions: ModeMigrationActions
}

/** For lane N's Poste work and previews. */
class FakeModeMigrationPort(initial: ModeMigrationUiState? = SAMPLE) : ModeMigrationPort, ModeMigrationActions {
    private val _notice = MutableStateFlow(initial)
    override val notice: StateFlow<ModeMigrationUiState?> = _notice.asStateFlow()
    override val actions: ModeMigrationActions get() = this
    val calls = mutableListOf<String>()

    override fun restoreAuto(projectId: String) {
        calls += "restore:$projectId"
        _notice.value = _notice.value?.let { s -> s.copy(moved = s.moved.filterNot { it.projectId == projectId }) }?.takeIf { it.visible }
    }

    override fun restoreAutoEverywhere() { calls += "restoreAll"; _notice.value = null }

    override fun acknowledge() { calls += "ack"; _notice.value = null }

    companion object {
        val SAMPLE = ModeMigrationUiState(
            moved = listOf(
                ModeMigrationUiState.MovedProject("momo-api", "momo-api"),
                ModeMigrationUiState.MovedProject("boutique", "boutique"),
            ),
            agyKept = false,
        )

        fun from(notice: com.jarves.mh.hooks.ModeMigrationStore.Notice?): ModeMigrationUiState? =
            notice?.let { n -> ModeMigrationUiState(n.moved.map { ModeMigrationUiState.MovedProject(it.id, it.name, nowLibre = it.engine == com.jarves.mh.hooks.ModeMigration.Engine.OTHER) }, n.agyKept) }?.takeIf { it.visible }
    }
}
