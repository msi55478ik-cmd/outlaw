package com.jarves.mh.ui

import com.jarves.mh.ui.engines.logo
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.hermes.HermesTabRoute
import com.jarves.mh.ui.nav.OutlawTopLevelShell
import com.jarves.mh.ui.nav.HermesTab
import androidx.navigation.NavHostController
import com.jarves.mh.ui.firstrun.FirstRunHost
import com.jarves.mh.ui.firstrun.FirstRunStep
import com.jarves.mh.ui.engines.EnginesScreen
import com.jarves.mh.ui.engines.OpenCodeEngineActions

import com.jarves.mh.ui.design.OutlawLogo
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.DevStack
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import androidx.compose.material.icons.outlined.SmartToy
import androidx.navigation.compose.rememberNavController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.toRoute
import com.jarves.mh.ui.nav.Agent
import com.jarves.mh.ui.nav.Mission
import com.jarves.mh.ui.nav.MissionSync
import com.jarves.mh.ui.nav.OutlawNavHost
import com.jarves.mh.ui.nav.Poste
import com.jarves.mh.ui.nav.Settings as SettingsDest
import com.jarves.mh.ui.poste.PosteActions
import com.jarves.mh.ui.poste.PosteComposer
import com.jarves.mh.ui.poste.PosteScreen
import com.jarves.mh.ui.design.OutlawTopBar
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

/** The mission's panels (Fil = CHAT); opened from the mission tools sheet, never from tabs (lane N). */
internal enum class WorkspaceTab(
    @param:StringRes val labelRes: Int,
    val icon: ImageVector,
) {
    CHAT(R.string.tab_chat, Icons.Outlined.ChatBubbleOutline),
    FILES(R.string.tab_files, Icons.Outlined.Folder),
    TERMINAL(R.string.tab_terminal, Icons.Outlined.Terminal),
    PREVIEW(R.string.d03_tab_web, OutlawIcons.Globe),
    OPENCODE(R.string.tab_opencode, OutlawIcons.Globe),
    ;
}

@Composable
fun PocketDevApp(viewModel: MainViewModel = viewModel()) {
    // 0.4 L7: MCP / hooks / git backends for the tools screens (null while Linux isn't installed).
    val toolsReady by viewModel.toolsReady.collectAsStateWithLifecycle()
    val toolsBackends = remember(toolsReady) { viewModel.toolsBackends(toolsReady) }
    androidx.compose.runtime.CompositionLocalProvider(com.jarves.mh.ui.tools.LocalToolsBackends provides toolsBackends) {
        PocketDevAppContent(viewModel)
    }
}

@Composable
private fun PocketDevAppContent(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val projectTrustRequest by viewModel.projectTrustRequest.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val projectsListState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    LaunchedEffect(state.toastMessage) {
        state.toastMessage?.let { message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            viewModel.consumeToast()
        }
    }
    // Onboarding V3 (Guest 2026-10-26 11:27Z « il est confus »): ONE splash (the system one, then the same mark while
    // Linux checks or starts), at most three first-run screens, and no background-permission screens at startup — the
    // notification permission is asked at « Continuer en arrière-plan », when it is needed.
    val firstRunStep = com.jarves.mh.ui.firstrun.rememberFirstRunStep(state, viewModel)
    when {
        state.startupStage == StartupStage.CHECKING -> com.jarves.mh.ui.firstrun.FirstRunLaunch()
        firstRunStep != FirstRunStep.DONE -> FirstRunHost(state, viewModel, firstRunStep) { AgentRoute(state, viewModel) }
        state.startupStage == StartupStage.INITIALIZING -> com.jarves.mh.ui.firstrun.FirstRunStartingHost()
        state.startupStage == StartupStage.INSTALLING ->
            StartupLoadingScreen(
                state = state,
                themeMode = state.themeMode,
                onToggleTheme = viewModel::toggleTheme,
            )
        state.startupStage == StartupStage.ERROR -> StartupErrorScreen(
            message = state.startupError,
            isOffline = state.startupErrorIsOffline,
            logs = state.startupLogs,
            themeMode = state.themeMode,
            onToggleTheme = viewModel::toggleTheme,
            onRetry = viewModel::retryStartup,
        )
        state.readOnlyProject != null -> ReadOnlyProjectScreen(
            state = state,
            onBack = viewModel::closeReadOnlyProject,
            onSwitchChat = viewModel::switchReadOnlyChat,
            onContinueHere = viewModel::activateReadOnlyProject,
        )
        else -> {
            OutlawShell(state, viewModel, projectsListState)
            // Round 2 S5: the battery exemption, asked once the first time a mission keeps working out of sight.
            com.jarves.mh.ui.firstrun.MissionBackgroundAsk(busy = state.agentBusy, workspaceVisible = state.workspaceVisible)
        }
    }
}

