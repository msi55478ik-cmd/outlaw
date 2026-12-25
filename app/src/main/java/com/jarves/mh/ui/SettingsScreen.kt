package com.jarves.mh.ui

import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.OutlawIcons
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Cable
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.KeyboardVoice
import androidx.compose.material.icons.outlined.ManageAccounts
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.res.pluralStringResource
import com.jarves.mh.ui.design.RowDivider
import com.jarves.mh.ui.design.forMessage
import com.jarves.mh.ui.tools.HooksRoute
import com.jarves.mh.ui.tools.LocalToolsBackends
import com.jarves.mh.ui.tools.McpRoute
import com.jarves.mh.ui.settings.ProjectsApprovalsRow
import com.jarves.mh.ui.settings.ProjectsApprovalsUi
import com.jarves.mh.ui.settings.UpdatesGroup
import com.jarves.mh.ui.settings.UpdatesUi
import kotlin.math.roundToInt
import com.jarves.mh.ui.design.TypeScale
import com.jarves.mh.ui.design.Radius
import android.content.Intent
import androidx.compose.ui.platform.testTag
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import com.jarves.mh.ui.design.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.BuildConfig
import com.jarves.mh.data.ApiKeyInfo
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.DEEPSEEK_HARNESS_PROVIDERS
import com.jarves.mh.model.DSH_PROTOCOL_PROVIDERS
import com.jarves.mh.model.DevStack
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.providersForAgent
import com.jarves.mh.network.ConnectionValidation
import com.jarves.mh.network.DiscoveredModel
import com.jarves.mh.network.ModelDiscoveryResult
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import com.jarves.mh.ui.design.DisplayTextStyle
import com.jarves.mh.ui.design.ListRow
import com.jarves.mh.ui.design.RowValue
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.design.OutlawTextField
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.SecondaryButton
import com.jarves.mh.ui.settings.SettingsGlassDialog
import com.jarves.mh.ui.settings.SettingsGlassGroup
import com.jarves.mh.ui.settings.SettingsGlassTitle
import com.jarves.mh.ui.settings.SettingsLargeTitleBar
import androidx.compose.runtime.derivedStateOf
import com.jarves.mh.ui.theme.OutlawTheme
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.outlined.SystemUpdate
import com.jarves.mh.runtime.AntigravityAuthStatus
import com.jarves.mh.ui.theme.AppLanguage
import com.jarves.mh.ui.theme.AppThemeMode
import com.jarves.mh.ui.theme.PocketOrange
import kotlinx.coroutines.launch
import com.jarves.mh.ui.design.byteSizeLabel

