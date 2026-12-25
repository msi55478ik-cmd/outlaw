package com.jarves.mh.ui.settings

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.ui.AppUpdateStatus

/** S4 Réglages › Projets et approbations: one row per project, the mode read from the ONE store (A2). */
data class ProjectApprovalRow(val projectId: String, val name: String, val mode: ProjectApprovalMode)

data class ProjectsApprovalsUi(
    val rows: List<ProjectApprovalRow> = emptyList(),
    /** AGYCUT2: « Mode strict » (on = every action asks, the safe list is off); null = the row is not shown. */
    val strictMode: Boolean? = null,
    val onStrictMode: (Boolean) -> Unit = {},
    /** Approvals rework (Guest 2026-10-26 10:18Z): levels Prudent / Auto / Libre + all « Toujours » rules (beta-4: the A2 page is gone). */
    val levels: ApprovalLevelsUi = ApprovalLevelsUi(),
    /** Writes an explicit choice to ProjectSettingsRepository; every engine's broker follows (A2). Kept last: callers pass it as a trailing lambda. */
    val onSetMode: (projectId: String, mode: ProjectApprovalMode) -> Unit = { _, _ -> },
) {
    /** « Demander · 3 · Auto · 1 »: the modes in use, in the safe-first order, zero counts left out. */
    val counts: List<Pair<ProjectApprovalMode, Int>>
        get() = approvalCounts(rows.map { it.mode })
}

/** The modes in use, Demander first, Auto last, each with its project count; modes no project uses are left out. */
internal fun approvalCounts(modes: List<ProjectApprovalMode>): List<Pair<ProjectApprovalMode, Int>> =
    ProjectApprovalMode.entries.map { m -> m to modes.count { it == m } }.filter { it.second > 0 }

/** S4 Mises à jour: b's own channel (BuildConfig.APP_UPDATE_MANIFEST_URL), check / download / install. */
data class UpdatesUi(
    val versionName: String = "",
    val checking: Boolean = false,
    val checkFailed: Boolean = false,
    val lastCheckedAt: Long = 0L,
    val availableVersion: String? = null,
    val status: AppUpdateStatus? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val error: String? = null,
    val onCheck: () -> Unit = {},
    val onInstall: () -> Unit = {},
    val onDismissError: () -> Unit = {},
)


/**
 * One « Toujours pour ce projet » rule, listed in Réglages › Approbations with its revoke button. [family]: the program
 * whose whole family the rule covers inside the project (« npm (projet) », design critic B1 R2 M3), null for a rule that
 * keeps its exact match (what reaches outside the project).
 */
data class AlwaysRuleRow(val slug: String, val projectName: String, val display: String, val family: String? = null)

/**
 * Approvals rework: what the Approbations page shows on top of the A2 rows — the global level, each project's choice
 * (Prudent / Auto / Libre / Plan, or « follow the default »), the one-time Libre warning, and every project's
 * « Toujours » rules with a revoke each.
 */
data class ApprovalLevelsUi(
    val global: com.jarves.mh.hooks.ApprovalLevel = com.jarves.mh.hooks.ApprovalDefaults.NEW_PROJECT_LEVEL,
    val choices: Map<String, com.jarves.mh.hooks.ApprovalChoice> = emptyMap(),
    /** Projects with no level of their own (they follow [global]). */
    val followsDefault: Set<String> = emptySet(),
    val libreWarned: Boolean = false,
    val always: List<AlwaysRuleRow> = emptyList(),
    val onSetGlobal: (com.jarves.mh.hooks.ApprovalLevel) -> Unit = {},
    val onSetChoice: (projectId: String, choice: com.jarves.mh.hooks.ApprovalChoice, followDefault: Boolean) -> Unit = { _, _, _ -> },
    val onLibreWarned: () -> Unit = {},
    val onRevoke: (AlwaysRuleRow) -> Unit = {},
)