/**
 * Lane N (DESIGN_DOC §2): the app once onboarding is done. No bottom tabs, no drawer, no Terminal FAB: Poste is the
 * home; a mission (= a chat) is a route; Agent and Réglages are routes; projects are a switcher sheet over Poste.
 * The view model stays the source of truth for which mission is open (runs, notifications, restore); the back stack
 * follows it through [MissionSync].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OutlawShell(state: AppUiState, viewModel: MainViewModel, projectsListState: LazyListState) {
    val nav = rememberNavController()
    // DSP-A: the Hermes tab follows the open mission's project, else Poste's current project (switcher chip).
    val posteUi by viewModel.poste.state.collectAsStateWithLifecycle()
    val posteProjectId = posteUi.project?.id
    val vmMission = state.activeProject?.takeIf { state.workspaceVisible }?.let { p -> state.activeChatId?.let { Mission(p.id, it) } }
    val entry by nav.currentBackStackEntryAsState()
    val top: Mission? = entry?.takeIf { it.destination.hasRoute<Mission>() }?.toRoute<Mission>()
    var showProjects by rememberSaveable { mutableStateOf(false) }
    // 0.2.5 Buzz B: a room automation's webhook (another app sent its token) runs in its room while the app is open.
    val hookContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    LaunchedEffect(Unit) {
        // 0.2.5.1: one hook that fails is skipped, it never closes the app.
        for (token in com.jarves.mh.outlaw.agents.BuzzHooks.calls) runCatching { com.jarves.mh.ui.myagents.fireRoomHook(viewModel, hookContext.filesDir, token) }
    }
    LaunchedEffect(vmMission) {
        // A project created or cloned from the switcher opens straight into its first mission: close the sheet.
        if (vmMission != null) showProjects = false
        if (MissionSync.shell(top, vmMission) == MissionSync.Action.Navigate && vmMission != null) {
            nav.navigate(vmMission) {
                popUpTo<Poste>()
                launchSingleTop = true
            }
        }
    }
    val openSettings: () -> Unit = { nav.navigate(SettingsDest()) { launchSingleTop = true } }
    // h1b: the Outlaw engine's key failure card opens the Agent page (keys card), keeping the mission on the back stack.
    val openEngineKeys: () -> Unit = { nav.navigate(Agent()) { launchSingleTop = true } }
    // OBSIDIAN (spec v2.0.0): no tab bar — one unified canvas; the ≡ of the floating header opens the 84 % drawer
    // (search, projects, Moteurs · Linux · Hermes · Studio, the self-improve hero, sessions by day, Réglages).
    val drawer = remember { com.jarves.mh.ui.obsidian.ObsidianDrawerState() }
    val appContext = androidx.compose.ui.platform.LocalContext.current
    var showReview by rememberSaveable { mutableStateOf(false) }
    var showStudioHistory by rememberSaveable { mutableStateOf(false) }
    val selfImprove = rememberSelfImproveUi(viewModel)
    var drawerQuery by rememberSaveable { mutableStateOf("") }
    val drawerHits by viewModel.poste.drawerResults.collectAsStateWithLifecycle()
    val drawerAgentCount by androidx.compose.runtime.produceState(0, drawer.isOpen) {
        if (drawer.isOpen) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { com.jarves.mh.ui.myagents.agentStore(appContext.filesDir).all().count { !it.hidden } }.getOrDefault(0)
            }
        }
    }
    // 0.2.5 (Guest 11:16 « pas de salons dans le tiroir »): the rooms and the agents' private conversations, read off the
    // main thread each time the drawer opens.
    val drawerPeople by androidx.compose.runtime.produceState(emptyList<com.jarves.mh.ui.obsidian.DrawerRoom>() to emptyList<com.jarves.mh.ui.obsidian.DrawerPrivate>(), drawer.isOpen) {
        if (drawer.isOpen) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val agents = com.jarves.mh.ui.myagents.agentStore(appContext.filesDir).all().filter { !it.hidden }
                    val ids = agents.map { it.id }.toSet()
                    val rooms = com.jarves.mh.outlaw.agents.AgentGroupStore(java.io.File(appContext.filesDir, "outlaw-agents")).all()
                        .filter { g -> g.members.any { it in ids } }
                        .map { g -> com.jarves.mh.ui.obsidian.DrawerRoom(g.id, g.name, g.members.count { it in ids }) }
                    rooms to agents.take(8).map { com.jarves.mh.ui.obsidian.DrawerPrivate(it.id, it.name) }
                }.getOrDefault(emptyList<com.jarves.mh.ui.obsidian.DrawerRoom>() to emptyList())
            }
        }
    }
    androidx.compose.runtime.LaunchedEffect(drawerQuery) { viewModel.poste.setDrawerSearch(drawerQuery.trim()) }
    val goHome: () -> Unit = { com.jarves.mh.ui.nav.TopLevelNav.select(nav, com.jarves.mh.ui.nav.TopTab.DISCUSSIONS) }
    // B4.4 gap #7: a share from another app opens the home, whose composer takes it as the brief of a new chat.
    val shared by com.jarves.mh.ui.share.ShareIntake.incoming.collectAsStateWithLifecycle()
    LaunchedEffect(shared != null) {
        if (shared == null) return@LaunchedEffect
        if (state.workspaceVisible) viewModel.closeProject(autoDeleteEmpty = false)
        goHome()
    }
    val fromDrawer: (() -> Unit) -> () -> Unit = { action -> { drawer.close(); action() } }
    val drawerUi = com.jarves.mh.ui.obsidian.DrawerUi(
        projects = posteUi.projects,
        currentProjectId = state.activeProject?.takeIf { state.workspaceVisible }?.id ?: posteProjectId,
        currentChatId = state.activeChatId?.takeIf { state.workspaceVisible },
        groups = posteUi.recentGroups,
        query = drawerQuery,
        // F5 (AUDIT A P1 #33): running, queued and older chats too, accents ignored, message bodies (the drawer's own search).
        results = drawerQuery.trim().takeIf { it.isNotEmpty() }?.let { q -> com.jarves.mh.ui.f5.DrawerSearch.results(q, posteUi, drawerHits) },
        proposals = selfImprove.pending.size,
        linuxReady = state.startupStage == StartupStage.READY,
        engineLogo = runCatching { com.jarves.mh.ui.engines.EngineId.of(state.agentKind) }.getOrNull()?.logo(),
        // F5 (AUDIT A P2 #43/#72): read off the main thread, and the same count as the Agents page (hidden ones left out).
        agentCount = drawerAgentCount,
        now = remember(drawer.isOpen) { System.currentTimeMillis() },
        rooms = drawerPeople.first,
        privates = drawerPeople.second,
    )
    val drawerActions = com.jarves.mh.ui.obsidian.DrawerActions(
        onSearch = { drawerQuery = it },
        onPickProject = { id -> drawer.close(); viewModel.poste.selectProject(id); goHome() },
        onNewProject = fromDrawer { showProjects = true },
        onOpenSession = { projectId, missionId -> drawer.close(); viewModel.openChatFromNotification(projectId, missionId) },
        onNewSession = fromDrawer(goHome),
        onEngines = fromDrawer { com.jarves.mh.ui.nav.TopLevelNav.select(nav, com.jarves.mh.ui.nav.TopTab.AGENTS) },
        onLinux = fromDrawer { nav.navigate(com.jarves.mh.ui.nav.Settings("LINUX")) { launchSingleTop = true } },
        onStudio = fromDrawer { showReview = true },
        onConnectors = fromDrawer { nav.navigate(com.jarves.mh.ui.nav.Settings("CONNECTORS")) { launchSingleTop = true } },
        onReview = fromDrawer { showReview = true },
        onSettings = fromDrawer(openSettings),
        onAgents = fromDrawer { nav.navigate(com.jarves.mh.ui.nav.MyAgents) { launchSingleTop = true } },
        // 0.2.3 (Guest 12:14): the tasks moved from the Agents space's bottom bar to the drawer.
        onTasks = fromDrawer {
            com.jarves.mh.ui.myagents.MyAgentsEntry.request = com.jarves.mh.ui.myagents.AgentsTab.TASKS
            nav.navigate(com.jarves.mh.ui.nav.MyAgents) { launchSingleTop = true }
        },
        // 2.0.0-beta2 swipe actions on a drawer session row (a running or parked chat is never deleted).
        // F5 (AUDIT A P0 #1): the drawer shows « Annuler » for a deleted chat (or why a running one stays).
        onDeleteSession = { projectId, missionId -> viewModel.deleteMission(projectId, missionId) },
        onUndoDeleteSession = { projectId, missionId -> viewModel.undoDeleteMission(projectId, missionId) },
        onPinSession = { projectId, missionId, pinned -> viewModel.poste.mutateMeta(projectId) { it.setPinned(missionId, pinned) } },
        // 0.2.5 long press « Renommer » (blank = the automatic title again).
        onRenameSession = { projectId, missionId, title -> viewModel.poste.mutateMeta(projectId) { it.rename(missionId, title.ifBlank { null }) } },
        // 0.2.5: a room opens its one conversation (or its page before the first message); a private message, the agent.
        onOpenRoom = { gid ->
            drawer.close()
            val t = runCatching { com.jarves.mh.outlaw.agents.AgentGroupStore(java.io.File(appContext.filesDir, "outlaw-agents")).all().firstOrNull { it.id == gid }?.thread }.getOrNull()
            if (t != null) viewModel.openChatFromNotification(t.projectId, t.chatId)
            else {
                com.jarves.mh.ui.myagents.AgentPageRequest.pending.value = com.jarves.mh.ui.myagents.GROUP_PAGE_PREFIX + gid
                nav.navigate(com.jarves.mh.ui.nav.MyAgents) { launchSingleTop = true }
            }
        },
        onOpenPrivate = { agentId ->
            drawer.close()
            com.jarves.mh.ui.myagents.AgentPageRequest.pending.value = agentId
            nav.navigate(com.jarves.mh.ui.nav.MyAgents) { launchSingleTop = true }
        },
    )
    // 2.0 Agents: an action card's « Envoyer » tells the agent to go on in its chat (its tools still ask as usual).
    val actionSent = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.v2_action_go)
    // 2.0.0-beta2 « Boîtes mail » (lane v2h) + beta2 gauntlet M1/M2: an email card of an agent that has a mailbox really
    // sends — only on the person's tap of « Envoyer » / « Réessayer », only a card the app's mail_draft minted, once
    // (AgentMailSender). The card shows sending → sent | failed; the agent hears only a success. « Pas maintenant » is
    // kept on disk so that card never sends. Other cards keep « tell the agent to go on ». There is no auto-send.
    val mailSent = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.cb2_mail_sent_prompt)
    // F5 (AUDIT A P1 #22): « Envoyer » reports whether the chat took it; « Pas maintenant » sends nothing.
    val agentActionHandler: (com.jarves.mh.outlaw.agents.AgentAction, Boolean) -> Boolean = remember(viewModel, actionSent) {
        { action, ok -> if (ok) viewModel.trySendPrompt(actionSent.format(action.title)) else true }
    }
    val cardAnswers = remember(state.activeChatId) { state.activeChatId?.let { com.jarves.mh.ui.f5.CardAnswerStore.forChat(appContext.filesDir, it) } }
    val mailCardHost: com.jarves.mh.ui.connect.MailCardHost = remember(viewModel, mailSent, actionSent, state.activeProject?.id, state.activeChatId) {
        val chatId = state.activeChatId
        val p = state.activeProject?.id
        val io = kotlinx.coroutines.Dispatchers.IO
        fun env() = com.jarves.mh.outlaw.connect.ConnectorEnv.forApp(appContext)
        object : com.jarves.mh.ui.connect.MailCardHost {
            override suspend fun memory(action: com.jarves.mh.outlaw.agents.AgentAction) = kotlinx.coroutines.withContext(io) {
                runCatching { com.jarves.mh.ui.connect.AgentMailSender.memory(env(), action, chatId) }.getOrDefault(com.jarves.mh.ui.connect.MailCardMemory.NONE)
            }

            override suspend fun decline(action: com.jarves.mh.outlaw.agents.AgentAction) {
                kotlinx.coroutines.withContext(io) { runCatching { com.jarves.mh.ui.connect.AgentMailSender.decline(env(), action, chatId) } }
            }

            override suspend fun lastFailure(action: com.jarves.mh.outlaw.agents.AgentAction): com.jarves.mh.ui.connect.MailSendResult.Failed? =
                com.jarves.mh.ui.connect.AgentMailSender.lastFailure(action, chatId)

            // R2 (code M4/S6): the send runs in the process's scope (AgentMailSender.launch), not the card's: scrolling
            // away or recreating the screen cancels only the card's wait. The agent's note goes to the chat the card is in.
            override suspend fun send(action: com.jarves.mh.outlaw.agents.AgentAction): com.jarves.mh.ui.connect.MailSendResult =
                com.jarves.mh.ui.connect.AgentMailSender.launch(
                    com.jarves.mh.ui.connect.AgentMailSender.key(action, chatId),
                    work = {
                        val agent = if (p == null || chatId == null) null else runCatching {
                            com.jarves.mh.ui.myagents.agentStore(appContext.filesDir).all().firstOrNull { a -> a.tasks.any { it.projectId == p && it.chatId == chatId } }
                        }.getOrNull()
                        com.jarves.mh.ui.connect.AgentMailSender.send(env(), agent, action, chatId)
                    },
                    after = { r ->
                        val note = when (r) {
                            is com.jarves.mh.ui.connect.MailSendResult.Sent -> mailSent.format(action.title, r.to, r.from)
                            com.jarves.mh.ui.connect.MailSendResult.NoMailbox -> actionSent.format(action.title)
                            else -> null
                        }
                        if (note != null && chatId != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { viewModel.sendPromptToChat(chatId, note) }
                    },
                ).await()
        }
    }
    // 2.0.0-beta2: the agent whose task the open chat is (its mascot signs the answers and the action cards).
    // 0.1.1 groups: the open chat is a group's conversation — its header and every member's signed answer.
    val chatGroup = remember(state.activeProject?.id, state.activeChatId, state.messages.size) {
        val p = state.activeProject?.id; val ch = state.activeChatId
        runCatching {
            val g = com.jarves.mh.outlaw.agents.AgentGroupStore(java.io.File(appContext.filesDir, "outlaw-agents")).groupOfChat(p, ch) ?: return@runCatching null
            val agents = com.jarves.mh.ui.myagents.agentStore(appContext.filesDir).all()
            com.jarves.mh.ui.myagents.ChatGroupUi(g, com.jarves.mh.outlaw.agents.GroupThread.members(g, agents))
        }.getOrNull()
    }
    val chatAgent = remember(state.activeProject?.id, state.activeChatId, chatGroup) {
        val p = state.activeProject?.id; val ch = state.activeChatId
        if (p == null || ch == null || chatGroup != null) null
        // Code critic B1 R3 S2: an archived agent's chat (Agents › Archivés) opens with its agent too, read-only.
        else runCatching { com.jarves.mh.ui.myagents.agentStore(appContext.filesDir).let { s -> s.all() + s.archived() }.firstOrNull { a -> a.tasks.any { it.projectId == p && it.chatId == ch } } }.getOrNull()
    }
    // F2 (critic R4 N-5): the tapped connector opens on its own page (« Associer » promised it; the id was dropped).
    val openConnectors: (com.jarves.mh.outlaw.connect.ConnectorId?) -> Unit = remember(nav) {
        { id -> nav.navigate(com.jarves.mh.ui.nav.Settings("CONNECTORS", connector = id?.name)) { launchSingleTop = true } }
    }
    // v22-mcp R4 (critic R3 S-1): from an agent's page, Connecteurs carries that agent's name so its back link names the
    // page back returns to. F2 (critic R4 N-1): the page passes the name it already shows (no second read of the agent
    // store, no coroutine that could land after the person left or push twice).
    val openConnectorsFromAgent: (String) -> Unit = remember(nav) {
        { name -> nav.navigate(com.jarves.mh.ui.nav.Settings("CONNECTORS", fromAgent = name)) { launchSingleTop = true } }
    }
    androidx.compose.runtime.CompositionLocalProvider(
        // 0.2.1 n°8: a plugin's example request opens a new conversation with it ready in the composer, not sent.
        com.jarves.mh.ui.v021.plugins.LocalV021NewConversation provides { prompt: String -> if (viewModel.createChatWithDraft(prompt)) goHome() },
        com.jarves.mh.ui.myagents.LocalAgentActionHandler provides agentActionHandler,
        // 0.2.0 Éclore EC3: an agent's « nouvel agent » card creates it on the person's « Créer » (arrival plays in the list).
        com.jarves.mh.ui.myagents.LocalAgentCreator provides { p ->
            runCatching {
                com.jarves.mh.ui.myagents.createFromProposal(com.jarves.mh.ui.myagents.agentStore(appContext.filesDir), p).id
                    .also { com.jarves.mh.ui.agents.MascotArrival.fresh(it) }
            }.getOrNull()
        },
        com.jarves.mh.ui.f5.LocalCardAnswers provides cardAnswers,
        com.jarves.mh.ui.myagents.LocalChatAgent provides chatAgent,
        com.jarves.mh.ui.LocalMoveAttachment provides viewModel::movePendingAttachment, // 0.2.0 P3
        // 0.2.0 U2/U5: saved logins (the Coffre) and a one-time code from the connected mail, for the sign-in card.
        com.jarves.mh.ui.myagents.LocalSiteLogins provides { com.jarves.mh.outlaw.vault.SiteLoginStore(com.jarves.mh.outlaw.vault.KeystoreSecretVault.forApp(appContext)) },
        com.jarves.mh.ui.myagents.LocalOtpLookup provides { site -> com.jarves.mh.ui.myagents.OtpLookup.recent(appContext, site) },
        com.jarves.mh.ui.myagents.LocalChatGroup provides chatGroup,
        // 0.2.5 Buzz threads: « Répondre dans un fil » and « Prendre à part » in a group room.
        com.jarves.mh.ui.buzz.LocalGroupThreads provides (if (chatGroup != null) remember(viewModel) { com.jarves.mh.ui.myagents.groupThreadActions(viewModel, appContext.filesDir) } else null),
        // 0.2.5 Buzz B: the room page's automations.
        com.jarves.mh.ui.buzz.LocalRoomWorkflows provides remember(viewModel) { com.jarves.mh.ui.myagents.roomWorkflowActions(viewModel, appContext.filesDir) },
        // 0.2.5 Buzz C: the room's shared canvas.
        com.jarves.mh.ui.buzz.LocalRoomCanvas provides remember(viewModel) { com.jarves.mh.ui.myagents.roomCanvasActions(appContext.filesDir) },
        // 0.2.0 O2: « Jules a retenu : … » › Oublier removes exactly that note from the agent's memory.
        com.jarves.mh.ui.myagents.LocalForgetMemory provides chatAgent?.let { a ->
            { note: String ->
                val store = com.jarves.mh.ui.myagents.agentStore(appContext.filesDir)
                store.setMemory(a.id, com.jarves.mh.ui.myagents.MemoryForget.remove(store.memory(a.id), note))
            }
        },
        // 2.0.0-beta2 agents B: what the agent cards do (answer a question, hand a message to other agents).
        com.jarves.mh.ui.myagents.LocalAgentCardHandler provides com.jarves.mh.ui.myagents.rememberAgentCardHandler(viewModel, appContext.filesDir),
        com.jarves.mh.ui.connect.LocalMailCardHost provides mailCardHost,
        com.jarves.mh.ui.connect.LocalOpenConnectors provides openConnectors,
        com.jarves.mh.ui.connect.LocalOpenConnectorsFromAgent provides openConnectorsFromAgent,
    ) {
    OutlawTopLevelShell(drawer, drawerContent = { com.jarves.mh.ui.obsidian.ObsidianDrawerContent(drawerUi, drawerActions) }) {
    OutlawNavHost(
        navController = nav,
        poste = {
            PosteRoute(
                state,
                viewModel,
                onOpenProjects = { showProjects = true },
                onOpenSettings = openSettings,
                onOpenDrawer = drawer::open,
                onOpenEngineKeys = openEngineKeys,
            )
        },
        mission = { route ->
            var seen by rememberSaveable(route.projectId, route.missionId) { mutableStateOf(false) }
            val projectIds = state.projects.map { it.id }
            LaunchedEffect(route, vmMission, projectIds) {
                when (val action = MissionSync.entry(route, vmMission, seen, projectIds)) {
                    MissionSync.Action.Pop -> nav.popBackStack()
                    is MissionSync.Action.Open -> viewModel.openChatFromNotification(action.mission.projectId, action.mission.missionId)
                    else -> if (vmMission == route) seen = true
                }
            }
            if (vmMission == route) {
                MissionWorkspace(
                    state,
                    viewModel,
                    onOpenSettings = openSettings,
                    onOpenEngineKeys = openEngineKeys,
                    onOpenHermes = { nav.navigate(HermesTab) { launchSingleTop = true } },
                    onOpenAgentPage = { id ->
                        com.jarves.mh.ui.myagents.AgentPageRequest.pending.value = id
                        nav.navigate(com.jarves.mh.ui.nav.MyAgents) { launchSingleTop = true }
                    },
                )
            } else {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
            }
        },
        agent = { route ->
            // 0.2.2 n°3 (Guest's screenshot: « ‹ Retour » above « ‹ Moteurs Antigravity »): ONE top bar — Moteurs draws its own back link.
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                AgentRoute(state, viewModel, initialEngine = route.kind?.let { k -> com.jarves.mh.ui.engines.EngineId.entries.firstOrNull { it.name == k } }, onBack = { nav.popBackStack() })
            }
        },
        settings = { route ->
            // 2.0.0-beta2 (Guest 08:21Z « elle ne fait pas pro »): ONE header — Réglages carries its own back link, no outer bar.
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                SettingsRoute(
                    state, viewModel, onOpenAccount = { nav.navigate(Agent()) { launchSingleTop = true } }, initialPage = route.section,
                    onOpenMemorySkills = { nav.navigate(com.jarves.mh.ui.nav.MemoryFromSettings) { launchSingleTop = true } }, onBack = { nav.popBackStack() },
                    connectorsFromAgent = route.fromAgent,
                    connectorsInitial = route.connector,
                    approvalsProject = route.project,
                )
            }
        },
        // UXV1 (D-UXV1-1): Projets is a tab again (same screen as the home's project pill); picking a project shows its chats at home.
        projects = {
            TabOrPushedFrame(nav) {
                ProjectsRoute(
                    state,
                    viewModel,
                    projectsListState,
                    onPick = { project ->
                        viewModel.poste.selectProject(project.id)
                        com.jarves.mh.ui.nav.TopLevelNav.select(nav, com.jarves.mh.ui.nav.TopTab.DISCUSSIONS)
                    },
                    onSettings = openSettings,
                )
            }
        },
        // UXV1 (D-UXV1-1): the Agents tab — everything the agent can use, one tap from the tab bar.
        agents = {
            // beta-4 (Guest's capture 01:34): the page draws its own back link in its large-title bar — no RouteFrame bar
            // above it (that frame plus the page's own status-bar inset made the empty band and the second « Agents » bar).
            AgentsHubRoute(
                state,
                viewModel,
                projectId = state.activeProject?.id ?: posteProjectId,
                onOpenEngine = { id -> nav.navigate(Agent(id.name)) { launchSingleTop = true } },
                onOpenHermes = { nav.navigate(HermesTab) { launchSingleTop = true } },
                onBack = { nav.popBackStack() },
                onOpenProjectMode = { id -> nav.navigate(com.jarves.mh.ui.nav.Settings(section = "APPROVALS", project = id)) { launchSingleTop = true } },
            )
        },
        hermes = {
            TabOrPushedFrame(nav) {
                HermesTabRoute(
                    projectId = state.activeProject?.id ?: posteProjectId,
                    onPickProject = { showProjects = true },
                    isQuickChat = { id -> state.projects.firstOrNull { it.id == id }?.kind == com.jarves.mh.model.ProjectKind.QUICK_PROJECT },
                )
            }
        },
        memoryFromSettings = {
            TabOrPushedFrame(nav) { HermesTabRoute(projectId = null, onPickProject = { showProjects = true }, global = true) }
        },
        // 2.0 (Guest 2026-10-24): the Agents space, pushed from the drawer.
        myAgents = {
            com.jarves.mh.ui.myagents.MyAgentsRoute(
                viewModel,
                onBack = { nav.popBackStack() },
                onOpenChat = { projectId, chatId ->
                    nav.popBackStack()
                    viewModel.openChatFromNotification(projectId, chatId)
                },
            )
        },
    )
    }
    }
    if (showReview) {
        com.jarves.mh.ui.obsidian.SelfImproveReviewSheet(
            selfImprove,
            onDismiss = { showReview = false },
            onHistory = com.jarves.mh.atelier.Atelier.peek()?.let { { showReview = false; showStudioHistory = true } },
        )
    }
    if (showStudioHistory) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showStudioHistory = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                com.jarves.mh.ui.atelier.AtelierHistoryRoute(onBack = { showStudioHistory = false }, backLabel = stringResource(R.string.obs_bento_studio))
            }
        }
    }
    if (showProjects) {
        ModalBottomSheet(
            onDismissRequest = { showProjects = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            ProjectsRoute(
                state,
                viewModel,
                projectsListState,
                onPick = { project ->
                    viewModel.poste.selectProject(project.id)
                    showProjects = false
                },
                onSettings = {
                    showProjects = false
                    openSettings()
                },
            )
        }
    }
}

/**
 * DSP-A: a tab root (reached from the tab bar, so the page right below it is the home) shows the page alone under the
 * status bar; the same page pushed from elsewhere (engine keys from a mission, the account from Réglages) keeps a back arrow.
 */
