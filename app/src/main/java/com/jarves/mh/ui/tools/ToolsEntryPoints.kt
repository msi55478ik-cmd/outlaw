package com.jarves.mh.ui.tools

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jarves.mh.tools.ApprovalDecision
import com.jarves.mh.tools.GitFileChange
import com.jarves.mh.tools.GitRepository
import com.jarves.mh.tools.HookRule
import com.jarves.mh.tools.HooksRepository
import com.jarves.mh.tools.McpRepository
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTestResult
import com.jarves.mh.tools.valueOrNull
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.voice.voiceApprovalTarget
import kotlinx.coroutines.launch

/*
 * ENTRY POINTS for the 0.4 tools UI (lane D). Lane L provides the backends; the UI only sees the
 * interfaces in com.jarves.mh.tools.
 *
 * What lane L must provide (one CompositionLocalProvider around PocketDevApp's content):
 *
 *   CompositionLocalProvider(LocalToolsBackends provides ToolsBackends(
 *       mcp = viewModel.mcpRepository,                       // McpRepository (global, agy config)
 *       hooks = { projectPath -> viewModel.hooksFor(projectPath) },   // HooksRepository per project
 *       git = { projectPath -> viewModel.gitFor(projectPath) },       // GitRepository per project
 *   )) { ... }
 *
 * Until then every backend is null and the matching entries stay hidden (Settings › Outils rows,
 * the workspace ⋮ › Git item), so nothing dead is shown.
 *
 * Composables, stateful (collect the repository, run its suspend calls):
 *   McpRoute(repo: McpRepository, onBack: () -> Unit)
 *   HooksRoute(repo: HooksRepository, onBack: () -> Unit, projectName: String?)
 *   GitRoute(repo: GitRepository, onBack: () -> Unit, projectName: String?)
 *   PendingApprovals(repo: HooksRepository, modifier)   // for ChatScreen: inline cards above the composer
 * Stateless (state + callbacks; used by the routes and the screenshot tests):
 *   McpServersScreen, McpServerForm, HooksScreen, HookRuleForm, ApprovalCard, GitPanelScreen, GitDiffScreen.
 */

/** The backends the tools UI needs; null = feature not available (entry hidden). */
class ToolsBackends(
    val mcp: McpRepository? = null,
    val hooks: ((projectPath: String) -> HooksRepository?)? = null,
    val git: ((projectPath: String) -> GitRepository?)? = null,
    /** Lane S3b: the MCP servers of ONE project (`<project>/.outlaw/mcp.json`); keyed like [hooks]/[git]. */
    val projectMcp: ((projectPath: String) -> McpRepository?)? = null,
)

val LocalToolsBackends = staticCompositionLocalOf { ToolsBackends() }