private enum class SettingsSection { APPEARANCE, LANGUAGE, TOOLS, RUNTIME, DIAGNOSTICS, UPDATE_CHANNEL }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("UNUSED_PARAMETER")
fun SettingsScreen(
    state: AppUiState,
    onSaveProvider: (ProviderProfile, String) -> Unit,
    onDiscoverModels: suspend (ProviderProfile, String) -> ModelDiscoveryResult,
    onValidateProvider: suspend (ProviderProfile, String, List<DiscoveredModel>) -> ConnectionValidation,
    onSetThemeMode: (AppThemeMode) -> Unit,
    onSetLanguage: (String) -> Unit = {},
    onPing: () -> Unit,
    onClearTerminal: () -> Unit,
    getSavedApiKey: (ProviderKind) -> String,
    getSavedApiKeys: (ProviderKind) -> List<ApiKeyInfo>,
    onAddApiKey: (ProviderKind, String, String) -> List<ApiKeyInfo>,
    onActivateApiKey: (ProviderKind, String) -> List<ApiKeyInfo>,
    onRemoveApiKey: (ProviderKind, String) -> List<ApiKeyInfo>,
    onInstallDevStack: (DevStack) -> Unit = {},
    onRemoveDevStack: (DevStack) -> Unit = {},
    onInstallAgent: (AgentKind) -> Unit = {},
    onCheckAgentUpdates: () -> Unit = {},
    onUpdateAgent: (AgentKind) -> Unit = {},
    onStartAntigravityLogin: () -> Unit = {},
    onSubmitAntigravityCode: (String) -> Unit = {},
    onLogoutAntigravity: () -> Unit = {},
    onRefreshAntigravityModels: () -> Unit = {},
    onSetAntigravityModel: (String) -> Unit = {},
    onSetAntigravityEffort: (String) -> Unit = {},
    initialDebugUpdateManifestUrl: String = "",
    onSetDebugUpdateManifestUrl: (String) -> Unit = {},
    onClearDebugUpdateManifestUrl: () -> Unit = {},
    onRefreshDiagnostics: () -> Unit = {},
    onStopInactiveProcesses: () -> Unit = {},
    onClearRuntimeCache: () -> Unit = {},
    onInstallOpenCode: () -> Unit = {},
    onRemoveOpenCode: () -> Unit = {},
    /** 0.4 D6: Compte / Agent rows open the Agent tab (Google account, agent versions). */
    onOpenAccount: () -> Unit = {},
    /** 2.0.0-beta2 (Guest 2026-10-25 « enlève l'onglet Hermes »): Réglages › Mémoire et skills (null = no row). */
    onOpenMemorySkills: (() -> Unit)? = null,
    /** 2.0.0-beta2 (Guest 08:21Z, one header): the root page's own back link when it was pushed (null = none). */
    onBack: (() -> Unit)? = null,
    /** S4: Réglages › Projets et approbations (A2: the one store), Réseau et données, Mises à jour. */
    approvals: ProjectsApprovalsUi = ProjectsApprovalsUi(),
    /** IH22: the version shown on Réglages and À propos comes from here (production passes BuildConfig.VERSION_NAME). */
    updates: UpdatesUi = UpdatesUi(versionName = BuildConfig.VERSION_NAME),
    /** Size of the Linux environment on disk, when the backend measured it (lane L). */
    linuxSizeBytes: Long? = null,
    /** 0.4 D8: the actual Linux base (label) and the opt-in Ubuntu 24.04 move (L6). */
    linuxUpgrade: LinuxUpgradeState = LinuxUpgradeState(),
    onUpgradeLinux: () -> Unit = {},
    onDismissLinuxUpgrade: () -> Unit = {},
    /** MCPX-A9: the secret vault behind « Coffre » (null = no row, no page). */
    vault: com.jarves.mh.outlaw.vault.SecretVault? = null,
    /** 0.2.0 AB5/AB6: the Linux page's Mettre à jour · Réparer · Réinitialiser and « ne répond pas » (null = none). */
    linuxComputer: com.jarves.mh.ui.settings.ComputerActions? = null,
    /** Test hook: first visible row (screenshots of the lower sections). */
    initialFirstItem: Int = 0,
    /** DSP-B2 test hook: open a pushed page by name (DEVTOOLS, LANGUAGE, STORAGE, ABOUT, DIAGNOSTICS, LINUX…). */
    initialPage: String? = null,
    /** v22-mcp R4: Connecteurs opened from an agent's page: that agent's name (« Agents » when blank), named by its back link. */
    connectorsFromAgent: String? = null,
    /** F2 (critic R4 N-5): Connecteurs opened on one connector's page (its [com.jarves.mh.outlaw.connect.ConnectorId] name). */
    connectorsInitial: String? = null,
    /** v23-int (decision 3c): with initialPage APPROVALS, the project whose level picker opens first. */
    approvalsProject: String? = null,
) {
    val context = LocalContext.current
    val c = OutlawTheme.colors
    var showReliabilityHelp by rememberSaveable { mutableStateOf(false) }
    var stackPendingRemoval by remember { mutableStateOf<DevStack?>(null) }
    var confirm by remember { mutableStateOf<SettingsConfirm?>(null) }
    var terminalCleared by remember { mutableStateOf(false) }
    var showLicences by rememberSaveable { mutableStateOf(false) }
    // 0.4 D6: Outils sub-pages (MCP, hooks), shown in place while open.
    var page by rememberSaveable { mutableStateOf(initialPage?.let { n -> SettingsPage.entries.firstOrNull { it.name == n } }) }
    val backends = LocalToolsBackends.current
    val hooksProject = state.activeProject ?: state.projects.firstOrNull()
    val hooksRepo = remember(backends, hooksProject?.id) { hooksProject?.let { p -> backends.hooks?.invoke(p.id) } }

    // DSP-B2 (LAYOUT_PLAN §5): dialogs first — the Stockage and Outils pages raise them.
    stackPendingRemoval?.let { stack ->
        SettingsGlassDialog(
            title = stringResource(R.string.tools_remove_dialog_title, stack.localizedLabel()),
            body = stringResource(R.string.tools_remove_dialog_desc),
            confirm = stringResource(R.string.action_remove),
            destructive = true,
            onConfirm = {
                stackPendingRemoval = null
                onRemoveDevStack(stack)
            },
            dismissLabel = stringResource(R.string.action_cancel),
            onDismiss = { stackPendingRemoval = null },
        )
    }
    confirm?.let { what ->
        SettingsGlassDialog(
            title = stringResource(if (what == SettingsConfirm.CACHE) R.string.d6_st_clear_cache_title else R.string.d6_st_clear_terminal_title),
            body = stringResource(if (what == SettingsConfirm.CACHE) R.string.d6_st_clear_cache_body else R.string.d6_st_clear_terminal_body),
            confirm = stringResource(R.string.d6_st_clear),
            destructive = true,
            onConfirm = {
                confirm = null
                if (what == SettingsConfirm.CACHE) onClearRuntimeCache() else { onClearTerminal(); terminalCleared = true }
            },
            dismissLabel = stringResource(R.string.action_cancel),
            onDismiss = { confirm = null },
        )
    }
    if (showLicences) LicencesDialog(onDismiss = { showLicences = false })

    val backTo: (SettingsPage?) -> Unit = { page = it }
    when (page) {
        SettingsPage.HOOKS -> hooksRepo?.let { HooksRoute(it, onBack = { backTo(SettingsPage.DEVTOOLS) }, projectName = hooksProject?.name); return }
        // DSP-INT: lot C's Approbations route (per-project approvals + the hooks merged in, §6) inside lot B's page router.
        SettingsPage.APPROVALS -> { com.jarves.mh.ui.tools.ApprovalsRoute(approvals, hooksRepo, hooksProject?.name, onBack = { page = null }, initialPicker = approvalsProject); return }
        // MCPX-A9: Réglages › Coffre (the vault's entries, never a value).
        SettingsPage.VAULT -> vault?.let { com.jarves.mh.ui.settings.VaultRoute(it, onBack = { page = null }); return }
        // 2.0.0-beta2 « Connecteurs » (lane v2h): real connectors, keys in the Coffre; MCP servers join the same MCP list.
        // v22-mcp (Guest 11:24 « Il se répète encore »): Connecteurs is the only entry point for external services; the
        // old « Serveurs MCP » page (deep link Settings("MCP"), the Poste tile) lands here too.
        SettingsPage.CONNECTORS, SettingsPage.MCP -> {
            // Opened straight from the drawer (Guest 12:55): back returns where the person was (the chat), not to Réglages'
            // root, and the back link names that place (v22-mcp R2).
            val direct = initialPage == page?.name && onBack != null
            com.jarves.mh.ui.connect.ConnectorsRoute(
                onBack = { if (initialPage == page?.name && onBack != null) onBack() else page = null },
                // v22-mcp R4 (critic R3 S-1): from an agent's page, back pops to that page; the link names it.
                backLabel = when (com.jarves.mh.ui.connect.ConnectorsEntry.backTo(direct, fromAgent = connectorsFromAgent != null)) {
                    com.jarves.mh.ui.connect.ConnectorsEntry.BackTo.CHAT -> stringResource(R.string.tab_chat)
                    com.jarves.mh.ui.connect.ConnectorsEntry.BackTo.SETTINGS -> stringResource(R.string.cb2_back_settings)
                    com.jarves.mh.ui.connect.ConnectorsEntry.BackTo.AGENT ->
                        com.jarves.mh.ui.connect.ConnectorsEntry.agentBackLabel(connectorsFromAgent, stringResource(R.string.v2_agents_title))
                },
                mcp = backends.mcp,
                onUseForEngines = { _, key -> onAddApiKey(ProviderKind.LLM_ROUTER, "OpenRouter", key) },
                initial = com.jarves.mh.outlaw.connect.ConnectorId.of(connectorsInitial),
            )
            return
        }
        // 0.2.1 n°8: Plugins catalogue (lane P) — Antigravity's Marketplace on a phone.
        SettingsPage.PLUGINS -> {
            com.jarves.mh.ui.v021.plugins.PluginsRoute(onBack = { page = null }, backLabel = stringResource(R.string.cb2_back_settings))
            return
        }
        // 0.2.0 AE1–AE4: « Dépenses du mois » (a bar per agent, the month's ceiling), « Signaler un problème »,
        // « Effacer toutes mes données » (two confirmations).
        SettingsPage.SPENDING -> {
            val payments = remember { com.jarves.mh.outlaw.vault.TestPayments.forApp(context) }
            var capVersion by remember { androidx.compose.runtime.mutableIntStateOf(0) }
            val mainName = stringResource(R.string.app_name)
            val lines = remember(capVersion) {
                val names = runCatching { com.jarves.mh.ui.myagents.agentStore(context.filesDir).all().associate { it.id to it.name } }.getOrDefault(emptyMap())
                runCatching { payments.spentThisMonthByAgent() }.getOrDefault(emptyMap()).map { (id, cents) ->
                    com.jarves.mh.ui.settings.SpendLine(names[id] ?: mainName, cents)
                }
            }
            val cap = remember(capVersion) { runCatching { payments.monthCapCents }.getOrDefault(0L) }
            com.jarves.mh.ui.settings.SpendingPage(
                lines, cap,
                onCap = { payments.monthCapCents = it; capVersion++ },
                onBack = { page = null },
            )
            return
        }
        // Gauntlet R1 (design S5): « Signaler un problème » and « Effacer toutes mes données » on their own « Compte » page.
        SettingsPage.ACCOUNT -> {
            var reporting by remember { mutableStateOf(false) }
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            com.jarves.mh.ui.settings.AccountPage(
                onBack = { backTo(SettingsPage.ABOUT) },
                backLabel = stringResource(R.string.d6_st_about),
                onReport = { reporting = true },
                onErase = { runCatching { (context.getSystemService(android.app.ActivityManager::class.java)).clearApplicationUserData() } },
            )
            if (reporting) com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = { reporting = false }, mediumDetent = false) {
                com.jarves.mh.ui.settings.ReportProblemSheet(
                    onSend = { note ->
                        reporting = false
                        scope.launch {
                            runCatching {
                                val reporter = com.jarves.mh.outlaw.devtools.BugReporter(context)
                                val report = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { reporter.create(note) }
                                context.startActivity(android.content.Intent.createChooser(reporter.shareIntent(report), null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }
                    },
                    onCancel = { reporting = false },
                )
            }
            return
        }
        SettingsPage.LINUX -> {
            com.jarves.mh.ui.settings.LinuxPage(
                upgrade = linuxUpgrade,
                sizeLabel = linuxSizeBytes?.let { formatStorageBytes(it) },
                onUpgrade = onUpgradeLinux,
                onDismissResult = onDismissLinuxUpgrade,
                onBack = { page = null },
                computer = linuxComputer,
            )
            return
        }
        // DSP-B2: the old « Outils de développement » accordion is its own page (stacks, OpenCode, hooks).
        SettingsPage.DEVTOOLS -> {
            SettingsSubPage(stringResource(R.string.settings_tools), onBack = { page = null }) {
                item {
                    SettingsGlassGroup {
                        Column(Modifier.fillMaxWidth().padding(Space.s4), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Spacer(Modifier.height(8.dp))
                    DevStack.entries.forEachIndexed { index, stack ->
                        val installed = stack in state.installedDevStacks
                        val installing = state.devStackInstalling == stack
                        val removing = installing && state.devStackRemoving
                        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(stack.localizedLabel(), fontWeight = FontWeight.SemiBold)
                            }
                            when {
                                removing -> Text(stringResource(R.string.tools_removing), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold, fontSize = TypeScale.caption)
                                installing -> Text("${(state.devStackProgress * 100).toInt()}%", color = PocketOrange, fontWeight = FontWeight.Bold)
                                installed && stack == DevStack.WEB -> Text(stringResource(R.string.tools_included), fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                installed -> TextButton(
                                    onClick = { stackPendingRemoval = stack },
                                    enabled = state.devStackInstalling == null,
                                ) { Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error) }
                                else -> OutlinedButton(onClick = { onInstallDevStack(stack) }, enabled = state.devStackInstalling == null) { Text(stringResource(R.string.action_add)) }
                            }
                        }
                        if (installing) {
                            Spacer(Modifier.height(4.dp))
                            com.jarves.mh.ui.design.OutlawProgressBar(state.devStackProgress, fill = com.jarves.mh.ui.theme.OutlawTheme.colors.accent) // DRFIX6 N2
                            Spacer(Modifier.height(9.dp))
                            state.devStackBytes?.let { (downloaded, total) ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = Radius.shapeM,
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                ) {
                                    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(
                                                stringResource(R.string.st_transfer_progress, byteSizeLabel(downloaded.coerceAtLeast(0L)), byteSizeLabel(total.coerceAtLeast(0L))),
                                                fontSize = TypeScale.caption,
                                                fontWeight = FontWeight.SemiBold,
                                                fontFamily = FontFamily.Monospace,
                                            )
                                            state.devStackBytesPerSecond?.takeIf { it > 0L }?.let { speed ->
                                                Text(
                                                    stringResource(R.string.st_transfer_speed_eta, formatTransferSpeed(speed), formatTransferEta(downloaded, total, speed)),
                                                    fontSize = TypeScale.caption,
                                                    color = PocketOrange,
                                                    fontFamily = FontFamily.Monospace,
                                                )
                                            }
                                        }
                                        Text(
                                            state.devStackMessage ?: stringResource(R.string.st_downloading),
                                            fontSize = TypeScale.caption,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            } ?: Text(
                                state.devStackMessage ?: stringResource(R.string.st_processing),
                                fontSize = TypeScale.caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (index != DevStack.entries.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    OpenCodeSettingsRow(
                        state = state,
                        onInstall = onInstallOpenCode,
                        onRemove = onRemoveOpenCode,
                    )
                        }
                    }
                }
                // DSP-B3 (C83 steer, DSP-C2a): the hooks live in Réglages › Approbations (one entry point) — no hooks row here.
            }
            return
        }
        // DSP-B2: language is a picker page (iOS), never an accordion.
        SettingsPage.LANGUAGE -> {
            SettingsSubPage(stringResource(R.string.d6_st_app_language), onBack = { page = null }) {
                item {
                    SettingsGlassGroup {
                        Column(Modifier.fillMaxWidth().padding(horizontal = Space.s4)) {
                        AppLanguage.entries.forEachIndexed { index, lang ->
                            val isSelected = (state.languageCode == lang.code) ||
                                (state.languageCode.isBlank() && lang == AppLanguage.SYSTEM)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp) // DSP-B4: 48 dp touch target
                                    .clickable { onSetLanguage(lang.code) }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (lang == AppLanguage.SYSTEM) {
                                            stringResource(R.string.language_system_default)
                                        } else {
                                            lang.nativeName
                                        },
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        fontSize = TypeScale.labelLarge,
                                    )
                                    if (lang != AppLanguage.SYSTEM) {
                                        Text(
                                            text = lang.displayName,
                                            fontSize = TypeScale.caption,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                SelectionDot(isSelected)
                            }
                            if (index != AppLanguage.entries.lastIndex) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                            }
                        }
                        }
                    }
                }
            }
            return
        }
        // DSP-B2: destructive actions live here as red rows, each behind its confirmation.
        SettingsPage.STORAGE -> {
            SettingsSubPage(stringResource(R.string.d6_st_storage), onBack = { page = null }) {
                item {
                    SettingsGlassGroup {
                    val busy = state.isRunning || state.projectTerminalRunning || state.androidBuildRunning
                    ListRow(
                        title = stringResource(R.string.d6_st_clear_cache),
                    danger = true,
                        value = if (busy) stringResource(R.string.diagnostics_cache_disabled) else null,
                        icon = OutlawIcons.Trash,
                        onClick = if (busy) null else ({ confirm = SettingsConfirm.CACHE }),
                        trailing = { if (state.diagnostics.runtimeCacheBytes > 0) RowValue(formatStorageBytes(state.diagnostics.runtimeCacheBytes)) },
                    )
                        RowDivider()
                    ListRow(
                        title = stringResource(if (terminalCleared) R.string.runtime_history_cleared else R.string.runtime_clear_history),
                        icon = Icons.Outlined.History,
                    danger = true,
                        onClick = { confirm = SettingsConfirm.TERMINAL },
                    )
                    }
                }
            }
            return
        }
        SettingsPage.ABOUT -> {
            SettingsSubPage(stringResource(R.string.d6_st_about), onBack = { page = null }) {
                // 2.0.0-beta2 (Guest 08:21Z): the app icon large and centred, the name, the version, one line of what it is.
                item(key = "about-hero") {
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 18.dp, start = 32.dp, end = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        com.jarves.mh.ui.settings.OutlawAppIcon(96.dp)
                        Spacer(Modifier.height(14.dp))
                        Text(stringResource(R.string.app_name), style = com.jarves.mh.ui.design.ios.IosType.title2.copy(fontWeight = FontWeight.W600), color = c.textPrimary)
                        // 2.2 (Guest 11:28): the one place that names the Linux base.
                        Text(stringResource(R.string.d03_runtime_environment), style = com.jarves.mh.ui.design.ios.IosType.subheadline, color = c.textSecondary)
                        Spacer(Modifier.height(8.dp))
                    }
                }
                item {
                    SettingsGlassGroup {
                    ListRow(
                        title = stringResource(R.string.d6_st_licences),
                        icon = Icons.Outlined.Gavel,
                        onClick = { showLicences = true },
                        trailing = { Chevron() },
                    )
                    RowDivider()
                    ListRow(
                        title = stringResource(R.string.settings_privacy),
                        icon = Icons.Outlined.PrivacyTip,
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.PRIVACY_POLICY_URL)))
                            }
                        },
                        trailing = { OpenIcon() },
                    )
                    RowDivider()
                    // Gauntlet R1 (design S5): « Compte » — Signaler un problème · Effacer toutes mes données.
                    ListRow(
                        title = stringResource(R.string.v020_account),
                        icon = Icons.Outlined.ManageAccounts,
                        onClick = { page = SettingsPage.ACCOUNT },
                        trailing = { Chevron() },
                        modifier = Modifier.testTag("settings_account"),
                    )
                    }
                }
                item { SettingsGlassTitle(stringResource(R.string.s4_sec_updates)) }
            item {
                UpdatesGroup(
                    updates,
                    extra = if (BuildConfig.DEBUG) {
                        {
                            DebugUpdateChannelSection(
                                initialUrl = initialDebugUpdateManifestUrl,
                                onSave = onSetDebugUpdateManifestUrl,
                                onClear = onClearDebugUpdateManifestUrl,
                            )
                        }
                    } else null,
                )
            }
                item { SettingsGlassTitle(stringResource(R.string.dspb_set_sec_developer)) }
                item {
                    SettingsGlassGroup {
                        ListRow(
                            title = stringResource(R.string.diagnostics_title),
                            icon = Icons.Outlined.Memory,
                            onClick = { page = SettingsPage.DIAGNOSTICS },
                            trailing = { Chevron() },
                        )
                    }
                }
            }
            return
        }
        SettingsPage.DIAGNOSTICS -> {
            androidx.compose.runtime.LaunchedEffect(Unit) { onRefreshDiagnostics() }
            SettingsSubPage(stringResource(R.string.diagnostics_title), onBack = { backTo(SettingsPage.ABOUT) }, backLabel = stringResource(R.string.d6_st_about)) {
                item {
                    SettingsGlassGroup {
                        Column(Modifier.fillMaxWidth().padding(Space.s4), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        DeveloperDiagnosticsContent(
                            state = state,
                            onRefresh = onRefreshDiagnostics,
                            onStopInactiveProcesses = onStopInactiveProcesses,
                            onClearRuntimeCache = { confirm = SettingsConfirm.CACHE },
                        )
                        }
                    }
                }
                item { SettingsGlassTitle(stringResource(R.string.settings_runtime)) }
                item {
                    SettingsGlassGroup {
                        Column(Modifier.fillMaxWidth().padding(Space.s4), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RuntimeInfoRow(stringResource(R.string.runtime_architecture), "ARM64 (aarch64)")
                    RuntimeInfoRow(
                        stringResource(R.string.runtime_active_agent),
                        state.agentKind.localizedTitle() + if (state.installedAgentVersions.containsKey(state.agentKind)) "" else com.jarves.mh.ui.design.joinSeparator() + stringResource(R.string.st_not_installed),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Text(
                        stringResource(R.string.runtime_installed_agents),
                        fontSize = TypeScale.caption,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.installedAgentVersions.isEmpty()) {
                        RuntimeInfoRow(stringResource(R.string.st_status), stringResource(R.string.st_no_verified_agent))
                    } else {
                        AgentKind.entries.forEach { agent ->
                            state.installedAgentVersions[agent]?.let { version ->
                                RuntimeInfoRow(agent.localizedTitle(), stringResource(R.string.installed))
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = { showReliabilityHelp = !showReliabilityHelp },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.runtime_advanced_reliability))
                    }
                    AnimatedVisibility(showReliabilityHelp) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                                        .onFailure { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(R.string.st_open_developer_options)) }
                        }
                    }
                        }
                    }
                }
            }
            return
        }
        null -> Unit
    }

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialFirstItem)
    val busyRoot = state.isRunning || state.projectTerminalRunning || state.androidBuildRunning
    // DSP-B2 (LAYOUT_PLAN §5): one short inset-grouped root — every row is title + one subtitle + value/chevron;
    // details, destructive actions and accordions moved to pushed pages. Consumes the shell tab bar (DSP-A contract).
    // 2.1 finesse (Guest 2026-10-25 15:54Z steer, ChatGPT's « Rechercher dans les paramètres »): a search pinned at the
    // foot filters the root's rows (LocalSettingsFilter, read by ListRow / RowDivider / SettingsGlassTitle).
    var settingsQuery by rememberSaveable { mutableStateOf("") }
    val settingsFilter = remember(settingsQuery) { com.jarves.mh.ui.design.SettingsFilter(settingsQuery) }
    // « Aucun résultat » is decided once the rows of the new query have registered (a frame later), and kept until then,
    // so it never flashes above matching rows while typing (critic R1 M2).
    var settingsNone by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(settingsFilter) {
        androidx.compose.runtime.withFrameNanos { }
        androidx.compose.runtime.snapshotFlow { settingsFilter.active && settingsFilter.hitCount == 0 }.collect { settingsNone = it }
    }
    androidx.compose.runtime.CompositionLocalProvider(com.jarves.mh.ui.design.LocalSettingsFilter provides settingsFilter) {
    com.jarves.mh.ui.design.ios.LargeTitleScaffold(
        title = stringResource(R.string.settings_title),
        listState = listState,
        navigation = onBack?.let { back -> { com.jarves.mh.ui.engines.RoundBackButton(stringResource(R.string.d6_back), onBack = back) } },
        bottomBar = { com.jarves.mh.ui.settings.SettingsSearchBar(settingsQuery, { settingsQuery = it }) },
        grouped = true,
        // 0.2.0 ST5 (Stitch, twice): a short clean edge above the search, not a tall veil over the Apparence thumbnails.
        bottomEdgeFade = com.jarves.mh.ui.design.ios.SHORT_BOTTOM_EDGE_FADE,
    ) {
        if (settingsFilter.active && settingsNone) item(key = "search-none") {
            Text(
                stringResource(R.string.obs_drawer_no_result),
                style = OutlawTheme.type.bodyLarge,
                color = OutlawTheme.colors.textSecondary,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        // Outlaw 0.1.1 final (Guest): no Outlaw logo at the top of Réglages — the page opens on its first group.
        // 2.0.0-beta2 top group (Guest's refs, lane v2h): Connecteurs · Coffre · Autorisations · Canaux · Notifications ·
        // Verrouillage, then the rows his refs show that have no implementation yet, marked « Bientôt » (never a dead page).
        item(key = "v2h-top") {
            com.jarves.mh.ui.settings.SettingsGlassGroup {
                // v22-mcp: the one Connecteurs entry is here or in the drawer (ConnectorsEntry.PLACE), never both.
                if (com.jarves.mh.ui.connect.ConnectorsEntry.inSettings) {
                    ListRow(
                        title = stringResource(R.string.cb2_connectors_title),
                        leading = { com.jarves.mh.ui.connect.ConnectorTile(com.jarves.mh.outlaw.connect.ConnectorId.MCP_SERVER) },
                        onClick = { page = SettingsPage.CONNECTORS },
                        trailing = { Chevron() },
                        modifier = Modifier.testTag("settings_connectors"),
                        searchTerms = CONNECTORS_SEARCH_TERMS,
                    )
                    RowDivider()
                }
                // 0.2.1 n°8: Plugins catalogue (lane P).
                ListRow(
                    title = stringResource(R.string.v021p_title),
                    icon = OutlawIcons.Puzzle,
                    onClick = { page = SettingsPage.PLUGINS },
                    trailing = { Chevron() },
                    modifier = Modifier.testTag("settings_plugins"),
                    searchTerms = "Plugins MCP Figma Linear Notion",
                )
                RowDivider()
                if (vault != null) {
                    val vaultCount = runCatching { vault.list().size }.getOrNull() ?: 0
                    ListRow(
                        title = stringResource(R.string.mcpx_vault_title),
                        icon = OutlawIcons.Lock,
                        onClick = { page = SettingsPage.VAULT },
                        trailing = { if (vaultCount > 0) RowValue(vaultCount.toString()); Chevron() },
                        modifier = Modifier.testTag("settings_vault"),
                    )
                    RowDivider()
                }
                // 0.2.0 AE1: « Dépenses du mois » (and, on its page, Signaler un problème · Effacer toutes mes données).
                ListRow(
                    title = stringResource(R.string.v020_spend_title),
                    icon = OutlawIcons.Wallet,
                    onClick = { page = SettingsPage.SPENDING },
                    trailing = { Chevron() },
                    modifier = Modifier.testTag("settings_spending"),
                )
                RowDivider()
                // 0.2.0 AC2: make Outlaw the phone's assistant (the system's own « default apps » page).
                ListRow(
                    title = stringResource(R.string.v020_assist_row),
                    icon = OutlawIcons.Mic,
                    onClick = { com.jarves.mh.ui.voice.AssistSettings.open(context) },
                    trailing = { Chevron() },
                    modifier = Modifier.testTag("settings_assistant"),
                )
                RowDivider()
                ListRow(
                    title = stringResource(R.string.s4_approvals_row),
                    icon = OutlawIcons.ShieldCheck,
                    onClick = { page = SettingsPage.APPROVALS },
                    trailing = { Chevron() },
                )
                RowDivider()
                ListRow(
                    title = stringResource(R.string.cb2_settings_notifications),
                    icon = OutlawIcons.Bell,
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    },
                    // Design loop r1 (judge r0): one trailing language on the page — a chevron, like every other row.
                    // Design loop r4 (judge r3, Hermes / iOS Réglages): the row says its current value, grey, before the chevron.
                    trailing = {
                        val enabled = androidx.compose.runtime.remember { androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled() }
                        RowValue(stringResource(if (enabled) R.string.v027d_notif_on else R.string.v027d_notif_off))
                        Chevron()
                    },
                )
                // 2.2: no « Apparence » shortcut row — the Apparence section is further down this same list.
            }
        }
        // AGENT — Mémoire et skills, Outils de développement (Approbations and Coffre moved to the top group, 2.0.0-beta2).
        item { SettingsGlassTitle(stringResource(R.string.dspb_set_sec_agent)) }
        item {
            SettingsGlassGroup {
                    // v22-mcp: no « Serveurs MCP » row (Connecteurs is the one entry point; searching « MCP » finds it).
                    // MCPX-A9 « Coffre » moved to the top group (2.0.0-beta2, lane v2h).
                    onOpenMemorySkills?.let { open ->
                        ListRow(
                            title = stringResource(R.string.v2b2_memory_skills),
                            icon = OutlawIcons.Brain,
                            onClick = open,
                            trailing = { Chevron() },
                        )
                        RowDivider()
                    }
                    val installedCount = state.installedDevStacks.count { it != DevStack.WEB }
                ListRow(
                    title = stringResource(R.string.settings_tools),
                    value = if (installedCount == 0) null else stringResource(R.string.d03_tools_subtitle, installedCount),
                    icon = OutlawIcons.Code,
                    onClick = { page = SettingsPage.DEVTOOLS },
                    trailing = { Chevron() },
                )
                // Onboarding V3 critic R2-S1: the way back to the battery exemption the mission sheet asks once (missions are
                // the agent's work, so it sits with the agent rows, under Outils).
                RowDivider()
                com.jarves.mh.ui.firstrun.BackgroundReliabilityRow()
            }
        }
        // LINUX — one row; the update offer is a badge, the Linux page carries it (§9). beta-4 F3 (CRITIC_COPY_R2 S-R2-2):
        // no « Linux » header over the one « Linux » row — the row names itself; the header's top gap stays.
        item {
            SettingsGlassGroup(Modifier.padding(top = Space.s5)) {
                    ListRow(
                        title = stringResource(R.string.d6_st_linux),
                        // 2.2 fix 2: one line — the base's full name lives on the Linux page; the row keeps its size.
                        icon = OutlawIcons.Terminal,
                        // DSP-B (§5/§9): the offer is a badge on this row; the Linux page carries the update itself.
                        onClick = { page = SettingsPage.LINUX },
                        trailing = {
                            // 2.2 (Guest 11:28): no product or size in the row — the badge when an update waits, else nothing.
                            if (linuxUpgrade.cardVisible()) com.jarves.mh.ui.settings.LinuxUpdateBadge()
                            Chevron()
                        },
                    )
            }
        }
        // 2.2 (Guest 11:30 « Ça sert à quoi »): no « Réseau et données » section — data saving follows the network on its
        // own (metered = sobre), like the harnesses Outlaw drives.
        // APPARENCE — Thème, taille du texte, Langue (picker page).
        item { SettingsGlassTitle(stringResource(R.string.s4_sec_appearance_language)) }
        // 2.0.0-beta2 (Guest 08:21Z): theme previews, a text-size slider, glass effects as one picker row; the rule in the footer.
        item {
            SettingsGlassGroup {
                // OUTLAW 0.2.2 (Hark video 2 « Apparence »): a small preview of the thread above the theme and the text size.
                com.jarves.mh.ui.design.SettingsFilterHidden { com.jarves.mh.ui.settings.AppearanceBubblesPreview(grouped = false) }
                // 2.1 finesse: these three are not ListRows; the search shows them only for their own words.
                com.jarves.mh.ui.design.SettingsFilterGate(
                    stringResource(R.string.d6_st_theme), stringResource(R.string.theme_system),
                    stringResource(R.string.theme_light), stringResource(R.string.theme_dark),
                ) { com.jarves.mh.ui.settings.ThemePreviewPicker(state.themeMode, onSetThemeMode) }
                RowDivider(inset = false)
                // 0.2.5 item 6 (Guest Nov 6): the Hermes palettes as an option — Bleu NASA (default), Indigo, Violet.
                com.jarves.mh.ui.design.SettingsFilterGate(stringResource(R.string.v025_accent_title)) {
                    com.jarves.mh.ui.settings.AccentPickerRow()
                }
                RowDivider(inset = false)
                com.jarves.mh.ui.design.SettingsFilterGate(stringResource(R.string.d6_st_text_size)) {
                    com.jarves.mh.ui.settings.TextSizeSliderRow()
                }
                RowDivider(inset = false)
                // 0.2.5 item 6 (Hermes): the model and the tokens under each answer.
                val usageTitle = stringResource(R.string.v025_usage_setting)
                val usageCtx = androidx.compose.ui.platform.LocalContext.current
                ListRow(
                    title = usageTitle,
                    titleMaxLines = 2,
                    onClick = { com.jarves.mh.ui.theme.ChatDetails.setShowUsage(usageCtx, !com.jarves.mh.ui.theme.ChatDetails.showUsage) },
                    trailing = {
                        com.jarves.mh.ui.design.ios.OutlawSwitch(
                            checked = com.jarves.mh.ui.theme.ChatDetails.showUsage,
                            onCheckedChange = { com.jarves.mh.ui.theme.ChatDetails.setShowUsage(usageCtx, it) },
                            contentDescription = usageTitle,
                            modifier = Modifier.testTag(USAGE_SWITCH_TAG),
                        )
                    },
                )
                RowDivider(inset = false)
                // 0.2.5 item 6 (Hermes « conversation only »): a finished turn shows its answer, not its steps.
                val convTitle = stringResource(R.string.v025_conversation_only)
                ListRow(
                    title = convTitle,
                    titleMaxLines = 2,
                    onClick = { com.jarves.mh.ui.theme.ChatDetails.setConversationOnly(usageCtx, !com.jarves.mh.ui.theme.ChatDetails.conversationOnly) },
                    trailing = {
                        com.jarves.mh.ui.design.ios.OutlawSwitch(
                            checked = com.jarves.mh.ui.theme.ChatDetails.conversationOnly,
                            onCheckedChange = { com.jarves.mh.ui.theme.ChatDetails.setConversationOnly(usageCtx, it) },
                            contentDescription = convTitle,
                            modifier = Modifier.testTag(CONVERSATION_ONLY_SWITCH_TAG),
                        )
                    },
                )
            }
        }
        item {
                val currentLang = AppLanguage.fromCode(state.languageCode)
                val langSubtitle = if (currentLang == AppLanguage.SYSTEM) {
                    stringResource(R.string.language_system_default)
                } else {
                    "${currentLang.displayName} (${currentLang.nativeName})"
                }
            SettingsGlassGroup {
                ListRow(
                    title = stringResource(R.string.d6_st_app_language),
                    icon = OutlawIcons.Globe,
                    onClick = { page = SettingsPage.LANGUAGE },
                    trailing = {
                        RowValue(if (currentLang == AppLanguage.SYSTEM) stringResource(R.string.dspb_set_lang_auto) else currentLang.nativeName)
                        Chevron()
                    },
                )
            }
        }
        // STOCKAGE + À PROPOS — pushed pages.
        item { com.jarves.mh.ui.design.SettingsFilterHidden { Spacer(Modifier.height(Space.s5)) } }
        item {
            SettingsGlassGroup {
                ListRow(
                    title = stringResource(R.string.d6_st_storage),
                    icon = OutlawIcons.Trash,
                    onClick = { page = SettingsPage.STORAGE },
                    trailing = {
                        if (!busyRoot && state.diagnostics.runtimeCacheBytes > 0) RowValue(formatStorageBytes(state.diagnostics.runtimeCacheBytes))
                        Chevron()
                    },
                )
                RowDivider()
                ListRow(
                    title = stringResource(R.string.d6_st_about),
                    icon = OutlawIcons.InfoCircle,
                    onClick = { page = SettingsPage.ABOUT },
                    // 2.2 (Guest 11:28): the version is read inside « À propos », not on its row.
                    trailing = { Chevron() },
                )
            }
        }
        // Design loop r8 (judges r6b + r7b: the last group slid under the search with no foot): room for the search capsule
        // under the last group, so the page can end above it.
        item(key = "v027-search-foot") { Spacer(Modifier.height(SETTINGS_SEARCH_FOOT).testTag(SETTINGS_SEARCH_FOOT_TAG)) }
        // The search bar rises with the keyboard: the list keeps its last rows reachable above both (critic R1 S3).
        item(key = "search-ime") { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.ime)) }
    }
    }
}