@Composable
private fun TabOrPushedFrame(nav: NavHostController, content: @Composable () -> Unit) {
    // OBSIDIAN: with no tab bar every page reached from the drawer or pushed from elsewhere keeps its back link.
    RouteFrame(onBack = { nav.popBackStack() }, content = content)
}

/** A secondary full-screen route (Agent, Réglages): a back arrow over the page; system back does the same. */
@Composable
private fun RouteFrame(onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        OutlawTopBar(
            title = "",
            modifier = Modifier.statusBarsPadding(),
            navigation = {
                // DRFIX8 (DR-DRFIX6 M2): the one back link.
                com.jarves.mh.ui.engines.IosBackLink(stringResource(R.string.d6_back), description = stringResource(R.string.n_back_poste), onBack = onBack)
            },
        )
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

/** The engine rows the model sheet lists (the « Moteurs » screen's real inputs) and the Outlaw keys behind them. */
@Composable
private fun enginePickerRows(state: AppUiState, viewModel: MainViewModel, outlawSharedGemini: Boolean): Pair<List<com.jarves.mh.ui.engines.EngineRowState>, List<com.jarves.mh.outlaw.provider.ProviderKey>> {
    val pickerAcp by viewModel.acpAuth.ui.collectAsStateWithLifecycle()
    val pickerKeys by viewModel.outlaw.keys.collectAsStateWithLifecycle()
    val pickerConfigured = remember(state.agentKind, state.activeApiKeyName, state.provider) {
        listOf(AgentKind.CLAUDE_CODE, AgentKind.DEEPSEEK_HARNESS).associateWith { viewModel.providerConfigured(it) }
    }
    val rows = com.jarves.mh.ui.engines.buildEngineRows(
        com.jarves.mh.ui.engines.EngineInputs(
            state = state,
            acp = pickerAcp,
            acpHasToken = viewModel.acpAuthActions.hasToken,
            outlawKeys = pickerKeys,
            outlawSharedGemini = outlawSharedGemini,
            providerConfigured = { pickerConfigured[it] == true },
        ),
    )
    return rows to pickerKeys
}

private fun enginePickerActions(viewModel: MainViewModel, pickerRows: List<com.jarves.mh.ui.engines.EngineRowState>, onOpenEngineKeys: () -> Unit) =
    com.jarves.mh.ui.picker.PickerActions(
        onUseEngine = { id -> id.agent?.let(viewModel::selectAgent) },
        // S1 SHOULD 4: an installed engine becomes the one in use first, so Moteurs opens on its sign-in.
        onOpenEngine = { id ->
            val row = pickerRows.firstOrNull { it.id == id }
            if (row != null && !row.active && (row.installed || row.builtIn)) id.agent?.let(viewModel::selectAgent)
            onOpenEngineKeys()
        },
        onSelectProviderModel = viewModel::setProviderModel,
        onRefreshProviderModels = viewModel::refreshProviderModels,
    )

@Composable
private fun PosteRoute(
    state: AppUiState,
    viewModel: MainViewModel,
    onOpenProjects: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenEngineKeys: () -> Unit = {},
) {
    val poste = viewModel.poste
    // 0.2.0 audit A1 (Guest 31 oct. / 1er nov.): the empty home shows the engine pill (« Opus 5.5 › ») like an open chat,
    // and it opens the same sheet — still no project pill and no suggestion pills.
    var showModelSheet by rememberSaveable { mutableStateOf(false) }
    val homeModelLabel = composerModelFor(state)?.label?.takeIf { it.isNotBlank() }
    if (showModelSheet) {
        val sharedGemini by viewModel.outlaw.sharedGemini.collectAsStateWithLifecycle()
        val (rows, keys) = enginePickerRows(state, viewModel, sharedGemini)
        EngineModelSheet(
            state, rows, keys, sharedGemini, enginePickerActions(viewModel, rows, onOpenEngineKeys),
            onDismiss = { showModelSheet = false },
            onSelectModel = viewModel::setAntigravityModel, onSelectEffort = viewModel::setAntigravityEffort,
            onSetMode = viewModel::setAntigravityMode, onRefreshModels = viewModel::refreshAntigravityModels,
            onSetVerify = viewModel::setVerifyEnabled, onSetVerifyCommand = viewModel::setVerifyCommand,
            onStartAntigravitySignIn = viewModel::startAntigravityLogin,
            onSetAutoReview = { enabled -> viewModel.harnessActions.setAutoReview(enabled) },
        )
    }
    val ui by poste.state.collectAsStateWithLifecycle()
    val asks by viewModel.posteAsks.asks.collectAsStateWithLifecycle()
    val linuxUpgrade by viewModel.linuxUpgrade.collectAsStateWithLifecycle()
    val undoHost = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val archivedLabel = stringResource(R.string.n_archived_toast)
    val deletedLabel = stringResource(R.string.n_deleted_toast)
    val undoLabel = stringResource(R.string.n_undo)
    // 0.2 item 3: « Créer une appli » (one field; the app starts from the offline web starter).
    var showCreateApp by rememberSaveable { mutableStateOf(false) }
    if (showCreateApp) {
        com.jarves.mh.ui.obsidian.CreateAppSheet(onDismiss = { showCreateApp = false }, onCreate = { viewModel.createApp(it) })
    }
    // Deletes whose Undo window ended while the app was closed (the 0.4 drawer did this on project open).
    LaunchedEffect(state.projects.size) { viewModel.purgeExpiredMissions() }
    // F5 (AUDIT A P1 #24): an « Autoriser » tapped after the wait ended is said (the action was refused), never cleared
    // like a success; the line goes once the person has seen it.
    val migration = viewModel.modeChips.migration
    val migrationNotice by migration.notice.collectAsStateWithLifecycle()
    val migrationActions = remember(migration) {
        object : com.jarves.mh.ui.approval.ModeMigrationActions {
            private fun io(block: () -> Unit) { scope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching(block) } }
            override fun restoreAuto(projectId: String) = io { migration.restoreAuto(projectId) }
            override fun restoreAutoEverywhere() = io { migration.restoreAutoEverywhere() }
            override fun acknowledge() = io { migration.acknowledge() }
        }
    }
    val lateLabel = stringResource(R.string.f5_appr_late)
    val lateAsks by viewModel.posteAsks.late.collectAsStateWithLifecycle()
    LaunchedEffect(lateAsks.lastOrNull()?.id) {
        val last = lateAsks.lastOrNull() ?: return@LaunchedEffect
        undoHost.showSnackbar(lateLabel.format(last.request.summary.take(60)), withDismissAction = true, duration = SnackbarDuration.Long)
        viewModel.posteAsks.dismissLate(last.id)
    }
    // MCPX-A6: the in-chat vault card (request_secret); it stores the value itself and answers the run with a handle.
    val vaultPending = com.jarves.mh.outlaw.vault.VaultCardBus.pending.collectAsStateWithLifecycle().value
    val vaultActions = com.jarves.mh.ui.approval.rememberAppVaultCardActions()
    Box(Modifier.fillMaxSize()) {
        PosteScreen(
            state = ui,
            secretRequests = vaultPending,
            secretActions = vaultActions,
            actions = PosteActions(
                openMission = { projectId, missionId -> viewModel.openChatFromNotification(projectId, missionId) },
                openProjects = onOpenProjects,
                openSettings = onOpenSettings,
                search = poste::setSearch,
                startMission = { brief ->
                    val projectId = ui.project?.id
                    // UX-B S1: a suggestion with no project starts a free chat too.
                    if (projectId == null) viewModel.startFreeChat(brief) else viewModel.startMission(projectId, brief)
                },
                rename = { projectId, missionId, title -> poste.mutateMeta(projectId) { it.rename(missionId, title) } },
                setPinned = { projectId, missionId, pinned -> poste.mutateMeta(projectId) { it.setPinned(missionId, pinned) } },
                archive = { projectId, missionId ->
                    poste.mutateMeta(projectId) { it.setArchived(missionId, true) }
                    scope.launch {
                        val r = undoHost.showSnackbar(archivedLabel, actionLabel = undoLabel, duration = SnackbarDuration.Short)
                        if (r == SnackbarResult.ActionPerformed) poste.mutateMeta(projectId) { it.setArchived(missionId, false) }
                    }
                },
                unarchive = { projectId, missionId -> poste.mutateMeta(projectId) { it.setArchived(missionId, false) } },
                delete = { projectId, missionId ->
                    // The view model hides it, takes its queued run out of line and owns the purge timer (= the Undo
                    // window); the snackbar only offers Undo (RV-N2 MUST 1).
                    // H6a (RV-N3 SHOULD 1): a running/parked mission is not deleted, so no Undo is offered.
                    if (viewModel.deleteMission(projectId, missionId)) scope.launch {
                        val r = undoHost.showSnackbar(deletedLabel, actionLabel = undoLabel, duration = SnackbarDuration.Short)
                        if (r == SnackbarResult.ActionPerformed) viewModel.undoDeleteMission(projectId, missionId)
                    }
                },
                showMore = poste::showMore,
            ),
            asks = asks,
            askActions = viewModel.posteAsks.actions,
            // F5 (AUDIT A P1 #16): the approvals migration notice, shown at last (it had no caller); its actions write off
            // the main thread.
            noticeCard = { com.jarves.mh.ui.approval.ModeMigrationNotice(migrationNotice, migrationActions) },
            upgradeCard = if (linuxUpgrade.upgradeAvailable) {
                { LinuxUpgradeCard(linuxUpgrade, onUpgrade = viewModel::upgradeLinuxBase, onDismissResult = viewModel::dismissLinuxUpgradeResult) }
            } else null,
            // OBSIDIAN unified canvas: the floating header and the idle hero (sessions are in the drawer).
            header = {
                val running = ui.running
                com.jarves.mh.ui.obsidian.ObsidianHeader(
                    projectName = ui.project?.name,
                    branch = com.jarves.mh.ui.obsidian.rememberProjectBranch(state.projects.firstOrNull { it.id == ui.project?.id }?.rootPath?.takeIf { it.isNotBlank() }),
                    onMenu = onOpenDrawer,
                    onPill = onOpenProjects,
                    onNew = null,
                    timerSeconds = null, // design loop r1: no timer in the header (machinery)
                    showMore = false,
                    // beta-4 (Guest 01:37 « Enlève »): no « Sans projet » / project pill on the home; the drawer picks it.
                    // 0.2.0 audit A1: the centre pill is the engine's name, opening the model sheet.
                    showPill = homeModelLabel != null,
                    modelLabel = homeModelLabel,
                    onModel = { showModelSheet = true },
                )
            },
            // beta-4: the mark and « Que construit-on ? » only (no Linux line, no suggestions).
            // 0.2.3 (Guest 12:14, x-refs/guest-1214/2): no « Créer une appli » pill on the empty chat — nothing under the title.
            idle = { com.jarves.mh.ui.obsidian.ObsidianIdleHero(busy = ui.running != null) },
            reduceMotion = com.jarves.mh.ui.motion.LocalReducedMotion.current,
            composer = {
                // Design loop r13: the home's wave — the main agent's latest chat, in a call (AssistEntry, the assistant gesture's path).
                val callApp = LocalContext.current.applicationContext
                var homeCall by remember { mutableStateOf<com.jarves.mh.ui.voice.AssistEntry.Target?>(null) }
                LaunchedEffect(Unit) {
                    homeCall = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { com.jarves.mh.ui.voice.AssistEntry.target(com.jarves.mh.ui.myagents.agentStore(callApp.filesDir).all()) }.getOrNull()
                    }
                }
                PosteComposer(
                    projectName = ui.project?.name,
                    onStartCall = homeCall?.let { t -> { com.jarves.mh.ui.voice.AssistEntry.arm(t.agentId); viewModel.openChatFromNotification(t.projectId, t.chatId) } },
                    // The chat's own « + » (photo, files, screen video): the new chat starts with those files attached.
                    onSendWithAttachments = { brief, uris ->
                        val projectId = ui.project?.id
                        if (projectId == null) viewModel.startFreeChat(brief, uris) else viewModel.startMission(projectId, brief, uris)
                    },
                    onSend = { brief ->
                        val projectId = ui.project?.id
                        // UX-B S1 (chat-first): no project needed — the brief starts a free chat.
                        if (projectId == null) viewModel.startFreeChat(brief) else viewModel.startMission(projectId, brief)
                    },
                )
            },
        )
        SnackbarHost(undoHost, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(bottom = SnackbarAboveTabBar))
    }
}