/** MCP servers list + add/edit sheet, driven by [repo]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun McpRoute(repo: McpRepository, onBack: () -> Unit, projectName: String? = null) {
    val state by repo.state.collectAsState()
    val scope = rememberCoroutineScope()
    val tests = remember { mutableStateMapOf<String, McpTestResult>() }
    var editing by remember { mutableStateOf<McpServer?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(repo) { repo.list() }
    // MCP1: the built-in servers and remote presets belong to the global list only (not a project's).
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val builtinCtl = if (projectName == null) remember(app) { BuiltinMcpController(app, scope) } else null
    androidx.compose.runtime.LaunchedEffect(builtinCtl) { builtinCtl?.load() }
    // DSP-C2 §7: a row opens the server's page (Tester, Modifier, full error, Supprimer); the list keeps « + ».
    var openedId by rememberSaveable { mutableStateOf<String?>(null) }
    val opened = openedId?.let { id -> state.servers.firstOrNull { it.id == id } }
    if (opened != null) {
        BackHandler { openedId = null }
        val editable = projectName != null || opened.scope == com.jarves.mh.tools.McpScope.USER
        McpServerPage(
            server = opened,
            testing = opened.id in state.testing,
            lastTest = tests[opened.id],
            onBack = { openedId = null },
            onTest = { tests.remove(opened.id); scope.launch { tests[opened.id] = repo.test(opened.id) } },
            onEdit = if (editable) { { editing = opened } } else null,
            onDelete = if (editable) { { scope.launch { repo.remove(opened.id); openedId = null } } } else null,
        )
    } else {
    BackHandler(onBack = onBack)
    McpServersScreen(
        state = state,
        onBack = onBack,
        onAdd = { adding = true },
        onOpen = { openedId = it.id },
        onToggle = { s, on -> scope.launch { repo.setEnabled(s.id, on) } },
        onTest = { s -> tests.remove(s.id); scope.launch { tests[s.id] = repo.test(s.id) } },
        onRetry = { scope.launch { repo.list() } },
        lastTests = tests,
        projectName = projectName,
        builtins = builtinCtl?.ui?.value,
    )
    }
    if (adding || editing != null) {
        val current = editing
        ToolsSheet(onDismiss = { adding = false; editing = null }) {
            McpServerForm(
                initial = current,
                takenNames = state.servers.map { it.name }.toSet(),
                onSave = { draft ->
                    scope.launch {
                        val ok = if (current == null) repo.add(draft).valueOrNull() else repo.update(draft).valueOrNull()
                        if (ok != null) { adding = false; editing = null; tests.remove(ok.id) }
                    }
                },
                onCancel = { adding = false; editing = null },
                onDelete = current?.let { s -> { scope.launch { repo.remove(s.id); editing = null } } },
            )
        }
    }
}

/**
 * F2 (audit B #10: since Connecteurs replaced the MCP screen, Godot and Blender could be installed from nowhere and
 * the web search settings were unreachable): one section of the old « Outils » page on its own, opened from
 * Connecteurs › Applications locales — Blender (install, its tools switch, the Blender app's pairing), Godot (install),
 * or the built-in tools with the web search provider and key. The same controller and cards as before, nothing new.
 */
@Composable
fun LocalToolPage(section: McpSection, onBack: () -> Unit) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val ctl = remember(app) { BuiltinMcpController(app, scope) }
    androidx.compose.runtime.LaunchedEffect(ctl) { ctl.load() }
    BackHandler(onBack = onBack)
    McpServersScreen(
        state = com.jarves.mh.tools.McpListState(),
        onBack = onBack,
        onAdd = {},
        onOpen = {},
        onToggle = { _, _ -> },
        onTest = {},
        onRetry = {},
        builtins = ctl.ui.value,
        only = section,
    )
}

/** Hooks & approvals of one project, driven by [repo]. */
@Composable
fun HooksRoute(repo: HooksRepository, onBack: () -> Unit, projectName: String? = null) {
    val state by repo.state.collectAsState()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<HookRule?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    BackHandler(onBack = onBack)
    HooksScreen(
        state = state,
        onBack = onBack,
        onAddRule = { adding = true },
        onOpenRule = { editing = it },
        onToggleRule = { r, on -> scope.launch { repo.updateRule(r.copy(enabled = on)) } },
        onForget = { entry -> scope.launch { repo.forget(entry) } },
        // RV-S4 MUST-1: retry re-reads and re-applies the stored mode; it never writes one (a failed first load shows
        // approvalMode = false, which must never become an unconfirmed Auto in the one approvals store).
        onRetry = { scope.launch { repo.retry() } },
        projectName = projectName,
    )
    if (adding || editing != null) {
        val current = editing
        ToolsSheet(onDismiss = { adding = false; editing = null }) {
            HookRuleForm(
                initial = current,
                onSave = { rule ->
                    scope.launch {
                        val ok = if (current == null) repo.addRule(rule).valueOrNull() else repo.updateRule(rule).valueOrNull()
                        if (ok != null) { adding = false; editing = null }
                    }
                },
                onCancel = { adding = false; editing = null },
                onDelete = current?.let { r -> { scope.launch { repo.removeRule(r.id); editing = null } } },
            )
        }
    }
}