/** DSP-B2: a pushed Réglages page — iOS back link « Réglages », large title, grouped background, shell tab bar kept. */
@Composable
private fun SettingsSubPage(
    title: String,
    onBack: () -> Unit,
    backLabel: String = stringResource(R.string.settings_title),
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    com.jarves.mh.ui.design.ios.LargeTitleScaffold(
        title = title,
        grouped = true,
        navigation = { com.jarves.mh.ui.engines.IosBackLink(backLabel, onBack = onBack) },
        content = content,
    )
}

/** DSP-B2: iOS section footer (footnote, secondary colour, inset like the cards' text). */
@Composable
private fun SettingsGlassFootnote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = OutlawTheme.colors.textSecondary,
        // 2.0.0-beta2: aligned with the cards' text column (it sat on the screen edge, outside the inset groups).
        modifier = Modifier.fillMaxWidth().padding(start = IosMetrics.layoutMargin + Space.s4, end = IosMetrics.layoutMargin + Space.s4, top = Space.s2, bottom = Space.s2),
    )
}

/** S4/DSP-B2: LazyColumn item indexes of the root sections (screenshots scroll to them; keep in step with the list above). */
internal object SettingsItems {
    const val ENGINES = 0
    const val APPROVALS = 0
    const val TOOLS = 0
    // 2.0.0-beta2 (lane v2h): + the top group item (Connecteurs, Coffre…) right after the identity cell.
    const val LINUX = 4
    // 2.2: « Réseau et données » removed (economy follows a metered network on its own).
    const val APPEARANCE = 6
    // 2.0.0-beta2: + the Apparence footer item.
    const val UPDATES = 10
    const val ADVANCED = 10
    const val STORAGE = 10
}