@Composable
private fun ProjectsRoute(
    state: AppUiState,
    viewModel: MainViewModel,
    projectsListState: LazyListState,
    onPick: (com.jarves.mh.model.Project) -> Unit,
    onSettings: () -> Unit,
) {
    ProjectsScreen(
        state = state,
        listState = projectsListState,
        onOpen = onPick,
        onCreateFromDraft = { viewModel.createProjectFromDraft(it, fromFirstRun = false) },
        onCreateQuickProject = viewModel::createQuickProject,
        onStartGitHubLogin = viewModel::startGitHubLogin,
        onGenerateNewGitHubCode = viewModel::generateNewGitHubCode,
        onRefreshGitHub = viewModel::refreshGitHubRepositories,
        onDisconnectGitHub = viewModel::disconnectGitHub,
        onCloneGitHub = viewModel::cloneGitHubRepository,
        onRenameProject = viewModel::renameProject,
        onDeleteProject = viewModel::deleteProject,
        onSettings = onSettings,
        onPing = viewModel::pingApi,
        onToggleTheme = viewModel::toggleTheme,
        onInstallUpdate = viewModel::installAppUpdate,
    )
}

/** W1 + OBSIDIAN: the « Auto-amélioration » state over the real SelfImproveController (built off-main on first use). */
@Composable
private fun rememberSelfImproveUi(viewModel: MainViewModel): OutlawSelfImproveUi {
    LaunchedEffect(Unit) { viewModel.outlaw.ensureSelfImprove() }
    val selfImproveController by viewModel.outlaw.selfImprove.collectAsStateWithLifecycle()
    val selfImproveState = selfImproveController?.state?.collectAsStateWithLifecycle()?.value
    return selfImproveController?.let { ctl ->
        val st = selfImproveState ?: return@let OutlawSelfImproveUi()
        OutlawSelfImproveUi(
            loaded = true,
            off = st.off,
            current = st.current,
            history = st.history,
            pending = st.pending,
            busy = st.busy,
            lastResults = st.lastResults,
            diffs = st.diffs,
            onSetOff = { ctl.setOff(it) },
            onTestNow = { ctl.testNow() },
            onTest = { ctl.test(it) },
            onDiscard = { ctl.discard(it) },
            onUndoLast = { ctl.undoLast() },
            onRollback = { ctl.rollback(it) },
        )
    } ?: OutlawSelfImproveUi()
}

