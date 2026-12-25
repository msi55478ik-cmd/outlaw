package com.jarves.mh.ui.engines


import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import com.jarves.mh.ui.design.TypeScale
import com.jarves.mh.ui.design.Radius
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.ui.design.DisplayTextStyle
import com.jarves.mh.ui.design.Space
import androidx.compose.foundation.layout.statusBarsPadding
import com.jarves.mh.data.ApiKeyInfo
import com.jarves.mh.model.AgentKind
import com.jarves.mh.runtime.acp.isAcp
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.defaultDshApiForProvider
import com.jarves.mh.model.inferredDshApiForUrl
import com.jarves.mh.network.ConnectionValidation
import com.jarves.mh.network.DiscoveredModel
import com.jarves.mh.network.ModelDiscoveryResult
import com.jarves.mh.runtime.AntigravityAuthStatus
import kotlinx.coroutines.launch
import com.jarves.mh.ui.design.byteSizeLabel

import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import com.jarves.mh.ui.*
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.SecondaryButton


/**
 * Lane S1 « Moteurs »: the one list of engines Outlaw codes with (the native « Outlaw » harness, Antigravity, Claude Code,
 * DeepSeek, OpenCode, Cursor, Copilot). Each row reads its state from the existing controllers (installed, pinned version,
 * connected / to connect, update offered); opening a row shows that engine's own sign-in, update and « Utiliser ce moteur ».
 * Replaces the upstream Agent screen (segmented 3-way selector) — the controllers and auth code underneath are unchanged.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnginesScreen(
    state: AppUiState,
    onSaveProvider: (ProviderProfile, String) -> Unit,
    onDiscoverModels: suspend (ProviderProfile, String) -> ModelDiscoveryResult,
    onValidateProvider: suspend (ProviderProfile, String, List<DiscoveredModel>) -> ConnectionValidation,
    onPing: () -> Unit,
    getSavedApiKey: (ProviderKind) -> String,
    getSavedApiKeys: (ProviderKind) -> List<ApiKeyInfo>,
    onAddApiKey: (ProviderKind, String, String) -> List<ApiKeyInfo>,
    onActivateApiKey: (ProviderKind, String) -> List<ApiKeyInfo>,
    onRemoveApiKey: (ProviderKind, String) -> List<ApiKeyInfo>,
    onSelectAgent: (AgentKind) -> Unit = {},
    onInstallAgent: (AgentKind) -> Unit = {},
    onCheckAgentUpdates: () -> Unit = {},
    onUpdateAgent: (AgentKind) -> Unit = {},
    onRollbackAgent: (AgentKind) -> Unit = {},
    onUpdateAllAgents: () -> Unit = {},
    onStartAntigravityLogin: () -> Unit = {},
    onSubmitAntigravityCode: (String) -> Unit = {},
    onLogoutAntigravity: () -> Unit = {},
    /** FL5: "Changer de compte" on Google's account refusal. */
    onSwitchAntigravityAccount: (() -> Unit)? = null,
    onSkipAntigravityAccountCheck: (() -> Unit)? = null,
    /** FL6: the Gemini key fallback (collapsed under the Google sign-in). */
    agyKeyActions: AgyKeyActions = AgyKeyActions(),
    onRefreshAntigravityModels: () -> Unit = {},
    onSetAntigravityModel: (String) -> Unit = {},
    onSetAntigravityEffort: (String) -> Unit = {},
    /** P2 (RV-P M2): agy's mode / vérification inside the one picker opened from Moteurs' « Modèle » rows. */
    onSetAntigravityMode: (com.jarves.mh.harness.AgyMode) -> Unit = {},
    onSetVerify: (Boolean) -> Unit = {},
    onSetVerifyCommand: (String) -> Unit = {},
    onSetAutoReview: (Boolean) -> Unit = {},
    /** P2: the picker's provider actions (setProviderModel, refreshProviderModels). */
    pickerActions: com.jarves.mh.ui.picker.PickerActions = com.jarves.mh.ui.picker.PickerActions(),
    /** 0.4 D8: the opt-in Ubuntu 24.04 move (L6), shown on top while offered, running or with a result. */
    linuxUpgrade: LinuxUpgradeState = LinuxUpgradeState(),
    onUpgradeLinux: () -> Unit = {},
    onDismissLinuxUpgrade: () -> Unit = {},
    /** L6: sign-in of the ACP engines (Cursor, Copilot). */
    acpAuth: AcpAuthActions = AcpAuthActions(),
    /** H1b: the « Outlaw » engine's API keys (its own key store). */
    outlawKeys: OutlawKeyActions = OutlawKeyActions(),
    /** S1: OpenCode Web install / update / remove (RuntimeToolsController underneath). */
    openCode: OpenCodeEngineActions = OpenCodeEngineActions(),
    /** S1: Claude Code / DeepSeek have a credential saved in their provider profile (the row's « Connecté »). */
    providerConfigured: (AgentKind) -> Boolean = { false },
    /** Review shots: false shows the list with every engine closed. */
    initiallyOpen: Boolean = false,
    /** 0.2.2 n°3: the page draws its own back link (one top bar): « ‹ Retour » on the list, « ‹ Moteurs » on an engine. */
    onBack: (() -> Unit)? = null,
    /** H6b: « Autonomie » (power blockers, tâches planifiées); hidden unless the app passes it. */
    autonomy: OutlawAutonomyUi = OutlawAutonomyUi(),
    /** ENG-M: « Moteurs expérimentaux » (MausBot, « Ouvrir OpenBot »); hidden unless the app passes it. */
    experimental: ExperimentalEnginesUi? = null,
    /** UXV1: the engine page to open first (the Agents tab's rows open one engine directly); null = the list. */
    initialEngine: EngineId? = null,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var selectedKind by rememberSaveable(state.provider.kind) { mutableStateOf(state.provider.kind) }
    val selectedProviderTitle = stringResource(selectedKind.titleRes())
    val selectedProviderVerifiedMessage = stringResource(
        R.string.agent_connection_verified,
        selectedProviderTitle,
    )
    val verifiedStatusLabel = stringResource(R.string.agent_status_verified)
    var baseUrl by rememberSaveable(state.provider.baseUrl) { mutableStateOf(state.provider.baseUrl) }
    var model by rememberSaveable(state.provider.model) { mutableStateOf(state.provider.model) }
    var dshApi by rememberSaveable(state.provider.dshApi) { mutableStateOf(state.provider.dshApi) }
    var openRouterProviderOrder by rememberSaveable(state.provider.openRouterProviderOrder) {
        mutableStateOf(state.provider.openRouterProviderOrder)
    }
    var openRouterAllowFallbacks by rememberSaveable(state.provider.openRouterAllowFallbacks) {
        mutableStateOf(state.provider.openRouterAllowFallbacks)
    }
    var apiKey by rememberSaveable(selectedKind) { mutableStateOf(getSavedApiKey(selectedKind)) }
    // F8: Claude's sign-in on the phone; the list below reloads once its token is saved.
    val claudeSignInFlow = remember { com.jarves.mh.ui.ClaudeSignInHub.current?.state ?: kotlinx.coroutines.flow.MutableStateFlow(com.jarves.mh.runtime.ClaudeSignInState.Idle) }
    val claudeSignIn by claudeSignInFlow.collectAsState()
    var savedKeys by remember(selectedKind, state.activeApiKeyName, claudeSignIn == com.jarves.mh.runtime.ClaudeSignInState.Done) {
        mutableStateOf(getSavedApiKeys(selectedKind))
    }
    var newKeyName by rememberSaveable(selectedKind) { mutableStateOf("") }
    var newApiKey by rememberSaveable(selectedKind) { mutableStateOf("") }
    var newKeyVisible by rememberSaveable(selectedKind, savedKeys.isEmpty()) { mutableStateOf(savedKeys.isEmpty()) }
    var models by remember(selectedKind, baseUrl) { mutableStateOf(state.discoveredModels[selectedKind].orEmpty()) }
    var modelSearch by rememberSaveable(selectedKind) { mutableStateOf("") }
    var showModelPicker by rememberSaveable { mutableStateOf(false) }
    var isDiscovering by remember { mutableStateOf(false) }
    var isValidating by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusOk by remember { mutableStateOf(false) }
    var statusProviderMessage by remember { mutableStateOf<String?>(null) }
    var keyConnectionStatuses by remember(selectedKind) {
        mutableStateOf<Map<String, KeyConnectionStatus>>(emptyMap())
    }
    // Antigravity model sheet state
    var antigravitySearch by rememberSaveable { mutableStateOf("") }
    var antigravityCode by rememberSaveable { mutableStateOf("") }

    val filteredModels = remember(models, modelSearch) {
        val q = modelSearch.trim()
        if (q.isBlank()) models else models.filter {
            it.id.contains(q, true) || it.displayName.contains(q, true)
        }
    }

    // Fork: no hard-coded fallback. The list is the live `agy models` result for the
    // signed-in account (persisted between launches), or an explicit loading / retry state.
    val antigravityModelList = state.antigravityModels

    val filteredAntigravityModels = remember(antigravityModelList, antigravitySearch) {
        val q = antigravitySearch.trim()
        if (q.isBlank()) antigravityModelList
        else antigravityModelList.filter {
            it.contains(q, true) || formatAntigravityModelName(it).contains(q, true)
        }
    }

    fun discoverModels() {
        val effectiveKey = apiKey.trim().ifBlank { newApiKey.trim() }
        val supportsPublicDiscovery = selectedKind == ProviderKind.LLM_ROUTER ||
            selectedKind == ProviderKind.OPENCODE_ZEN ||
            selectedKind == ProviderKind.CUSTOM // self-hosted servers often need no key
        if (effectiveKey.isBlank() && !supportsPublicDiscovery) {
            status = context.getString(R.string.st_discover_need_key)
            statusOk = false
            statusProviderMessage = null
            newKeyVisible = true
            showModelPicker = true
            return
        }
        scope.launch {
            isDiscovering = true
            status = context.getString(R.string.st_discovering_models_from, context.getString(selectedKind.titleRes()))
            statusOk = true
            statusProviderMessage = null
            val kind = selectedKind
            val url = if (kind.fixedBaseUrl) kind.defaultBaseUrl else baseUrl.trim()
            val profile = ProviderProfile(
                kind,
                url,
                model.trim(),
                dshApi = dshApi,
                openRouterProviderOrder = openRouterProviderOrder,
                openRouterAllowFallbacks = openRouterAllowFallbacks,
            )
            when (val result = onDiscoverModels(profile, effectiveKey)) {
                is ModelDiscoveryResult.Success -> {
                    models = result.models
                    if (apiKey.isBlank() && newApiKey.isNotBlank()) {
                        val keyName = newKeyName.trim().ifBlank { context.getString(R.string.st_key_default_name, context.getString(kind.titleRes())) }
                        savedKeys = onAddApiKey(kind, keyName, newApiKey.trim())
                        apiKey = getSavedApiKey(kind)
                        newKeyName = ""
                        newApiKey = ""
                        newKeyVisible = false
                    }
                    status = context.getString(R.string.st_discovered_models_from, result.models.size)
                    statusOk = true
                    statusProviderMessage = null
                    showModelPicker = true
                }
                is ModelDiscoveryResult.Failure -> {
                    status = result.message
                    statusOk = false
                    statusProviderMessage = result.providerMessage
                }
            }
            isDiscovering = false
        }
    }

    val rows = buildEngineRows(
        EngineInputs(
            state = state,
            acp = acpAuth.state,
            acpHasToken = acpAuth.hasToken,
            outlawKeys = outlawKeys.keys,
            outlawSharedGemini = outlawKeys.sharedGemini,
            providerConfigured = providerConfigured,
        ),
    )
    if (showModelPicker) {
        // P2 (RV-P M2): Moteurs' « Modèle » rows (agy and provider) open the one model picker — no second chooser.
        val pickerState = com.jarves.mh.ui.picker.buildPickerState(com.jarves.mh.ui.picker.pickerInputsFor(state, rows, outlawKeys.keys, outlawKeys.sharedGemini))
        val agySheetState = com.jarves.mh.ui.agySheetStateOf(state)
        com.jarves.mh.ui.picker.ModelPickerSheet(
            state = pickerState,
            actions = com.jarves.mh.ui.picker.PickerActions(
                onUseEngine = { id -> id.agent?.let(onSelectAgent) },
                onOpenEngine = { showModelPicker = false },
                onSelectProviderModel = { id -> if (selectedKind == state.provider.kind) model = id; pickerActions.onSelectProviderModel(id) },
                onRefreshProviderModels = pickerActions.onRefreshProviderModels ?: { discoverModels() },
            ),
            onDismiss = { showModelPicker = false },
            antigravityModels = { close ->
                com.jarves.mh.ui.AgyModelList(
                    agySheetState,
                    onSelectModel = { onSetAntigravityModel(it); close() },
                    onRefresh = onRefreshAntigravityModels,
                    onStartSignIn = { showModelPicker = false; onStartAntigravityLogin() },
                )
            },
        ) { openModels ->
            com.jarves.mh.ui.ModelSheetContent(
                agySheetState,
                onSelectModel = onSetAntigravityModel,
                onSelectEffort = onSetAntigravityEffort,
                onSetMode = onSetAntigravityMode,
                onRefresh = onRefreshAntigravityModels,
                onSetVerify = onSetVerify,
                onSetVerifyCommand = onSetVerifyCommand,
                onStartSignIn = { showModelPicker = false; onStartAntigravityLogin() },
                onSetAutoReview = onSetAutoReview,
                onOpenModels = openModels,
            )
        }
    }
    // One engine open at a time; the engine new chats run on is open first.
    var openEngine by rememberSaveable { mutableStateOf(initialEngine ?: if (initiallyOpen) EngineId.of(state.agentKind) else null) }

    val detailRow = openEngine?.let { id -> rows.firstOrNull { it.id == id } }
    // DSP-B (LAYOUT_PLAN §4): an engine opens as a pushed page (« ‹ Moteurs »), never as an inline accordion.
    androidx.activity.compose.BackHandler(enabled = detailRow != null) { openEngine = null }
    val enginesTitle = stringResource(R.string.engines_title)
    com.jarves.mh.ui.design.ios.LargeTitleScaffold(
        title = detailRow?.id?.brand ?: enginesTitle,
        modifier = Modifier.imePadding(),
        grouped = true,
        navigation = when {
            detailRow != null -> ({ IosBackLink(enginesTitle) { openEngine = null } })
            onBack != null -> ({ IosBackLink(stringResource(R.string.d6_back), description = stringResource(R.string.n_back_poste), onBack = onBack) })
            else -> null
        },
        actions = {
            if (detailRow == null) {
                EnginesMoreMenu(
                    checking = state.agentUpdatesChecking,
                    onCheckUpdates = { onCheckAgentUpdates(); openCode.onCheckUpdate() },
                )
            } else {
                // 0.2.2 n°3: « Revenir à la version précédente » under ⋯ (Guest's screenshot), only when a previous build is kept.
                val agent = detailRow.id.agent
                val canRollback = detailRow.rollback && detailRow.installed && !detailRow.updating && agent != null &&
                    state.agentUpdating == null && state.agentInstalling == null && !(detailRow.active && state.agentBusy)
                EngineMoreMenu(onRollback = if (canRollback && agent != null) ({ onRollbackAgent(agent) }) else null)
            }
        },
    ) {
        if (detailRow == null) {
            // 2.2 (DUPLICATES #21): one list; the active engine wears its badge there — no « Moteur actif » double.
            // 0.2.1: two or more engines have an update: one tap updates them all, one after the other.
            val updatable = rows.count { it.updateTo != null && it.installed && it.id.agent != null }
            if (updatable >= 2) {
                item(key = "engines_update_all") {
                    val busy = state.agentUpdating != null || state.agentInstalling != null || state.agentBusy
                    androidx.compose.material3.TextButton(
                        onClick = onUpdateAllAgents,
                        enabled = !busy,
                        modifier = Modifier
                            .padding(horizontal = com.jarves.mh.ui.design.ios.IosMetrics.layoutMargin)
                            .heightIn(min = 48.dp)
                            .testTag(ENGINES_UPDATE_ALL_TAG),
                    ) {
                        Text(stringResource(R.string.v021_update_all), color = com.jarves.mh.ui.theme.OutlawTheme.colors.accentText, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            item(key = "engines_all") {
                com.jarves.mh.ui.design.ios.InsetGroupedSection(
                    header = stringResource(R.string.dspb_engines_all),
                ) {
                    rows.forEachIndexed { i, row ->
                        EngineListRow(row = row, divider = i < rows.lastIndex, onClick = { openEngine = row.id })
                    }
                }
            }
            if (experimental != null) item(key = "engines_experimental") { ExperimentalEnginesSection(experimental) }
        } else {
            val row = detailRow
            item(key = "engine_detail_" + row.id.name) {
                Column {
                    EngineDetail(
                            row = row,
                            state = state,
                            onInstall = { row.id.agent?.let(onInstallAgent) ?: openCode.onInstall() },
                            onUpdate = { row.id.agent?.let(onUpdateAgent) ?: openCode.onInstall() },
                            onCheck = { onCheckAgentUpdates(); openCode.onCheckUpdate() },
                            onUse = { row.id.agent?.let(onSelectAgent) },
                        ) {
                            when (row.id) {
                                EngineId.OUTLAW -> {
                                    OutlawKeysCard(outlawKeys)
                                    if (autonomy.visible) {
                                        Spacer(Modifier.height(Space.s3))
                                        OutlawAutonomyCard(autonomy)
                                    }
                                }
                                EngineId.CURSOR, EngineId.COPILOT, EngineId.CODEX -> if (row.installed) AcpAuthCard(checkNotNull(row.id.agent), acpAuth)
                                EngineId.HERMES, EngineId.OPENCLAW, EngineId.GEMINI_CLI -> AcpKeyCard(checkNotNull(row.id.agent), acpAuth)
                                EngineId.OPENCODE -> OpenCodeEngineSection(state, openCode)
                                EngineId.ANTIGRAVITY -> if (row.installed) {
                                    // AGY-FIX's 403 card first: « Vérifier mon compte » / « Utiliser une clé API Gemini ».
                                    val block = state.antigravityAccountBlock
                                    if (block != null && !state.agyKey.active && state.apiPingStatus != ApiPingStatus.PINGING) {
                                        // S1b (RV-S1 MUST 1): the key field and the Google sign-in live in Antigravity's own section, drawn
                                        // only while it is the engine in use (its model/effort/test act on the current engine). So from a row
                                        // NOT in use, each action first makes Antigravity the engine (that opens its section), then acts:
                                        // the key field / the sign-in URL + code are on screen. The view model refuses to sign out if the
                                        // switch was refused (a turn still running), so the person is never signed out with nothing to finish.
                                        val useAntigravityFirst = { if (!row.active) onSelectAgent(AgentKind.ANTIGRAVITY) }
                                        AccountBlockCard(
                                            block,
                                            onSwitchAccount = onSwitchAntigravityAccount?.let { switchAccount -> { useAntigravityFirst(); switchAccount() } },
                                            onRetry = if (row.active) onPing else null,
                                            logCard = "engines_account_block",
                                            onUseKey = { useAntigravityFirst(); agyKeyActions.onExpand(true) },
                                        )
                                        Spacer(Modifier.height(Space.s3))
                                    }
                                    if (row.active) {
                                        AntigravityEngineSection(
                                            state = state,
                                            code = antigravityCode,
                                            onCode = { antigravityCode = it },
                                            onStartLogin = onStartAntigravityLogin,
                                            onSubmitCode = { onSubmitAntigravityCode(antigravityCode); antigravityCode = "" },
                                            onLogout = onLogoutAntigravity,
                                            onSwitchAccount = onSwitchAntigravityAccount,
                                            onSkipAccountCheck = onSkipAntigravityAccountCheck,
                                            onRefreshModels = onRefreshAntigravityModels,
                                            onOpenModelSheet = { showModelPicker = true },
                                            onSetEffort = onSetAntigravityEffort,
                                            onTest = onPing,
                                            keyActions = agyKeyActions,
                                            accountBlockOnTop = true,
                                        )
                                    }
                                }
                                EngineId.CLAUDE_CODE, EngineId.DEEPSEEK -> if (row.installed && row.active) {
                                    ProviderEngineSection(
                                        onTest = onPing,
                                        claudeSignIn = claudeSignIn,
                                        onClaudeSignIn = { com.jarves.mh.ui.ClaudeSignInHub.current?.start() },
                                        onClaudeCode = { code -> com.jarves.mh.ui.ClaudeSignInHub.current?.submitCode(code) },
                                        onClaudeSignInDismiss = { com.jarves.mh.ui.ClaudeSignInHub.current?.cancel() },
                                        state = state,
                                        selectedKind = selectedKind,
                                        baseUrl = baseUrl,
                                        model = model,
                                        dshApi = dshApi,
                                        openRouterProviderOrder = openRouterProviderOrder,
                                        openRouterAllowFallbacks = openRouterAllowFallbacks,
                                        apiKey = apiKey,
                                        models = models,
                                        isDiscovering = isDiscovering,
                                        isValidating = isValidating,
                                        status = status,
                                        statusOk = statusOk,
                                        statusProviderMessage = statusProviderMessage,
                                        keyConnectionStatuses = keyConnectionStatuses,
                                        savedKeys = savedKeys,
                                        newKeyName = newKeyName,
                                        newApiKey = newApiKey,
                                        newKeyVisible = newKeyVisible,
                                        onProvider = { kind ->
                                            selectedKind = kind
                                            baseUrl = kind.defaultBaseUrl
                                            model = kind.defaultModel
                                            dshApi = defaultDshApiForProvider(kind)
                                            openRouterProviderOrder = ""
                                            openRouterAllowFallbacks = true
                                            models = emptyList()
                                            modelSearch = ""
                                            showModelPicker = false
                                            newKeyName = ""
                                            newApiKey = ""
                                            status = null
                                            statusProviderMessage = null
                                        },
                                        onBaseUrl = {
                                            baseUrl = it
                                            if (state.agentKind == AgentKind.DEEPSEEK_HARNESS && selectedKind == ProviderKind.CUSTOM) {
                                                dshApi = inferredDshApiForUrl(it)
                                            }
                                            models = emptyList()
                                            status = null
                                            statusProviderMessage = null
                                            keyConnectionStatuses = emptyMap()
                                        },
                                        onModel = { model = it; status = null; statusProviderMessage = null; keyConnectionStatuses = emptyMap() },
                                        onDshApi = { dshApi = it; status = null; statusProviderMessage = null; keyConnectionStatuses = emptyMap() },
                                        onOpenRouterProviderOrder = {
                                            openRouterProviderOrder = it
                                            status = null
                                            statusProviderMessage = null
                                            keyConnectionStatuses = emptyMap()
                                        },
                                        onOpenRouterAllowFallbacks = {
                                            openRouterAllowFallbacks = it
                                            status = null
                                            statusProviderMessage = null
                                            keyConnectionStatuses = emptyMap()
                                        },
                                        onNewKeyName = { newKeyName = it },
                                        onNewApiKey = { newApiKey = it },
                                        onToggleNewKey = { newKeyVisible = !newKeyVisible },
                                        onAddKey = {
                                            savedKeys = onAddApiKey(selectedKind, newKeyName, newApiKey.trim())
                                            newKeyName = ""
                                            newApiKey = ""
                                            apiKey = getSavedApiKey(selectedKind)
                                            status = context.getString(R.string.st_api_key_added_for, context.getString(selectedKind.titleRes()))
                                            statusOk = true
                                        },
                                        onActivateKey = { keyId ->
                                            savedKeys = onActivateApiKey(selectedKind, keyId)
                                            apiKey = getSavedApiKey(selectedKind)
                                            status = context.getString(R.string.st_active_key_changed_for)
                                            statusOk = true
                                        },
                                        onRemoveKey = { keyId ->
                                            savedKeys = onRemoveApiKey(selectedKind, keyId)
                                            apiKey = getSavedApiKey(selectedKind)
                                            keyConnectionStatuses = keyConnectionStatuses - keyId
                                            status = context.getString(R.string.st_api_key_removed_from, context.getString(selectedKind.titleRes()))
                                            statusOk = true
                                        },
                                        onOpenModelSheet = {
                                            showModelPicker = true
                                        },
                                        onDiscover = ::discoverModels,
                                        onValidate = {
                                            scope.launch {
                                                isValidating = true
                                                val activeKeyId = savedKeys.firstOrNull { it.isActive }?.id
                                                if (activeKeyId != null) {
                                                    keyConnectionStatuses = keyConnectionStatuses +
                                                        (activeKeyId to KeyConnectionStatus(context.getString(R.string.st_checking_connection)))
                                                    status = null
                                                } else {
                                                    status = context.getString(R.string.st_checking_connection)
                                                    statusOk = true
                                                }
                                                val kind = selectedKind
                                                val url = if (kind.fixedBaseUrl) kind.defaultBaseUrl else baseUrl.trim()
                                                val profile = ProviderProfile(
                                                    kind,
                                                    url,
                                                    model.trim(),
                                                    dshApi = dshApi,
                                                    openRouterProviderOrder = openRouterProviderOrder,
                                                    openRouterAllowFallbacks = openRouterAllowFallbacks,
                                                )
                                                if (kind == ProviderKind.CLAUDE) {
                                                    onSaveProvider(profile, apiKey.trim())
                                                    status = context.getString(R.string.st_claude_token_saved_status)
                                                    statusOk = true
                                                    activeKeyId?.let {
                                                        keyConnectionStatuses = keyConnectionStatuses +
                                                            (it to KeyConnectionStatus(context.getString(R.string.st_subscription_token_saved), true, label = context.getString(R.string.st_saved)))
                                                    }
                                                } else when (val result = onValidateProvider(profile, apiKey.trim(), models)) {
                                                    is ConnectionValidation.Success -> {
                                                        onSaveProvider(profile, apiKey.trim())
                                                        if (activeKeyId != null) {
                                                            keyConnectionStatuses = keyConnectionStatuses +
                                                                (activeKeyId to KeyConnectionStatus(selectedProviderVerifiedMessage, true, label = verifiedStatusLabel))
                                                        } else {
                                                            status = selectedProviderVerifiedMessage
                                                            statusOk = true
                                                        }
                                                    }
                                                    is ConnectionValidation.Failure -> {
                                                        if (activeKeyId != null) {
                                                            keyConnectionStatuses = keyConnectionStatuses +
                                                                (activeKeyId to KeyConnectionStatus(result.message, false, result.providerMessage, result.label))
                                                        } else {
                                                            status = result.message
                                                            statusOk = false
                                                            statusProviderMessage = result.providerMessage
                                                        }
                                                    }
                                                }
                                                isValidating = false
                                            }
                                        },
                                    )
                                }
                            }
                        }
                }
            }
        }
    }
}