private enum class SettingsPage { MCP, HOOKS, APPROVALS, LINUX, DEVTOOLS, LANGUAGE, STORAGE, ABOUT, DIAGNOSTICS, VAULT, CONNECTORS, PLUGINS, SPENDING, ACCOUNT }
private enum class SettingsConfirm { CACHE, TERMINAL }

@Composable
private fun Chevron() {
    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(20.dp), tint = OutlawTheme.colors.textTertiary)
}

@Composable
private fun OpenIcon() {
    Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp), tint = OutlawTheme.colors.textTertiary)
}

private fun formatStorageBytes(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> "%.1f Go".format(bytes / 1_073_741_824.0)
    bytes >= 1_048_576L -> "%d Mo".format(bytes / 1_048_576L)
    bytes >= 1024L -> "%d ko".format(bytes / 1024L)
    else -> "$bytes o"
}

/** Text size follows Android's own setting; show what it looks like and where to change it. */
@Composable
internal fun TextSizePreview() {
    val c = OutlawTheme.colors
    val context = LocalContext.current
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    Column(Modifier.padding(Space.s4), verticalArrangement = Arrangement.spacedBy(Space.s3)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.d6_st_text_size), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = c.textPrimary, modifier = Modifier.weight(1f))
            RowValue("${(scale * 100).roundToInt()} %")
        }
        // UXA A4 (UX_CHAT #7): the bubble is marked as a sample — since the copy cut by its own words (« Aperçu du texte »),
        // so no separate « Aperçu » label above it (beta-4 F3: it said it twice).
        Surface(shape = Radius.shapeM, color = c.surfaceRaised, modifier = Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.d6_st_text_sample),
                style = MaterialTheme.typography.bodyLarge.forMessage(),
                color = c.textPrimary,
                modifier = Modifier.padding(horizontal = Space.s4, vertical = Space.s3),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.d6_st_text_size_desc), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.weight(1f))
            TextButton(
                onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS)) } },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.d6_st_text_size_change), color = c.textPrimary, fontWeight = FontWeight.SemiBold) }
        }
    }
}