@Composable
private fun AgentRoute(state: AppUiState, viewModel: MainViewModel, initialEngine: com.jarves.mh.ui.engines.EngineId? = null, onBack: (() -> Unit)? = null) {
    val linuxUpgrade by viewModel.linuxUpgrade.collectAsStateWithLifecycle()
    // v06-acp (Cursor + Copilot sign-in card), moved here from the removed RootScreenHost at the v05-n merge.
    val acpAuthUi by viewModel.acpAuth.ui.collectAsStateWithLifecycle()
    // h1b (Outlaw engine keys card, incl. « Revérifier » via keyActions.onRecheck), moved here from the removed RootScreenHost at the h1b merge.
    val outlawKeys by viewModel.outlaw.keys.collectAsStateWithLifecycle()
    val outlawKeyError by viewModel.outlaw.lastError.collectAsStateWithLifecycle()
    val outlawChecking by viewModel.outlaw.checking.collectAsStateWithLifecycle()
    // S1: the Claude Code / DeepSeek rows' « Connecté », read once per engine switch or key change (vault index only).
    val providerConfigured = remember(state.agentKind, state.activeApiKeyName, state.provider) {
        listOf(AgentKind.CLAUDE_CODE, AgentKind.DEEPSEEK_HARNESS).associateWith { viewModel.providerConfigured(it) }
    }
    EnginesScreen(
        initialEngine = initialEngine,
        state = state,
        onSaveProvider = { profile, key ->
            viewModel.updateProvider(profile, key)
        },
        onSetAntigravityMode = viewModel::setAntigravityMode,
        onSetVerify = viewModel::setVerifyEnabled,
        onSetVerifyCommand = viewModel::setVerifyCommand,
        onSetAutoReview = { enabled -> viewModel.harnessActions.setAutoReview(enabled) },
        pickerActions = com.jarves.mh.ui.picker.PickerActions(
            onSelectProviderModel = viewModel::setProviderModel,
            onRefreshProviderModels = viewModel::refreshProviderModels,
        ),
        onDiscoverModels = viewModel::discoverModels,
        onValidateProvider = viewModel::validateProvider,
        onPing = viewModel::pingApi,
        getSavedApiKey = viewModel::getSavedApiKey,
        getSavedApiKeys = viewModel::getSavedApiKeys,
        onAddApiKey = viewModel::addApiKey,
        onActivateApiKey = viewModel::activateApiKey,
        onRemoveApiKey = viewModel::removeApiKey,
        onSelectAgent = viewModel::selectAgent,
        onInstallAgent = viewModel::installAgent,
        onCheckAgentUpdates = viewModel::checkAgentUpdates,
        onUpdateAgent = viewModel::updateAgent,
        onRollbackAgent = viewModel::rollbackAgent,
        onUpdateAllAgents = viewModel::updateAllAgents,
        onStartAntigravityLogin = viewModel::startAntigravityLogin,
        onSubmitAntigravityCode = viewModel::submitAntigravityCode,
        onLogoutAntigravity = viewModel::logoutAntigravity,
        onSwitchAntigravityAccount = { viewModel.switchAntigravityAccount(onlyWhenInUse = true) },
        onSkipAntigravityAccountCheck = viewModel::skipAccountCheck,
        agyKeyActions = viewModel.agyKeyActions,
        onRefreshAntigravityModels = viewModel::refreshAntigravityModels,
        onSetAntigravityModel = viewModel::setAntigravityModel,
        onSetAntigravityEffort = viewModel::setAntigravityEffort,
        linuxUpgrade = linuxUpgrade,
        onUpgradeLinux = viewModel::upgradeLinuxBase,
        onDismissLinuxUpgrade = viewModel::dismissLinuxUpgradeResult,
        acpAuth = viewModel.acpAuthActions.copy(state = acpAuthUi),
        outlawKeys = viewModel.outlaw.keyActions.copy(keys = outlawKeys, error = outlawKeyError, checking = outlawChecking),
        openCode = OpenCodeEngineActions(
            onInstall = viewModel::installOpenCode,
            onRemove = viewModel::uninstallOpenCode,
            onCheckUpdate = viewModel::checkOpenCodeUpdate,
        ),
        providerConfigured = { providerConfigured[it] == true },
        autonomy = rememberOutlawAutonomyUi(),
        experimental = com.jarves.mh.ui.engines.rememberExperimentalEnginesUi(onOpenCodyncInTerminal = viewModel::openCodyncInTerminal),
        onBack = onBack,
    )
}