/** Git panel of one project, driven by [repo]; tap a file for its diff. */
@Composable
fun GitRoute(repo: GitRepository, onBack: () -> Unit, projectName: String? = null) {
    val state by repo.state.collectAsState()
    val scope = rememberCoroutineScope()
    var diffFor by remember { mutableStateOf<GitFileChange?>(null) }
    var diffText by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(repo) { repo.status(); repo.log() }
    val open = diffFor
    if (open != null) {
        BackHandler { diffFor = null }
        androidx.compose.runtime.LaunchedEffect(open) { diffText = null; diffText = repo.diff(open.path, open.staged).valueOrNull() ?: "" }
        GitDiffScreen(open, diffText, onClose = { diffFor = null })
        return
    }
    BackHandler(onBack = onBack)
    GitPanelScreen(
        state = state,
        onBack = onBack,
        onRefresh = { scope.launch { repo.status(); repo.log() } },
        onToggleStaged = { f -> scope.launch { if (f.staged) repo.unstage(listOf(f.path)) else repo.stage(listOf(f.path)) } },
        onStageAll = { scope.launch { repo.stage(state.status?.unstaged?.map { it.path }.orEmpty()) } },
        onUnstageAll = { scope.launch { repo.unstage(state.status?.staged?.map { it.path }.orEmpty()) } },
        onOpenDiff = { diffFor = it },
        onCommit = { msg -> scope.launch { repo.commit(msg); repo.log() } },
        onPull = { scope.launch { repo.pull().collect {} } },
        onPush = { scope.launch { repo.push().collect {} } },
        onDismissError = repo::dismissError,
        projectName = projectName,
    )
}

/** F5 (CRITIC_F5 M1): the « Trop tard » lines alone, above the composer once no card is waiting. */
@Composable
fun LateApprovals(repo: HooksRepository, modifier: Modifier = Modifier, horizontalPadding: androidx.compose.ui.unit.Dp = Space.screen) {
    val late by repo.lateApprovals.collectAsState()
    if (late.isEmpty()) return
    Column(modifier.fillMaxWidth().padding(horizontal = horizontalPadding), verticalArrangement = Arrangement.spacedBy(Space.s2)) {
        late.forEach { req -> com.jarves.mh.ui.f5.LateApprovalLine(req.summary.ifBlank { req.commandOrPath }, onDismiss = { repo.dismissLate(req.id) }) }
    }
}

/**
 * For ChatScreen (lane L): the approval cards waiting on [repo], newest last, to place just above the
 * composer. Answers go straight to the repository; the card greys out until the hook is released.
 */
