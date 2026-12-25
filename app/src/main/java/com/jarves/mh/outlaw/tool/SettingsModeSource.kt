package com.jarves.mh.outlaw.tool

import com.jarves.mh.data.ProjectSettingsRepository
import com.jarves.mh.hooks.ApprovalDefaults
import com.jarves.mh.hooks.ModeMigration
import com.jarves.mh.hooks.ProjectApprovalMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * [ApprovalModeSource] over the 0.5 per-project setting ONLY (A2: never the 0.4 agy hooks switch). The gate re-reads the
 * mode on every call (critic4: a mode change applies to the very next tool call), from a [StateFlow] snapshot —
 * no runBlocking, no disk read on the loop's thread after the first look-up of a project.
 * [loader] is the repository read (SharedPreferences, in memory); a failure falls back to the default « Demander »
 * (every non-read call asks), never to Auto. [set] is what the mode chip calls, so the next call sees the new mode.
 */
class SettingsModeSource(private val loader: (String) -> ProjectApprovalMode) : ApprovalModeSource {
    private val _modes = MutableStateFlow<Map<String, ProjectApprovalMode>>(emptyMap())

    /** projectId → mode, for the UI (mode chip) and the run host. */
    val modes: StateFlow<Map<String, ProjectApprovalMode>> = _modes.asStateFlow()

    override fun modeFor(projectId: String): ProjectApprovalMode {
        _modes.value[projectId]?.let { return it }
        val loaded = runCatching { loader(projectId) }.getOrDefault(ApprovalDefaults.NEW_PROJECT_MODE)
        _modes.update { it + (projectId to loaded) }
        return loaded
    }

    /** The person changed the mode (chip, settings, « Remettre Auto ») — the repository is written by the caller. */
    fun set(projectId: String, mode: ProjectApprovalMode) = _modes.update { it + (projectId to mode) }

    /** Re-reads one project from the repository (another screen wrote it). */
    fun refresh(projectId: String) {
        val loaded = runCatching { loader(projectId) }.getOrDefault(ApprovalDefaults.NEW_PROJECT_MODE)
        _modes.update { it + (projectId to loaded) }
    }

    companion object {
        /** The app's source: the native engine reads the project mode as an OTHER engine (no agy/Claude special case). */
        fun over(repository: ProjectSettingsRepository): SettingsModeSource =
            SettingsModeSource { id -> repository.approvalMode(id, ModeMigration.Engine.OTHER) }
    }
}