@Composable
private fun SettingsRoute(state: AppUiState, viewModel: MainViewModel, onOpenAccount: () -> Unit, initialPage: String? = null, onOpenMemorySkills: (() -> Unit)? = null, onBack: (() -> Unit)? = null, connectorsFromAgent: String? = null, connectorsInitial: String? = null, approvalsProject: String? = null) {
    val linuxUpgrade by viewModel.linuxUpgrade.collectAsStateWithLifecycle()
    // S4 + A2: Projets et approbations reads and writes the ONE store; a choice re-reads the rows.
    var approvalsVersion by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val approvalPrefs = remember(appContext) { com.jarves.mh.data.AppPreferences(appContext) }
    // Critic B1 R1 S8: the disk reads (each project's « Toujours » rules, stored levels) run off the main thread, once per
    // change (they were inside the remember below, so on the main thread at each change).
    val approvalsDisk = androidx.compose.runtime.produceState(
        Pair(emptySet<String>(), emptyList<com.jarves.mh.ui.settings.AlwaysRuleRow>()), approvalsVersion, state.projects,
    ) {
        val list = projectsTabList(state.projects)
        val bySlug = state.projects.associateBy { it.slug }
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                Pair(
                    list.filter { viewModel.projectSettings.storedApprovalLevel(it.id) == null }.map { it.id }.toSet(),
                    viewModel.toolBackends.alwaysRules().flatMap { (slug, entries) ->
                        entries.map { e -> com.jarves.mh.ui.settings.AlwaysRuleRow(slug, bySlug[slug]?.name ?: slug, e.display, com.jarves.mh.hooks.ApprovalProtocol.familyRuleName(slug, e.display)) }
                    },
                )
            }.getOrDefault(value)
        }
    }.value
    val approvals = remember(state.projects, approvalsVersion, approvalsDisk) {
        com.jarves.mh.ui.settings.ProjectsApprovalsUi(
            rows = projectsTabList(state.projects).map { com.jarves.mh.ui.settings.ProjectApprovalRow(it.id, it.name, viewModel.approvalsFor(it.id)) },
            onSetMode = { id, mode -> viewModel.setProjectApprovals(id, mode); approvalsVersion++ },
            strictMode = approvalPrefs.approvalStrictMode,
            onStrictMode = { on -> approvalPrefs.approvalStrictMode = on; approvalsVersion++ },
            // Approvals rework (Guest 2026-10-26 10:18Z): Prudent / Auto / Libre, global + per project, all « Toujours » rules.
            levels = run {
                val list = projectsTabList(state.projects)
                com.jarves.mh.ui.settings.ApprovalLevelsUi(
                    global = approvalPrefs.approvalLevelGlobal ?: com.jarves.mh.hooks.ApprovalDefaults.NEW_PROJECT_LEVEL,
                    choices = list.associate { it.id to viewModel.approvalChoiceFor(it.id) },
                    followsDefault = approvalsDisk.first,
                    libreWarned = approvalPrefs.approvalLibreWarned,
                    always = approvalsDisk.second,
                    onSetGlobal = { level -> approvalPrefs.approvalLevelGlobal = level; approvalsVersion++ },
                    onSetChoice = { id, choice, follow -> viewModel.setProjectApprovalChoice(id, choice, follow); approvalsVersion++ },
                    onLibreWarned = { approvalPrefs.approvalLibreWarned = true },
                    onRevoke = { rule -> viewModel.toolBackends.revokeAlways(rule.slug, rule.display); approvalsVersion++ },
                )
            },
        )
    }
    val updates = com.jarves.mh.ui.settings.UpdatesUi(
        versionName = com.jarves.mh.BuildConfig.VERSION_NAME,
        checking = state.appUpdateChecking,
        checkFailed = state.appUpdateCheckFailed,
        lastCheckedAt = viewModel.lastAppUpdateCheckMillis(state),
        availableVersion = state.appUpdate?.versionName,
        status = state.appUpdateStatus,
        downloadedBytes = state.appUpdateDownloadedBytes,
        totalBytes = state.appUpdateTotalBytes,
        error = state.appUpdateError,
        onCheck = viewModel::checkForAppUpdateNow,
        onInstall = viewModel::installAppUpdate,
        onDismissError = viewModel::dismissAppUpdateError,
    )
    SettingsScreen(
        initialPage = initialPage,
        connectorsFromAgent = connectorsFromAgent,
        connectorsInitial = connectorsInitial,
        approvalsProject = approvalsProject,
        vault = androidx.compose.ui.platform.LocalContext.current.applicationContext.let { c ->
            remember(c) { runCatching { com.jarves.mh.outlaw.vault.KeystoreSecretVault.forApp(c) }.getOrNull() }
        },
        state = state,
        onSaveProvider = { profile, key ->
            viewModel.updateProvider(profile, key)
        },
        onDiscoverModels = viewModel::discoverModels,
        onValidateProvider = viewModel::validateProvider,
        onSetThemeMode = viewModel::setThemeMode,
        onSetLanguage = viewModel::setLanguage,
        onPing = viewModel::pingApi,
        onClearTerminal = viewModel::clearTerminal,
        getSavedApiKey = viewModel::getSavedApiKey,
        getSavedApiKeys = viewModel::getSavedApiKeys,
        onAddApiKey = viewModel::addApiKey,
        onActivateApiKey = viewModel::activateApiKey,
        onRemoveApiKey = viewModel::removeApiKey,
        onInstallDevStack = viewModel::installDevStack,
        onInstallOpenCode = viewModel::installOpenCode,
        onRemoveOpenCode = viewModel::uninstallOpenCode,
        onRemoveDevStack = viewModel::removeDevStack,
        onInstallAgent = viewModel::installAgent,
        onCheckAgentUpdates = viewModel::checkAgentUpdates,
        onUpdateAgent = viewModel::updateAgent,
        onStartAntigravityLogin = viewModel::startAntigravityLogin,
        onSubmitAntigravityCode = viewModel::submitAntigravityCode,
        onLogoutAntigravity = viewModel::logoutAntigravity,
        onRefreshAntigravityModels = viewModel::refreshAntigravityModels,
        onSetAntigravityModel = viewModel::setAntigravityModel,
        onSetAntigravityEffort = viewModel::setAntigravityEffort,
        initialDebugUpdateManifestUrl = viewModel.debugUpdateManifestUrl(),
        onSetDebugUpdateManifestUrl = viewModel::setDebugUpdateManifestUrl,
        onClearDebugUpdateManifestUrl = viewModel::clearDebugUpdateManifestUrl,
        onRefreshDiagnostics = viewModel::refreshDeveloperDiagnostics,
        onStopInactiveProcesses = viewModel::stopInactiveDeveloperProcesses,
        onClearRuntimeCache = viewModel::clearDeveloperRuntimeCache,
        onOpenAccount = onOpenAccount,
        onOpenMemorySkills = onOpenMemorySkills,
        onBack = onBack,
        approvals = approvals,
        updates = updates,
        linuxUpgrade = linuxUpgrade,
        onUpgradeLinux = viewModel::upgradeLinuxBase,
        onDismissLinuxUpgrade = viewModel::dismissLinuxUpgradeResult,
        // 0.2.0 AB5/AB6: the phone's computer — repair through the doctor, reset, « ne répond pas » with « Réessayer ».
        linuxComputer = remember(viewModel) {
            com.jarves.mh.ui.settings.ComputerActions(
                agentsThatStop = {
                    val chat = viewModel.state.value.runningChatId
                    if (chat == null) emptyList()
                    else com.jarves.mh.ui.myagents.agentStore(appContext.filesDir).all().filter { a -> a.tasks.any { it.chatId == chat } }.map { it.name }
                },
                onRepair = {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.jarves.mh.ui.settings.repairComputer(com.jarves.mh.outlaw.devtools.DevTools.forApp(appContext, viewModel.toolBackends.linuxExec, null).doctor)
                    }
                },
                onReset = { viewModel.resetLinux() },
                reachable = {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { val ex = viewModel.toolBackends.linuxExec; ex.available() && ex.run(listOf("true"), ex.toolsDir(), timeoutMs = 8_000).ok }.getOrDefault(false)
                    }
                },
            )
        },
    )
}