/**
 * beta-4 F3: what Réglages' search also finds Connecteurs by (product names, the same in every locale). The copy cut
 * removed its subtitle « Mail, GitHub, Notion, Slack, MCP… », which the search used to match; these words are not drawn.
 */
internal const val CONNECTORS_SEARCH_TERMS = "MCP Gmail Mail GitHub Notion Slack"

internal val LICENCES = listOf(
    "Mobile Harness (base d’Outlaw)" to "MIT",
    "PRoot" to "GPL-2.0-or-later", // FIX128 (RV-ARCHH SHOULD-7): cli/cli.c « or (at your option) any later version »
    "talloc" to "LGPL-3.0",
    "libandroid-shmem" to "BSD-3-Clause",
    "Jetpack Compose, AndroidX" to "Apache-2.0",
    "Kotlin, kotlinx.coroutines" to "Apache-2.0",
    "Apache Commons Compress" to "Apache-2.0",
    // v24: Codex (skills, prompts, apply_patch) and TokenEconomizer (micro-skills, tool pruning, loop guard) are ported in.
    "OpenAI Codex" to "Apache-2.0",
    "Microsoft TokenEconomizer" to "Apache-2.0",
    // IH25 (RV-IH24 NIT): the optional engines named in THIRD_PARTY_NOTICES are listed here too (none is bundled).
    // IH26 (DR-IH25 NIT-2): in the order of the « Moteurs » screen — MausBot, Codync, Rakazo.
    "OpenMausBot (MausBot)" to "Apache-2.0",
    "Codync" to "Apache-2.0",
    // ENG-R: Outlaw only opens the person's own Rakazo server in a WebView; no Rakazo code is bundled.
    "Rakazo" to "Apache-2.0",
    "zstd-jni" to "BSD-2-Clause",
    "Inter, JetBrains Mono" to "OFL-1.1",
    // OBSIDIAN media bridge: mermaid.js ships in assets/mermaid to draw diagrams offline.
    "Mermaid" to "MIT",
)