@Composable
fun PendingApprovals(repo: HooksRepository, modifier: Modifier = Modifier, horizontalPadding: androidx.compose.ui.unit.Dp = Space.screen) {
    val pending by repo.pendingApprovals.collectAsState()
    val late by repo.lateApprovals.collectAsState()
    // OUTLAW 0.2.2 B: an answered card collapses to one grey line « Autorisé · … » until the next card (or 8 s).
    var done by remember { androidx.compose.runtime.mutableStateOf<Pair<com.jarves.mh.tools.ApprovalRequest, Boolean>?>(null) }
    androidx.compose.runtime.LaunchedEffect(done, pending) {
        val d = done ?: return@LaunchedEffect
        if (pending.any { it.id != d.first.id }) { done = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(8_000)
        done = null
    }
    if (pending.isEmpty() && late.isEmpty() && done == null) return
    val scope = rememberCoroutineScope()
    val busy = remember { mutableStateMapOf<String, Boolean>() }
    Column(modifier.fillMaxWidth().padding(horizontal = horizontalPadding), verticalArrangement = Arrangement.spacedBy(Space.s2)) {
        // F5 (AUDIT A P1 #24): an « Autoriser » that came too late is said, not cleared like a success.
        late.forEach { req -> com.jarves.mh.ui.f5.LateApprovalLine(req.summary.ifBlank { req.commandOrPath }, onDismiss = { repo.dismissLate(req.id) }) }
        done?.takeIf { (r, _) -> pending.none { it.id == r.id } }?.let { (r, allowed) ->
            val line = com.jarves.mh.ui.approval.ApprovalSentence.of(r.tool, r.kind, r.commandOrPath, r.projectId, false)
            com.jarves.mh.ui.approval.ApprovalCardV022(line, onAllow = {}, onRefuse = {}, answered = allowed)
        }
        pending.forEach { req ->
            val historyDir = androidx.compose.ui.platform.LocalContext.current.filesDir
            val historyWhat = com.jarves.mh.ui.approval.approvalTitle(com.jarves.mh.ui.approval.ApprovalSentence.of(req.tool, req.kind, req.commandOrPath, req.projectId, false))
            val decide: (ApprovalDecision) -> Unit = { d ->
                if (busy[req.id] != true) {
                    // OUTLAW 0.2.2 B2: the person's answer joins this agent's « Autorisations » history (a record only).
                    req.projectId?.let { slug ->
                        val outcome = when (d) {
                            ApprovalDecision.ALLOW -> com.jarves.mh.hooks.ApprovalHistory.Outcome.ALLOWED
                            ApprovalDecision.ALWAYS_ALLOW -> com.jarves.mh.hooks.ApprovalHistory.Outcome.ALWAYS
                            ApprovalDecision.DENY -> com.jarves.mh.hooks.ApprovalHistory.Outcome.REFUSED
                        }
                        scope.launch(kotlinx.coroutines.Dispatchers.IO) { com.jarves.mh.ui.approval.recordAnswer(historyDir, slug, historyWhat, outcome) }
                    }
                    busy[req.id] = true
                    done = req to (d != ApprovalDecision.DENY)
                    scope.launch {
                        when (d) {
                            ApprovalDecision.ALLOW -> repo.approve(req.id, remember = false)
                            ApprovalDecision.ALWAYS_ALLOW -> repo.approve(req.id, remember = true)
                            ApprovalDecision.DENY -> repo.deny(req.id)
                        }
                        busy.remove(req.id)
                    }
                }
            }
            // V1: a spoken « autorise » / « refuse » is this card's own ALLOW (once) / DENY tap, only while it is on screen.
            ApprovalCard(
                req,
                onDecision = decide,
                busy = busy[req.id] == true,
                modifier = Modifier.voiceApprovalTarget(
                    id = req.id,
                    allow = { decide(ApprovalDecision.ALLOW) },
                    deny = { decide(ApprovalDecision.DENY) },
                ),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolsSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = OutlawTheme.colors.surfaceRaised,
        shape = Radius.shapeL.copy(bottomStart = androidx.compose.foundation.shape.CornerSize(0.dp), bottomEnd = androidx.compose.foundation.shape.CornerSize(0.dp)),
    ) { content() }
}

/** MCP1: reads/writes [com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings] off the main thread; [ui] is the screen's snapshot. */
private class BuiltinMcpController(private val app: android.content.Context, private val scope: kotlinx.coroutines.CoroutineScope) {
    val ui = mutableStateOf<BuiltinMcpUi?>(null)
    private val settings by lazy { com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings.forApp(app) }
    /** 2.2 « Blender dans Outlaw »: its install card follows the engine's state (progress, error, installed). */
    private val engine by lazy { com.jarves.mh.outlaw.tool.builtin.BlenderEngine.forApp(app) }
    /** 2.2 « Godot dans Outlaw »: its install card follows the engine's state (progress, error, installed). */
    private val godot by lazy { com.jarves.mh.outlaw.godot.GodotEngine.forApp(app) }

    fun load() = change {}

    init {
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // S9: `blender --version` through PRoot only when the state is not known yet (not at every opening)
            if (engine.install.value is com.jarves.mh.outlaw.engine.LocalEngineInstall.Checking) runCatching { engine.refresh() }
            runCatching { godot.refresh() }
            load()
            // S9: a Blender install tick updates only the engine field (no settings re-read, no Coffre decrypt per tick)
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                engine.install.collect { st -> ui.value?.let { if (it.blenderEngine != st) ui.value = it.copy(blenderEngine = st) } }
            }
            godot.install.collect { load() }
        }
        // MCPX-B: an OAuth connection that changes (browser redirect, refresh refused) re-reads the snapshot.
        scope.launch { com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthAndroid.changes.collect { load() } }
    }

    private fun change(write: (com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings) -> Unit) {
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { write(settings) }
            runCatching { snapshot(settings) }.getOrNull()?.let { ui.value = it }
        }
    }

    private fun snapshot(s: com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings): BuiltinMcpUi {
        val presets = com.jarves.mh.outlaw.tool.builtin.RemotePresets
        val slot = com.jarves.mh.outlaw.tool.builtin.BuiltinMcp.SEARCH_SLOT
        return BuiltinMcpUi(
            builtins = com.jarves.mh.outlaw.tool.builtin.BuiltinMcp.ids.map { it to s.builtinOn(it) },
            remotes = presets.all.map { p ->
                if (p.auth == com.jarves.mh.outlaw.tool.builtin.RemotePresets.AuthKind.OAUTH) {
                    val oa = com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthAndroid
                    val store = oa.flow(app).store
                    RemoteMcpUi(p.id, p.url, s.remoteOn(p.id), takesKey = false, keyRequired = false, keySet = false,
                        oauth = McpOAuthUi(store.status(p.id), store.email(p.id), p.id in oa.connecting.value, oa.lastError.value[p.id]))
                } else {
                    RemoteMcpUi(p.id, p.url, s.remoteOn(p.id), takesKey = p.keyHeader != null, keyRequired = p.keyRequired,
                        keySet = p.keyHeader != null && !s.secrets.get(presets.secretSlot(p)).isNullOrBlank())
                }
            },
            search = s.searchProvider(),
            searchKeySet = !s.secrets.get(slot).isNullOrBlank(),
            githubReadOnly = s.githubReadOnly(),
            onBuiltin = { id, on -> change { it.setBuiltin(id, on) } },
            onRemote = { id, on -> change { it.setRemote(id, on) } },
            onGithubReadOnly = { ro -> change { it.setRemote(presets.GITHUB.id, it.remoteOn(presets.GITHUB.id), ro) } },
            onSearch = { p, key -> change { it.setSearchProvider(p); if (key != null) it.secrets.set(slot, key.ifBlank { null }) } },
            onRemoteKey = { id, key ->
                change { st ->
                    presets.all.firstOrNull { it.id == id }?.let { p ->
                        st.secrets.set(presets.secretSlot(p), key.ifBlank { null })
                        // F2 fix round (critic S3): a new key must be reached again before « Connecté ».
                        com.jarves.mh.mcp.McpStartFailures.forget(p.serverName)
                    }
                }
            },
            onOAuthConnect = { id -> presets.all.firstOrNull { it.id == id }?.let { com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthAndroid.connect(app, it) } },
            onOAuthDisconnect = { id -> com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthAndroid.disconnect(app, id); change { it.setRemote(id, false) } },
            blenderEngine = engine.install.value,
            onBlenderEngineInstall = { engine.startInstall() },
            onBlenderEngineCancel = { engine.cancelInstall() },
            blenderToolsOn = s.builtinOn(com.jarves.mh.outlaw.tool.builtin.BlenderPhone.TOOLS_ID),
            onBlenderTools = { on -> change { it.setBuiltin(com.jarves.mh.outlaw.tool.builtin.BlenderPhone.TOOLS_ID, on) } },
            blenderPhone = BlenderPhoneUi(s.blenderPhoneOn(), s.blenderPhoneCode() != null, s.blenderPhonePort()),
            onBlenderPhone = { on -> change { it.setRemote(com.jarves.mh.outlaw.tool.builtin.BlenderPhone.ID, on) } },
            onBlenderPhoneSave = { p, code ->
                change { st ->
                    st.setBlenderPhonePort(p)
                    if (code != null) st.setBlenderPhoneCode(code)
                    // Saving a code is the person's « use it »: the entry turns on with it.
                    if (code != null) st.setRemote(com.jarves.mh.outlaw.tool.builtin.BlenderPhone.ID, true)
                }
            },
            onBlenderPhoneTest = { p, code, done ->
                scope.launch {
                    val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val typed = code?.takeIf(com.jarves.mh.outlaw.tool.builtin.BlenderPhone::validCode)
                        com.jarves.mh.outlaw.tool.builtin.BlenderPhoneClient(p, { typed ?: s.blenderPhoneCode() }).test()
                    }
                    done(r)
                }
            },
            godotEngine = godot.install.value,
            onGodotInstall = { godot.startInstall() },
            onGodotCancel = { godot.cancelInstall() },
            onGodotStop = { scope.launch { godot.stop() } },
            blender = BlenderUi(s.remoteOn(com.jarves.mh.outlaw.tool.builtin.BlenderLan.ID), s.blenderHost(), s.blenderPort()),
            onBlender = { on -> change { it.setRemote(com.jarves.mh.outlaw.tool.builtin.BlenderLan.ID, on) } },
            onBlenderSave = { h, p -> change { it.setBlender(h, p) } },
            onBlenderTest = { h, p, done ->
                scope.launch {
                    val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.jarves.mh.mcp.McpProbe.probeHttp(com.jarves.mh.outlaw.tool.builtin.BlenderLan.url(h, p), emptyMap(), timeoutMs = 8_000)
                    }
                    done(r)
                }
            },
        )
    }
}

