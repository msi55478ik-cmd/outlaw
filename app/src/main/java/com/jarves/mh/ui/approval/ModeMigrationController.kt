package com.jarves.mh.ui.approval

import com.jarves.mh.data.ProjectSettingsRepository
import com.jarves.mh.hooks.ModeMigration
import com.jarves.mh.hooks.ModeMigrationStore
import com.jarves.mh.model.Project
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The real [ModeMigrationPort] (ADR 0020 §9): runs the one-time move to « Demander » and backs the Poste notice that
 * lane N renders. Every action is an explicit choice stored with `actModeChosenAt`; the notice lives in [store], so it
 * survives process death and shows until answered. Call from IO.
 */
class ModeMigrationController(
    private val repo: ProjectSettingsRepository,
    private val store: ModeMigrationStore,
    private val clock: () -> Long = System::currentTimeMillis,
    /** A project's mode changed (« Remettre Auto »): the open project's chip re-reads it. */
    private val onModesChanged: () -> Unit = {},
) : ModeMigrationPort, ModeMigrationActions {
    private val _notice = MutableStateFlow(FakeModeMigrationPort.from(runCatching { store.notice() }.getOrNull()))
    override val notice: StateFlow<ModeMigrationUiState?> = _notice.asStateFlow()
    override val actions: ModeMigrationActions get() = this

    /** At app start: idempotent (moved projects carry `actModeChosenAt`, covered engines are skipped). */
    fun runOnce(projects: List<Project>): ModeMigration.Result {
        val result = repo.migrateModesOnce(
            projects.map { ModeMigration.Project(it.id, it.name, ModeMigration.Engine.CLAUDE, rawSettings = null) },
            store,
            clock(),
        )
        // Approvals rework (Guest 2026-10-26): an explicit old « Auto » (no approval hook) becomes Libre WITH the hook.
        // F5 (AUDIT A P1 #16): not in silence — the Poste notice lists it « Maintenant en Libre » with « Repasser en Auto ».
        runCatching {
            val moved = repo.migrateLegacyAuto(projects.map { it.id })
            if (moved.isNotEmpty()) {
                val names = projects.associate { it.id to it.name }
                store.record(
                    ModeMigration.Result(emptyMap(), moved.map { ModeMigration.Moved(it, names[it].orEmpty(), ModeMigration.Engine.OTHER) }, agyKept = false, agyCovered = ModeMigration.Engine.AGY in store.covered()),
                    clock(),
                )
            }
        }
        refresh()
        onModesChanged()
        return result
    }

    override fun restoreAuto(projectId: String) {
        // F5 (AUDIT A P1 #16): « Repasser en Auto » — the new Auto level (safe actions pass, the rest asks), hook on.
        repo.setApprovalChoice(projectId, com.jarves.mh.hooks.ApprovalChoice.AUTO, clock())
        store.drop(projectId)
        refresh()
        onModesChanged()
    }

    override fun restoreAutoEverywhere() {
        val now = clock()
        store.notice()?.moved.orEmpty().forEach { repo.setApprovalChoice(it.id, com.jarves.mh.hooks.ApprovalChoice.AUTO, now) }
        store.dismiss()
        refresh()
        onModesChanged()
    }

    override fun acknowledge() {
        store.dismiss()
        refresh()
    }

    private fun refresh() {
        _notice.value = FakeModeMigrationPort.from(runCatching { store.notice() }.getOrNull())
    }
}