/**
 * ARCH-H ARCH-6: the full licence texts shipped in assets/licenses, named under the list. The LGPL-3.0 (talloc)
 * only adds permissions to the GPL-3.0, so both texts ship.
 */
internal val LICENCE_TEXTS = listOf(
    "GPL-2.0" to "proot-GPL-2.0.txt",
    "GPL-3.0" to "gpl-3.0.txt",
    "LGPL-3.0" to "lgpl-3.0.txt",
    "Apache-2.0" to "Apache-2.0.txt",
    "BSD-3-Clause" to "libandroid-shmem-BSD-3-Clause.txt",
    "OFL-1.1" to "Inter-OFL.txt",
    "OFL-1.1 (Noto Sans Arabic)" to "NotoSansArabic-OFL.txt",
    "MIT" to "opencode-MIT.txt",
)

@Composable
private fun LicencesDialog(onDismiss: () -> Unit) {
    val c = OutlawTheme.colors
    SettingsGlassDialog(
        title = stringResource(R.string.d6_st_licences),
        dismissLabel = stringResource(R.string.d6_close),
        onDismiss = onDismiss,
    ) {
        SettingsGlassGroup {
            LICENCES.forEachIndexed { i, (name, licence) ->
                if (i > 0) RowDivider(inset = false)
                Row(Modifier.fillMaxWidth().padding(horizontal = Space.s4, vertical = Space.s3)) {
                    Text(name, style = MaterialTheme.typography.bodyMedium, color = c.textPrimary, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(Space.s3))
                    Text(licence, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                }
            }
            // LOGOS-1 / LOGOS2-d: the engine/provider logos are trademarks of their owners, shown only to name the
            // product; localized like the rest of the dialog.
            RowDivider(inset = false)
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.s4, vertical = Space.s3)) {
                Text(stringResource(R.string.licences_logos), style = MaterialTheme.typography.bodyMedium, color = c.textPrimary, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(Space.s3))
                Text(stringResource(R.string.licences_logos_kind), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
            }
        }
    }
}

