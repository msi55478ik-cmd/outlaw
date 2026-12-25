package com.jarves.mh.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.ui.AppUiState
import com.jarves.mh.ui.SettingsScreen
import com.jarves.mh.ui.tools.LocalToolsBackends
import com.jarves.mh.ui.tools.ToolsBackends

internal val sampleApprovals = listOf(
    ProjectApprovalRow("p1", "Boutique", ProjectApprovalMode.DEMANDER),
    ProjectApprovalRow("p2", "Site perso", ProjectApprovalMode.DEMANDER),
    ProjectApprovalRow("p3", "API", ProjectApprovalMode.PLAN),
    ProjectApprovalRow("p4", "Scripts", ProjectApprovalMode.AUTO),
)

/** 2026-10-15 09:30 UTC: a fixed moment so the goldens never move. */
internal const val FIXED_CHECK = 1792056600000L

/** The real SettingsScreen with S4's state injected (no backends: the Outils rows stay as in production without a project). */
@Composable
internal fun S4Settings(
    state: AppUiState,
    approvals: ProjectsApprovalsUi = ProjectsApprovalsUi(sampleApprovals),
    updates: UpdatesUi = UpdatesUi(versionName = "1.0.0", lastCheckedAt = FIXED_CHECK),
    onOpenEngines: () -> Unit = {},
    first: Int = 0,
    /** DSP-B2: open a pushed Réglages page by name (ABOUT, STORAGE, DEVTOOLS, LANGUAGE…). */
    page: String? = null,
    onOpenMemorySkills: (() -> Unit)? = null,
    /** MCPX-A9: the « Coffre » row and page exist only with a vault. */
    vault: com.jarves.mh.outlaw.vault.SecretVault? = null,
) = CompositionLocalProvider(LocalToolsBackends provides ToolsBackends(mcp = null, hooks = null, git = { null })) {
    SettingsScreen(
        initialPage = page,
        state = state,
        onSaveProvider = { _, _ -> },
        onDiscoverModels = { _, _ -> error("unused") },
        onValidateProvider = { _, _, _ -> error("unused") },
        onSetThemeMode = {},
        onPing = {},
        onClearTerminal = {},
        getSavedApiKey = { "" },
        getSavedApiKeys = { emptyList() },
        onAddApiKey = { _, _, _ -> emptyList() },
        onActivateApiKey = { _, _ -> emptyList() },
        onRemoveApiKey = { _, _ -> emptyList() },
        onOpenAccount = onOpenEngines,
        onOpenMemorySkills = onOpenMemorySkills,
        vault = vault,
        approvals = approvals,
        updates = updates,
        initialFirstItem = first,
    )
}