/** The Mission route's content until lane F1's Fil replaces it: the workspace in mission chrome. */
@Composable
private fun MissionWorkspace(
    state: AppUiState,
    viewModel: MainViewModel,
    onOpenSettings: () -> Unit,
    onOpenEngineKeys: () -> Unit = {},
    onOpenHermes: (() -> Unit)? = null,
    onOpenAgentPage: ((String) -> Unit)? = null,
) {
    // Critic F4 R3 NS-1: read off the main thread in the view model, not a Keystore decrypt per recomposition.
    val outlawSharedGemini by viewModel.outlaw.sharedGemini.collectAsStateWithLifecycle()
    val projectTrustRequest by viewModel.projectTrustRequest.collectAsStateWithLifecycle()
    // Brief R4 « Ordinateur »: the card shows the project terminal's tail (collected by the page itself, code critic R4 S1); « Mettre à jour » only when a newer
    // Linux base is really available (the same upgradeLinuxBase as Réglages › Linux).
    val computerUpgrade by viewModel.linuxUpgrade.collectAsStateWithLifecycle()
    val computerReset by viewModel.linuxReset.collectAsStateWithLifecycle()
    val computerFeed = com.jarves.mh.ui.myagents.AgentComputerFeed(
        terminal = viewModel.terminalLines,
        onUpgrade = if (computerUpgrade.upgradeAvailable) viewModel::upgradeLinuxBase else null,
        upgrading = computerUpgrade.phase is LinuxUpgradePhase.Running,
        // F4: « Réinitialiser Linux », only once a Linux is installed (the setup screen covers the rest).
        reset = computerReset,
        onReset = if (state.startupStage == StartupStage.READY || computerReset !is LinuxResetPhase.Idle) viewModel::resetLinux else null,
        onDismissResetError = viewModel::dismissLinuxResetError,
        canReset = viewModel::canResetLinux,
        // 0.2.0 K1/K2: the person's own server over SSH from the Ubuntu; « Créer pour moi » only with their own token.
        server = remember(viewModel) {
            val exec = viewModel.toolBackends.linuxExec
            val ssh = com.jarves.mh.outlaw.remote.ProotSshRunner(exec)
            val pins = com.jarves.mh.outlaw.remote.PrefsHostKeyPins(viewModel.getApplication())
            com.jarves.mh.ui.myagents.RemoteServerController(
                publicKey = { ssh.publicKey() },
                setupFor = { approve -> com.jarves.mh.outlaw.remote.RemoteSetup(ssh, pins, approve) },
                create = com.jarves.mh.outlaw.remote.CreateServerFlow(com.jarves.mh.outlaw.remote.HetznerApi()),
            )
        },
    )
    val outlawRuns by viewModel.outlaw.runs.collectAsStateWithLifecycle()
    val outlawHandBack by viewModel.outlaw.handBack.collectAsStateWithLifecycle()
    val outlawNotice by viewModel.outlaw.lastRunNotice.collectAsStateWithLifecycle()
    val outlawProjectId = state.activeProject?.id
    val outlawRun = if (state.agentKind == com.jarves.mh.model.AgentKind.OUTLAW && outlawProjectId != null) {
        OutlawRunActions(
            live = outlawRuns[outlawProjectId]?.live == true,
            hasBestPoint = outlawRuns[outlawProjectId]?.live == false && viewModel.outlaw.hasBestPoint(outlawProjectId),
            notice = viewModel.outlaw.runNotice(outlawProjectId, outlawNotice),
            onFinishWithoutVerifying = { viewModel.outlaw.finishWithoutVerifying(outlawProjectId) },
            onRestoreBest = { viewModel.outlaw.restoreBest(outlawProjectId) },
            handBack = outlawHandBack[outlawProjectId],
            onHandBackTaken = { viewModel.outlaw.takeHandBack(outlawProjectId) },
        )
    } else null
    // Lane P: the picker shows the Moteurs rows with the same real inputs as the « Moteurs » screen.
    val (pickerRows, pickerKeys) = enginePickerRows(state, viewModel, outlawSharedGemini)
    // OBSIDIAN: the Smart Tool Cards' « 📲 Installer l'APK » installs the project's latest debug APK (same path as the build sheet).
    val obsidianActions = remember(viewModel) {
        com.jarves.mh.ui.obsidian.ObsidianActions(installApk = { viewModel.performAndroidAction(com.jarves.mh.runtime.AndroidAction.INSTALL) })
    }
    // 2.0.0-beta2 (lane v2h): a key pasted in the composer is caught before it leaves (Coffre or masked, never sent raw).
    val keyGuard = viewModel.keyPasteGuard
    com.jarves.mh.ui.connect.KeyPasteGuardDialog(keyGuard)
    // Code critic B1 R2 S3: the engine's « Auto » becomes Libre only after the one-time Libre warning.
    val libreWarnFor by viewModel.libreWarnFor.collectAsStateWithLifecycle()
    if (libreWarnFor != null) {
        com.jarves.mh.ui.settings.SettingsGlassDialog(
            title = androidx.compose.ui.res.stringResource(R.string.appr_libre_warn_title),
            body = androidx.compose.ui.res.stringResource(R.string.appr_libre_warn_body),
            confirm = androidx.compose.ui.res.stringResource(R.string.appr_libre_warn_ok),
            destructive = true,
            onConfirm = { viewModel.answerLibreWarning(true) },
            dismissLabel = androidx.compose.ui.res.stringResource(R.string.action_cancel),
            onDismiss = { viewModel.answerLibreWarning(false) },
        )
    }
    // F5 (AUDIT A P1 #41): the broker's auto-decided calls, for the « Fait automatiquement » line under tool cards.
    val autoRanList = viewModel.toolBackends.autoRan()?.collectAsStateWithLifecycle()?.value
    val autoRan = state.activeProject?.slug?.let { s -> autoRanList?.let { s to it } }
    // 0.2.1: the « Auto » chip above the composer reads the project's level; its tap sets « Prudent ».
    val autoProject = state.activeProject?.id
    var autoTick by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val autoMode = androidx.compose.runtime.remember(autoProject, autoTick, state.activeProject) {
        autoProject?.let { id ->
            runCatching { viewModel.approvalChoiceFor(id) }.getOrNull()?.let { choice ->
                com.jarves.mh.ui.v021.AutoModeState(choice) { picked ->
                    viewModel.setProjectApprovalChoice(id, picked)
                    autoTick++
                }
            }
        }
    }
    androidx.compose.runtime.CompositionLocalProvider(com.jarves.mh.ui.obsidian.LocalObsidianActions provides obsidianActions, com.jarves.mh.ui.connect.LocalKeyPasteGuard provides keyGuard, LocalAutoRan provides autoRan, com.jarves.mh.ui.v021.LocalAutoMode provides autoMode) {
    WorkspaceScreen(
        onOpenAgentPage = onOpenAgentPage,
        onPinToHome = { viewModel.pinWebAppToHome() },
        computerFeed = computerFeed,
        onOpenHermes = onOpenHermes,
        onOpenEngineKeys = onOpenEngineKeys,
        outlawRun = outlawRun,
        state = state,
        liveStream = viewModel.liveStream,
        harnessActions = viewModel.harnessActions,
        onBack = { viewModel.closeProject(autoDeleteEmpty = false) },
        onSend = keyGuard::send,
        onStop = viewModel::stopTask,
        onSteerFollowUp = viewModel::steerQueuedFollowUp,
        onRemoveFollowUp = viewModel::removeQueuedFollowUp,
        onApproval = viewModel::answerApproval,
        onRefreshFiles = viewModel::refreshProjectFiles,
        onLoadProjectDirectory = viewModel::loadProjectDirectory,
        onCreateWorkspaceEntry = viewModel::createWorkspaceEntry,
        onRenameWorkspaceEntry = viewModel::renameWorkspaceEntry,
        onDeleteWorkspaceEntry = viewModel::deleteWorkspaceEntry,
        onUploadToWorkspace = viewModel::uploadToWorkspace,
        onShareWorkspaceFile = viewModel::shareWorkspaceFile,
        onSaveWorkspaceFileCopy = viewModel::saveWorkspaceFileCopy,
        onOpenFile = viewModel::openFile,
        onCloseFile = viewModel::closeFile,
        onBeginFileEdit = viewModel::beginFileEdit,
        onUpdateFileDraft = viewModel::updateFileDraft,
        onCancelFileEdit = viewModel::cancelFileEdit,
        onSaveFile = viewModel::saveOpenedFile,
        onReloadFile = viewModel::reloadOpenedFile,
        onDismissFileConflict = viewModel::dismissFileConflict,
        onKeepTurnChanges = viewModel::keepTurnChanges,
        onRevertTurnChanges = viewModel::revertTurnChanges,
        onReapplyTurnChanges = viewModel::reapplyTurnChanges,
        loadTurnFileDiff = viewModel::loadTurnFileDiff,
        onRerunInAuto = viewModel::rerunStalledTurnInAuto,
        onDismissReviewStall = viewModel::dismissReviewStall,
        onCreateChat = viewModel::createChat,
        onSwitchChat = viewModel::switchChat,
        onTerminalRun = viewModel::requestProjectTerminalCommand,
        onTerminalInput = viewModel::sendProjectTerminalInput,
        onTerminalInterrupt = viewModel::interruptProjectTerminalCommand,
        onTerminalPrepare = viewModel::prepareProjectTerminalCommand,
        onTerminalDraftConsumed = viewModel::consumeProjectTerminalDraft,
        onTerminalOpened = viewModel::openProjectTerminal,
        onInstallOpenCode = viewModel::installOpenCode,
        onStartAntigravitySignIn = viewModel::startAntigravityLogin,
        onSwitchAntigravityAccount = viewModel::switchAntigravityAccount,
        agyKeyActions = viewModel.agyKeyActions,
        projectTrustRequest = projectTrustRequest,
        onTrustProject = viewModel::trustProjectHooks,
        onDismissProjectTrust = viewModel::dismissProjectTrust,
        onSubmitAntigravityCode = viewModel::submitAntigravityCode,
        onRetry = viewModel::retryLastPrompt,
        onEditLast = viewModel::editLastPrompt,
        onRunPlan = viewModel::runProposedPlan,
        onSelectModel = viewModel::setAntigravityModel,
        onSelectEffort = viewModel::setAntigravityEffort,
        onSetMode = viewModel::setAntigravityMode,
        onRefreshModels = viewModel::refreshAntigravityModels,
        pickerRows = pickerRows,
        pickerOutlawKeys = pickerKeys,
        pickerOutlawSharedGemini = outlawSharedGemini,
        pickerActions = enginePickerActions(viewModel, pickerRows, onOpenEngineKeys),
        onRestoreCheckpoint = viewModel::restoreCheckpoint,
        onUndoRestore = viewModel::undoRestore,
        onDismissRestoreUndo = viewModel::dismissRestoreUndo,
        onResumeTask = viewModel::resumeInterruptedTask,
        onLoadOlderMessages = viewModel::loadOlderMessages,
        onNotificationAsk = viewModel::answerNotificationAsk,
        readProjectMemory = viewModel::readProjectMemory,
        onSaveProjectMemory = viewModel::saveProjectMemory,
        onSetVerify = viewModel::setVerifyEnabled,
        onSetVerifyCommand = viewModel::setVerifyCommand,
        onStartOpenCode = viewModel::startOpenCodeServer,
        onStopOpenCode = viewModel::stopOpenCodeServer,
        onTerminalStop = viewModel::stopProjectTerminalCommand,
        onTerminalClear = viewModel::clearProjectTerminal,
        onTerminalConfirm = viewModel::confirmProjectTerminalCommand,
        onTerminalCancel = viewModel::cancelProjectTerminalCommand,
        onUseSuggestedProjectRoot = viewModel::useSuggestedProjectRoot,
        onExportProject = viewModel::exportActiveProject,
        onAddAttachments = viewModel::addChatAttachments,
        onRemoveAttachment = viewModel::removePendingAttachment,
        onOpenAttachment = viewModel::openChatAttachment,
        onBuildAndRunAndroid = viewModel::buildAndRunAndroidApp,
        onAndroidAction = viewModel::performAndroidAction,
        onRefreshAndroidDashboard = viewModel::refreshAndroidDashboard,
        onShareAndroidApk = viewModel::shareAndroidApk,
        onSaveAndroidApk = viewModel::saveAndroidApk,
        onOpenAndroidAppDetails = viewModel::openInstalledAndroidAppDetails,
        onUninstallAndroidApp = viewModel::uninstallAndroidApp,
        onOpenAndroidIssue = viewModel::openAndroidIssue,
        onAndroidHealthFix = viewModel::performAndroidHealthFix,
        onRefreshAndroidHealth = viewModel::refreshAndroidHealth,
        onStartAndroidLogcat = viewModel::startAndroidLogcat,
        onStopAndroidLogcat = viewModel::stopAndroidLogcat,
        onToggleAndroidLogcatPause = viewModel::toggleAndroidLogcatPause,
        onClearAndroidLogcat = viewModel::clearAndroidLogcat,
        onAndroidLogcatQuery = viewModel::setAndroidLogcatQuery,
        onAndroidLogcatLevel = viewModel::setAndroidLogcatLevel,
        onOpenAndroidLogLine = viewModel::openAndroidLogLine,
        onCancelAndroidBuild = viewModel::cancelAndroidBuild,
        onCleanAndroid = viewModel::cleanAndroidProject,
        onInstallAndroidTools = { viewModel.installDevStack(DevStack.ANDROID) },
        onDeleteChat = viewModel::deleteChat,
    )
    }
}