@Composable
private fun DeveloperDiagnosticsContent(
    state: AppUiState,
    onRefresh: () -> Unit,
    onStopInactiveProcesses: () -> Unit,
    onClearRuntimeCache: () -> Unit,
) {
    val diagnostics = state.diagnostics
    val busy = state.isRunning || state.projectTerminalRunning || state.androidBuildRunning
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onRefresh, enabled = !diagnostics.loading) {
            if (diagnostics.loading) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            } else {
                Icon(OutlawIcons.RefreshCw, null, Modifier.size(17.dp))
            }
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.diagnostics_refresh))
        }
    }
    DiagnosticsCard(stringResource(R.string.diagnostics_memory)) {
        RuntimeInfoRow(stringResource(R.string.diagnostics_app_memory), formatDiagnosticBytes(diagnostics.appPssBytes))
        RuntimeInfoRow(
            stringResource(R.string.diagnostics_java_heap),
            "${formatDiagnosticBytes(diagnostics.javaHeapBytes)} / ${formatDiagnosticBytes(diagnostics.javaHeapMaxBytes)}",
        )
    }
    DiagnosticsCard(stringResource(R.string.diagnostics_processes)) {
        Text(
            if (diagnostics.activeProcesses.isEmpty()) stringResource(R.string.diagnostics_no_processes)
            else diagnostics.activeProcesses.joinToString(com.jarves.mh.ui.design.joinSeparator()),
            fontSize = TypeScale.labelMedium,
            color = if (diagnostics.activeProcesses.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = onStopInactiveProcesses, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.diagnostics_stop_inactive))
        }
    }
    DiagnosticsCard(stringResource(R.string.diagnostics_buffers)) {
        RuntimeInfoRow(stringResource(R.string.diagnostics_messages), diagnostics.messageCount.toString())
        RuntimeInfoRow(stringResource(R.string.diagnostics_live_activity), diagnostics.liveActivityCount.toString())
        RuntimeInfoRow(stringResource(R.string.diagnostics_terminal_buffer), formatDiagnosticBytes(diagnostics.terminalBufferBytes))
        RuntimeInfoRow(stringResource(R.string.diagnostics_build_log), formatDiagnosticBytes(diagnostics.buildLogBytes))
        RuntimeInfoRow(stringResource(R.string.diagnostics_logcat_lines), diagnostics.logcatLines.toString())
        RuntimeInfoRow(stringResource(R.string.diagnostics_file_entries), diagnostics.fileEntries.toString())
    }
    DiagnosticsCard(stringResource(R.string.diagnostics_runtime_cache)) {
        RuntimeInfoRow(stringResource(R.string.diagnostics_cached_output), formatDiagnosticBytes(diagnostics.runtimeCacheBytes))
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onClearRuntimeCache,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Outlined.DeleteSweep, null, Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Text(stringResource(R.string.diagnostics_clear_cache))
        }
        if (busy) {
            Text(
                stringResource(R.string.diagnostics_cache_disabled),
                fontSize = TypeScale.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    DiagnosticsCard(stringResource(R.string.diagnostics_recent_exit)) {
        Text(
            diagnostics.recentExit ?: stringResource(R.string.diagnostics_no_recent_exit),
            fontSize = TypeScale.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DiagnosticsCard(title: String, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = Radius.shapeM,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

private fun formatDiagnosticBytes(bytes: Long): String = when {
    bytes >= 1_048_576L -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1_024L -> "%.1f KB".format(bytes / 1_024.0)
    else -> "$bytes B"
}


private fun formatTransferSpeed(bytesPerSecond: Long): String = when {
    bytesPerSecond >= 1_048_576L -> "%.1f MB/s".format(bytesPerSecond / 1_048_576.0)
    else -> "%.0f KB/s".format(bytesPerSecond / 1_024.0)
}

private fun formatTransferEta(downloaded: Long, total: Long, bytesPerSecond: Long): String {
    val seconds = ((total - downloaded).coerceAtLeast(0L) / bytesPerSecond.coerceAtLeast(1L)).coerceAtLeast(1L)
    return if (seconds >= 60L) "${seconds / 60}m ${seconds % 60}s" else "${seconds}s"
}

/** One settings section: a flat list row (line icon, title, value) that expands in place. */

/** The app's one "selected" mark: an accent check (same as the model sheet). */
@Composable
private fun SelectionDot(selected: Boolean) {
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        if (selected) Icon(Icons.Outlined.Check, null, Modifier.size(20.dp), tint = OutlawTheme.colors.textPrimary)
    }
}

@Composable
private fun RuntimeInfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = TypeScale.labelMedium)
        Text(value, fontWeight = FontWeight.Medium, fontSize = TypeScale.labelMedium)
    }
}

@Composable
private fun DebugUpdateChannelSection(
    initialUrl: String,
    onSave: (String) -> Unit,
    onClear: () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var url by rememberSaveable(initialUrl) { mutableStateOf(initialUrl) }
    val isOverridden = initialUrl.isNotBlank()
    SettingsAccordion(
        title = stringResource(R.string.st_update_channel),
        subtitle = if (isOverridden) stringResource(R.string.st_update_channel_overridden) else stringResource(R.string.st_update_channel_default),
        icon = Icons.Outlined.SystemUpdate,
        expanded = expanded,
        onClick = { expanded = !expanded },
    ) {
        Spacer(Modifier.height(8.dp))
        OutlawTextField(
            value = url,
            onValueChange = { url = it },
            label = stringResource(R.string.st_manifest_url),
            placeholder = "https://example.com/update.json",
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PrimaryButton(
                text = if (isOverridden) stringResource(R.string.st_replace) else stringResource(R.string.st_use_and_check),
                onClick = { onSave(url) },
                enabled = url.startsWith("https://"),
                modifier = Modifier.weight(1f),
            )
            SecondaryButton(
                text = stringResource(R.string.st_reset),
                onClick = onClear,
                enabled = isOverridden,
                modifier = Modifier.weight(1f),
            )
        }
        if (isOverridden) {
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.st_current_url, initialUrl),
                fontSize = TypeScale.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}


@Composable
private fun OpenCodeSettingsRow(state: AppUiState, onInstall: () -> Unit, onRemove: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = com.jarves.mh.ui.design.Space.s3)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.hci_opencode_settings_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    if (state.openCodeInstalled) stringResource(R.string.engine_state_installed)
                    else stringResource(R.string.hci_opencode_settings_missing),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when {
                state.openCodeInstalling -> Text(
                    "${(state.openCodeInstallProgress * 100).toInt()}%",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                state.openCodeInstalled && state.openCodeUpdateVersion != null -> OutlinedButton(onClick = onInstall) {
                    Text(stringResource(R.string.hci_opencode_update_available))
                }
                state.openCodeInstalled -> TextButton(onClick = onRemove) {
                    Text(stringResource(R.string.hci_opencode_remove), color = MaterialTheme.colorScheme.error)
                }
                else -> OutlinedButton(onClick = onInstall) { Text(stringResource(R.string.action_add)) }
            }
        }
        if (state.openCodeInstalling) {
            Spacer(Modifier.height(com.jarves.mh.ui.design.Space.s2))
            com.jarves.mh.ui.design.OutlawProgressBar(state.openCodeInstallProgress, fill = com.jarves.mh.ui.theme.OutlawTheme.colors.accent) // DRFIX6 N2
        }
        state.openCodeInstallMessage?.takeIf { !state.openCodeInstalling }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
    }
}