/**
 * DSP-C2 §6: Réglages › Approbations — the per-project modes, then the active project's hooks (« Toujours autorisé »,
 * « Règles ») on the same page; the rule sheet is the workspace page's. [repo] null = modes only.
 */
@Composable
internal fun ApprovalsRoute(ui: com.jarves.mh.ui.settings.ProjectsApprovalsUi, repo: HooksRepository?, projectName: String?, onBack: () -> Unit, initialPicker: String? = null) {
    if (repo == null) {
        com.jarves.mh.ui.settings.ProjectsApprovalsScreen(ui, onBack, initialPicker = initialPicker)
        return
    }
    val state by repo.state.collectAsState()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<HookRule?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    com.jarves.mh.ui.settings.ProjectsApprovalsScreen(
        ui,
        onBack,
        initialPicker = initialPicker,
        hooks = com.jarves.mh.ui.settings.ApprovalsHooks(
            state = state,
            projectName = projectName,
            onAddRule = { adding = true },
            onOpenRule = { editing = it },
            onToggleRule = { r, on -> scope.launch { repo.updateRule(r.copy(enabled = on)) } },
            onForget = { entry -> scope.launch { repo.forget(entry) } },
            // RV-S4 MUST-1: retry re-reads; it never writes a mode.
            onRetry = { scope.launch { repo.retry() } },
        ),
    )
    if (adding || editing != null) {
        val current = editing
        ToolsSheet(onDismiss = { adding = false; editing = null }) {
            HookRuleForm(
                initial = current,
                onSave = { rule ->
                    scope.launch {
                        val ok = if (current == null) repo.addRule(rule).valueOrNull() else repo.updateRule(rule).valueOrNull()
                        if (ok != null) { adding = false; editing = null }
                    }
                },
                onCancel = { adding = false; editing = null },
                onDelete = current?.let { r -> { scope.launch { repo.removeRule(r.id); editing = null } } },
            )
        }
    }
}