/** The Outlaw mark (sliced star), the same art as the launcher icon and splash. */
@Composable
internal fun BrandMark(modifier: Modifier = Modifier, compact: Boolean = false) {
    OutlawLogo(modifier, size = if (compact) 28.dp else 56.dp, contentDescription = stringResource(R.string.app_name))
}


/** R3-M1: the effort the composer pill shows, always the one the run uses ([com.jarves.mh.runtime.AgyEffort.effective]). */
internal fun composerEffortFor(model: String, chosen: String): String? =
    com.jarves.mh.runtime.AgyEffort.effective(model, chosen)

/** The model pill under the composer: agy's live model + effort + mode; null for agents without a sheet. */
@Composable
internal fun composerModelFor(state: AppUiState): ComposerModel? {
    if (state.agentKind != AgentKind.ANTIGRAVITY) {
        // Lane P: every engine has its chip; it opens the « Moteur et modèle » picker.
        return ComposerModel(
            label = com.jarves.mh.ui.composer.composerEngineLabel(state.agentKind, state.provider)
                ?: return null,
            effortLabel = null,
            mode = com.jarves.mh.harness.AgyMode.AUTO,
        )
    }
    // FL6: on the Gemini key a leftover Google-mode model is not sent; the pill says what runs.
    val launchModel = agyLaunchModel(state.antigravityModel, state.agyKey.active)
    val name = launchModel.takeIf(String::isNotBlank)?.let { ModelNames.parse(it) }
    return ComposerModel(
        label = name?.label ?: stringResource(R.string.chat_model_default),
        // R3-M1: the effort the run really sends (none for a model without an effort ladder).
        effortLabel = agyEffortLabelRes(composerEffortFor(state.antigravityModel, state.antigravityEffort))?.let { stringResource(it) },
        mode = state.antigravityMode,
        actMode = state.antigravityActMode,
    )
}

/**
 * UXA DS-E #4 (DESIGN_AUDIT #4): the « Annuler » snackbar sat 72 dp up while the floating tab bar takes 62 dp + 8 dp above
 * and below it, so the snackbar covered the bar. Clearance = tab bar 62 + 8 + 8 + 12 dp of air = 90 dp.
 */
internal val SnackbarAboveTabBar = com.jarves.mh.ui.design.ios.IosMetrics.tabBarHeight + 28.dp

/** UXV1 (D-UXV1-1): the Agents tab's live inputs, read from the same controllers the pages they open use. */
@Composable
private fun AgentsHubRoute(
    state: AppUiState,
    viewModel: MainViewModel,
    projectId: String?,
    onOpenEngine: (com.jarves.mh.ui.engines.EngineId) -> Unit,
    onOpenHermes: () -> Unit,
    onBack: () -> Unit,
    /** v23-int (decision 3c): DeepSeek Harness's « wrong level » pane opens this project's level in Réglages. */
    onOpenProjectMode: (String) -> Unit = {},
) {
    // Critic F4 R3 NS-1: read off the main thread in the view model, not a Keystore decrypt per recomposition.
    val outlawSharedGemini by viewModel.outlaw.sharedGemini.collectAsStateWithLifecycle()
    val acp by viewModel.acpAuth.ui.collectAsStateWithLifecycle()
    val keys by viewModel.outlaw.keys.collectAsStateWithLifecycle()
    val configured = remember(state.agentKind, state.activeApiKeyName, state.provider) {
        listOf(AgentKind.CLAUDE_CODE, AgentKind.DEEPSEEK_HARNESS).associateWith { viewModel.providerConfigured(it) }
    }
    val rows = com.jarves.mh.ui.engines.buildEngineRows(
        com.jarves.mh.ui.engines.EngineInputs(
            state = state,
            acp = acp,
            acpHasToken = viewModel.acpAuthActions.hasToken,
            outlawKeys = keys,
            outlawSharedGemini = outlawSharedGemini,
            providerConfigured = { configured[it] == true },
        ),
    )
    LaunchedEffect(Unit) { viewModel.outlaw.ensureSelfImprove() }
    val selfImprove by viewModel.outlaw.selfImprove.collectAsStateWithLifecycle()
    val selfState = selfImprove?.state?.collectAsStateWithLifecycle()?.value
    var webUi by rememberSaveable { mutableStateOf<String?>(null) }
    com.jarves.mh.ui.agents.AgentsHubScreen(
        com.jarves.mh.ui.agents.AgentsHubUi(
            engines = rows,
            selfImproveOff = selfState?.off,
            openCodeInstalled = state.openCodeInstalled,
            dshInstalled = state.installedAgentVersions.containsKey(AgentKind.DEEPSEEK_HARNESS),
            // v23-int (critic F1 S6): the same rule as the memory page (HermesTabRoute): no project or a free chat = global.
            memoryGlobal = com.jarves.mh.ui.hermes.hermesProjectFor(projectId) { id ->
                state.projects.firstOrNull { it.id == id }?.kind == com.jarves.mh.model.ProjectKind.QUICK_PROJECT
            } == null,
            onOpenEngine = onOpenEngine,
            onOpenHermes = onOpenHermes,
            // The same switch as the Studio's self-improvement (HarnessStore.off): on = not off.
            onSetSelfImprove = { on -> selfImprove?.setOff(!on) },
            onOpenWebUi = { id -> webUi = id.name },
            onBack = onBack,
        ),
    )
    webUi?.let { name ->
        EngineWebUiSheet(
            state = state,
            viewModel = viewModel,
            engine = com.jarves.mh.ui.engines.EngineId.valueOf(name),
            projectId = projectId,
            onDismiss = { webUi = null },
            onOpenProjectMode = onOpenProjectMode,
        )
    }
}