/** Kept for the debug-only update-channel override (About › Mises à jour); no accordion on any production row. */
@Composable
private fun SettingsAccordion(
    title: String,
    subtitle: String,
    icon: ImageVector,
    expanded: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth()) {
        ListRow(
            title = title,
            value = subtitle,
            icon = icon,
            titleMaxLines = 2,
            onClick = onClick,
            trailing = {
                Icon(
                    if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                    if (expanded) stringResource(R.string.st_collapse) else stringResource(R.string.st_expand),
                    tint = c.textTertiary,
                )
            },
        )
        AnimatedVisibility(expanded) {
            Column(
                Modifier.fillMaxWidth().padding(start = 52.dp, end = Space.s4, bottom = Space.s4),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) { content() }
        }
        HorizontalDivider(Modifier.padding(start = 52.dp), thickness = 1.dp, color = c.border)
    }
}

/** 0.2.5 item 6: « Modèle et jetons sous les réponses ». */
const val USAGE_SWITCH_TAG = "v025-usage-switch"
const val CONVERSATION_ONLY_SWITCH_TAG = "v025-conversation-only-switch"

/** Design loop r8: the space under Réglages' last group, the search capsule's height plus its margins. */
internal val SETTINGS_SEARCH_FOOT = 72.dp
const val SETTINGS_SEARCH_FOOT_TAG = "v027-settings-search-foot"
