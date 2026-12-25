package com.jarves.mh.ui.myagents

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.jarves.mh.outlaw.agents.AgentBrief
import com.jarves.mh.outlaw.agents.AgentTask
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.agents.PersonalAgentStore
import com.jarves.mh.ui.MainViewModel
import com.jarves.mh.ui.motion.LocalReducedMotion
import java.io.File
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** The agents' folder under the app's private files (one per install). */
fun agentStore(filesDir: File): PersonalAgentStore = PersonalAgentStore(File(filesDir, "outlaw-agents"))

/**
 * 0.2.0 Z3/Z4: the first-days lines of a brief — the main agent's very first chat (no task yet) asks what the person works
 * on and suggests one agent; and at most one tip a day during the five days after install (the day is spent once given).
 */
fun firstDaysBrief(context: android.content.Context, agent: PersonalAgent, isMain: Boolean, now: Long = System.currentTimeMillis()): String = buildString {
    if (isMain && agent.tasks.isEmpty()) append(com.jarves.mh.outlaw.agents.FirstDays.FIRST_CHAT)
    val prefs = context.getSharedPreferences("outlaw_first_days", android.content.Context.MODE_PRIVATE)
    val installed = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime }.getOrDefault(0L)
    val day = com.jarves.mh.outlaw.agents.FirstDays.tipIndex(installed, prefs.getInt("lastTipDay", -1), now) ?: return@buildString
    append(com.jarves.mh.outlaw.agents.FirstDays.tipLine(context.getString(R_TIPS[day])))
    prefs.edit().putInt("lastTipDay", day).apply()
}

/** 0.2.0 AD4: a Bibliothèque item opens — a link in the browser, a file of the agent's latest project with the phone's viewer. */
internal fun openLibraryItem(context: android.content.Context, viewModel: com.jarves.mh.ui.MainViewModel, agent: PersonalAgent, item: com.jarves.mh.outlaw.agents.LibraryItem) {
    runCatching {
        val intent = if (item.kind != com.jarves.mh.outlaw.agents.LibraryItem.Kind.FILE) {
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(item.target))
        } else {
            val projectId = agent.tasks.maxByOrNull { it.startedAt }?.projectId ?: return
            val project = viewModel.state.value.projects.firstOrNull { it.id == projectId } ?: return
            val root = viewModel.projectWorkspaceRoot(project)
            val f = java.io.File(root, item.target).canonicalFile
            if (!f.isFile || !f.path.startsWith(root.canonicalPath)) return
            val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", f)
            android.content.Intent(android.content.Intent.ACTION_VIEW, uri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private val R_TIPS = intArrayOf(
    com.jarves.mh.R.string.v020_tip_1, com.jarves.mh.R.string.v020_tip_2, com.jarves.mh.R.string.v020_tip_3,
    com.jarves.mh.R.string.v020_tip_4, com.jarves.mh.R.string.v020_tip_5,
)

/** 0.2.0 Éclore: creates the proposed agent (its flat avatar, its tag, its never-list); rights are not part of it. */
fun createFromProposal(store: PersonalAgentStore, p: com.jarves.mh.outlaw.agents.HatchProposal): com.jarves.mh.outlaw.agents.PersonalAgent =
    store.create(p.name, p.role, com.jarves.mh.outlaw.agents.AgentGlyph.BOT, p.face.color, null, face = p.face, title = p.title, never = p.never)

/** 2.2 (design B1 R1 S8): an agent page asked for from the chat header's menu; the Agents space opens it once. */
object AgentPageRequest {
    val pending = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
}

/** 0.1.1 groups: [AgentPageRequest] for a group's page carries « g: » before the group id. */
const val GROUP_PAGE_PREFIX = "g:"

/** The archived agents' chats (code critic B1 R2 M3), newest first, for Agents › « Archivés ». */
internal fun archivedRows(archived: List<PersonalAgent>, words: com.jarves.mh.ui.design.RelativeTime.Words = com.jarves.mh.ui.design.RelativeTime.Words.NONE): List<AgentTaskRowUi> =
    archived.flatMap { a -> a.tasks.map { t -> a to t } }
        .sortedByDescending { it.second.startedAt }
        .map { (a, t) -> AgentTaskRowUi(a, t.projectId, t.chatId, t.title, false, whenLabel(t.startedAt, words = words), startedAt = t.startedAt) }

/** F5 (AUDIT A P1 #11): the chats running now — the open one (when it runs) and the run slot's holder, wherever it is. */
internal fun runningChats(openRunning: Pair<String, String>?, slotRunning: com.jarves.mh.ui.poste.PosteRow?): Set<Pair<String, String>> =
    setOfNotNull(openRunning, slotRunning?.let { it.projectId to it.missionId })

/** 0.2.2 polish A1: « 14:02 » today, « Hier », « mardi », « 31 oct. » — never « 31/10/2026 » ([com.jarves.mh.ui.design.RelativeTime]). */
internal fun whenLabel(at: Long, now: Long = System.currentTimeMillis(), words: com.jarves.mh.ui.design.RelativeTime.Words = com.jarves.mh.ui.design.RelativeTime.Words.NONE): String =
    com.jarves.mh.ui.design.RelativeTime.format(at, now, words)

/**
 * Builds the rows of the Agents space from the store and the app state. Pure apart from the clock (unit-testable):
 * a task is « running » when it is the open chat of the open project and a run holds it.
 */
internal fun agentRows(agents: List<PersonalAgent>, runningKey: Pair<String, String>?, words: com.jarves.mh.ui.design.RelativeTime.Words = com.jarves.mh.ui.design.RelativeTime.Words.NONE): Pair<List<AgentRowUi>, List<AgentTaskRowUi>> =
    agentRows(agents, setOfNotNull(runningKey), words)

/**
 * F5 (AUDIT A P1 #11): [running] = every (project, chat) whose turn runs now — the run slot's holder (any project, a
 * routine included) and the open chat — not only the chat on screen.
 */
internal fun agentRows(agents: List<PersonalAgent>, running: Set<Pair<String, String>>, words: com.jarves.mh.ui.design.RelativeTime.Words = com.jarves.mh.ui.design.RelativeTime.Words.NONE): Pair<List<AgentRowUi>, List<AgentTaskRowUi>> {
    val tasks = agents.flatMap { a -> a.tasks.map { t -> a to t } }
        .sortedByDescending { it.second.startedAt }
        .map { (a, t) -> AgentTaskRowUi(a, t.projectId, t.chatId, t.title, (t.projectId to t.chatId) in running, whenLabel(t.startedAt, words = words), startedAt = t.startedAt) }
    val rows = agents.sortedByDescending { a -> a.tasks.maxOfOrNull { it.startedAt } ?: a.createdAt }.map { a ->
        val last = a.tasks.maxByOrNull { it.startedAt }
        AgentRowUi(
            agent = a,
            lastLine = last?.title,
            running = a.tasks.any { (it.projectId to it.chatId) in running },
            whenLabel = last?.let { whenLabel(it.startedAt, words = words) },
            at = last?.startedAt,
        )
    }
    return rows to tasks
}

/**
 * The Agents space as the app shows it (drawer › Agents): list, tasks, create, and one agent's page. Giving an agent a
 * task starts an ordinary Outlaw chat — in the open project, or a free chat — whose brief is the agent's persona and
 * memory then the task ([AgentBrief.compose]); the run goes on in the background like every run.
 */
@Composable
fun MyAgentsRoute(viewModel: MainViewModel, onBack: () -> Unit, onOpenChat: (projectId: String, chatId: String) -> Unit) {
    val context = LocalContext.current
    val store = remember { agentStore(context.filesDir) }
    var version by remember { mutableIntStateOf(0) }
    // 2.0.0-beta2: the six mascot agents arrive once per install, beside (never instead of) the person's own agents;
    // B4.3: then the ready-made ones (Rétro-ingénierie), each once per install the same way.
    androidx.compose.runtime.LaunchedEffect(store) {
        val res = context.resources
        val defaults = MASCOT_SPECS.map { s ->
            com.jarves.mh.outlaw.agents.DefaultAgent(
                s.mascot, s.mascot.displayName,
                res.getString(com.jarves.mh.R.string.v2b2_agent_default_role, res.getString(s.specialtyRes), res.getString(s.roleRes)),
                s.glyph, s.hue,
            )
        } + READY_MADE_SPECS.map { r ->
            // B4.3: the ready-made agents beside the six (once per install each), their Cerveau pinned.
            com.jarves.mh.outlaw.agents.DefaultAgent(null, res.getString(r.nameRes), res.getString(r.roleRes), r.glyph, r.hue, brain = r.brain, key = r.key)
        }
        val added = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store.seedDefaults(defaults) }
        if (added.isNotEmpty()) version++
    }
    val agents = remember(version) { store.all() }
    val archivedAgents = remember(version) { store.archived() }
    val timeWords = com.jarves.mh.ui.design.relativeWords()
    val archived = remember(archivedAgents, timeWords) { archivedRows(archivedAgents, timeWords) }
    val state by viewModel.state.collectAsState()
    val runningKey = state.activeProject?.id?.let { p -> state.activeChatId?.let { c -> if (state.isRunning) p to c else null } }
    val posteUi by viewModel.poste.state.collectAsState()
    val running = remember(runningKey, posteUi.running) { runningChats(runningKey, posteUi.running) }
    val (baseRows, tasks) = remember(agents, running, timeWords) { agentRows(agents, running, timeWords) }
    // 2.0.0-beta2 agents B: each agent's last answer (preview, « t’attend »), read off the main thread from its chat.
    var lastWords by remember { mutableStateOf<Map<String, AgentLastWord>>(emptyMap()) }
    androidx.compose.runtime.LaunchedEffect(agents) {
        lastWords = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { agentLastWords(context.filesDir, agents) }
    }
    // 0.2.0 N2: an unread dot when the agent did something on its own since the person last opened it.
    val seen = remember(context) { com.jarves.mh.outlaw.agents.AgentSeen.forApp(context) }
    // 0.2.2 item 3: a running agent's row says its real step (the chat header's mapping), from the running turn's latest step.
    val liveLatest = state.activity.lastOrNull { it.kind != com.jarves.mh.model.ActivityKind.EARLIER }
    val liveStreaming = state.messages.lastOrNull()?.let { !it.fromUser && it.text.isNotBlank() } == true
    val rows = remember(baseRows, lastWords, version, liveLatest, liveStreaming) {
        baseRows.map { r -> (lastWords[r.agent.id]?.let { w -> r.copy(preview = w.preview, waiting = w.waiting) } ?: r).copy(unread = seen.unread(r.agent)) }
            .map { r -> if (r.running) r.copy(step = com.jarves.mh.ui.v022.LiveStatus.of(true, false, liveLatest, liveStreaming)) else r }
    }
    // 0.2.5 item 9 (Paperclip): the team's goal and tickets; a ticket for an agent starts it on the work at once.
    remember(context) { TeamWorkStore.init(context.filesDir) }
    val teamBoard by TeamWorkStore.board.collectAsState()
    val teamUi = TeamWorkUi(
        board = teamBoard,
        agents = agents,
        onGoal = { g -> TeamWorkStore.update { it.copy(goal = g.trim().ifBlank { null }) } },
        onCreate = { title, who ->
            val id = "t" + java.lang.Long.toString(System.currentTimeMillis(), 36)
            val b = TeamWorkStore.update { com.jarves.mh.outlaw.team.TeamWork.create(it, id, title, who, System.currentTimeMillis()) }
            agents.firstOrNull { it.id == who }?.let { a ->
                dispatchDelegation(viewModel, store, null, com.jarves.mh.outlaw.agents.AgentDelegation(listOf(a.name), ticketBrief(context, title.trim(), b.goal)))
                version++
            }
        },
        onMove = { id, to -> TeamWorkStore.update { com.jarves.mh.outlaw.team.TeamWork.move(it, id, to, System.currentTimeMillis()) } },
        onComment = { id, text ->
            val b = TeamWorkStore.update { com.jarves.mh.outlaw.team.TeamWork.comment(it, id, com.jarves.mh.outlaw.team.TeamWork.PERSON, text, System.currentTimeMillis()) }
            // 0.2.6 item 1 (Paperclip `issue_comment_mentioned`): the person spoke — the ticket's relay starts again, and
            // each teammate the comment names (@Nom) is put on the ticket with the comment as its task.
            TeamWorkStore.relay(id, context).onPerson()
            val title = b.tickets.firstOrNull { it.id == id }?.title.orEmpty()
            val team = agents.map { com.jarves.mh.outlaw.agents.BuzzRoom.Member(it.id, it.name) }
            com.jarves.mh.outlaw.team.TeamWork.mentioned(text, com.jarves.mh.outlaw.team.TeamWork.PERSON, team).forEach { who ->
                dispatchDelegation(viewModel, store, null, com.jarves.mh.outlaw.agents.AgentDelegation(listOf(who.name), com.jarves.mh.ui.AppStrings.get(context, com.jarves.mh.R.string.v026_team_mention_person, title, text.trim())))
                version++
            }
        },
    )
    var tab by rememberSaveable { mutableStateOf(MyAgentsEntry.consume() ?: AgentsTab.CHAT) }
    // 0.2.3: the drawer's « Tâches » while this space is already open.
    val asked = MyAgentsEntry.request
    androidx.compose.runtime.LaunchedEffect(asked) { MyAgentsEntry.consume()?.let { tab = it } }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    // « Page de l’agent » from a chat header: opened once, then forgotten.
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    val pendingPage by AgentPageRequest.pending.collectAsState()
    androidx.compose.runtime.LaunchedEffect(pendingPage, agents) {
        val p = pendingPage
        if (p != null && agents.any { it.id == p }) { open = p; AgentPageRequest.pending.value = null }
        // 0.1.1 groups: the group header's pill asks for the group's page (members, name) as « g:<id> ».
        if (p != null && p.startsWith(GROUP_PAGE_PREFIX)) { group = p.removePrefix(GROUP_PAGE_PREFIX); AgentPageRequest.pending.value = null }
    }
    var settings by rememberSaveable { mutableStateOf(false) }
    // 2.0.0-beta2 agents B: groups of agents (« » = a new group, null = none open).
    val groupStore = remember { com.jarves.mh.outlaw.agents.AgentGroupStore(File(context.filesDir, "outlaw-agents")) }
    val groups = remember(version) { groupStore.prune(agents.map { it.id }.toSet()); groupStore.all() }
    val groupRows = remember(groups, agents) {
        groups.map { g ->
            AgentGroupRowUi(g, g.members.mapNotNull { id -> agents.firstOrNull { it.id == id } }, last = g.thread?.let { groupLastWord(context.filesDir, it) })
        }
    }
    val reduced = LocalReducedMotion.current
    AnimatedContent(
        targetState = open,
        transitionSpec = {
            if (reduced) fadeIn(com.jarves.mh.ui.motion.OutlawSprings.crossfadeReduced()) togetherWith fadeOut(com.jarves.mh.ui.motion.OutlawSprings.crossfadeReduced())
            else if (targetState != null) (slideInHorizontally(com.jarves.mh.ui.motion.OutlawSprings.spec(com.jarves.mh.ui.motion.OutlawSprings.enter)) { it } + fadeIn()) togetherWith (slideOutHorizontally { -it / 4 } + fadeOut())
            else (slideInHorizontally { -it / 4 } + fadeIn()) togetherWith (slideOutHorizontally(com.jarves.mh.ui.motion.OutlawSprings.spec(com.jarves.mh.ui.motion.OutlawSprings.enter)) { it } + fadeOut())
        },
        label = "agents-push",
    ) { id ->
        val agent = id?.let { a -> agents.firstOrNull { it.id == a } }
        val openGroup = group
        if (openGroup != null) {
            val g = groups.firstOrNull { it.id == openGroup }
            AgentGroupScreen(
                g,
                agents.filterNot { it.hidden },
                AgentGroupActions(
                    onBack = { group = null },
                    // F5 (AUDIT A P1 #21): the group closes only when every member got the message; otherwise it stays
                    // with the message and « n sur N envoyés », and the next send goes to the members left.
                    // 0.1.1 groups (Guest 31 Oct): the message goes to the group's ONE conversation, where every member
                    // answers in turn; a group not saved yet is saved first (named after its members).
                    onSendTo = { members, message ->
                        val ms = members.filter { m -> agents.any { it.id == m } }
                        val target = when {
                            g == null -> groupStore.create("", ms, ms.mapNotNull { m -> agents.firstOrNull { it.id == m }?.name }.joinToString(", "))
                            g.members != ms -> { groupStore.update(g.id, g.name, ms); groupStore.all().firstOrNull { it.id == g.id } }
                            else -> g
                        }
                        val sent = if (target == null) 0 else sendToGroup(viewModel, store, groupStore, target, message)
                        if (sent > 0) { version++; group = null }
                        sent
                    },
                    onSave = { name, members, hue ->
                        if (g == null) groupStore.create(name, members, name, hue) else groupStore.update(g.id, name, members, hue)
                        version++
                        group = null
                    },
                    onDelete = g?.let { gg -> { groupStore.delete(gg.id); version++; group = null } },
                    onCreateAgent = { group = null; tab = AgentsTab.CREATE },
                    // F5 (AUDIT A P2 #68): the group being made or edited is kept (saved) before the creator opens.
                    onCreateAgentKeeping = { name, members, hue ->
                        if (members.isNotEmpty()) {
                            if (g == null) groupStore.create(name, members, name, hue) else groupStore.update(g.id, name, members, hue)
                            version++
                        }
                        group = null
                        tab = AgentsTab.CREATE
                    },
                ),
            )
        } else if (agent == null) {
            MyAgentsScreen(
                MyAgentsUi(rows = rows, tasks = tasks, tab = tab, groups = groupRows, engines = AgentEngineBridge.facts(state, viewModel.preferences.geminiCliModel, androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.engine_gemini_model_auto)), archived = archived, archivedAgents = archivedAgents),
                MyAgentsActions(
                    team = teamUi,
                    onRestoreAgent = { id -> store.restore(id); version++ },
                    onCreateAgent = { name, role, look, engine ->
                        // 2.2: the new creator — a shape-and-face avatar or a mascot, its outfit, its model.
                        val hue = look.face?.color ?: look.tint ?: MASCOT_SPECS.firstOrNull { it.mascot == look.mascot }?.hue ?: com.jarves.mh.outlaw.agents.AgentHue.INDIGO
                        val created = store.create(
                            name, role, com.jarves.mh.outlaw.agents.AgentGlyph.BOT, hue, look.mascot,
                            outfit = look.outfit, tint = look.tint, face = look.face, emoji = look.emoji, engine = engine, photo = look.photo,
                        )
                        version++
                        tab = AgentsTab.CHAT
                        com.jarves.mh.ui.agents.MascotArrival.fresh(created.id)
                        open = created.id
                    },
                    // 0.2.0 Éclore EC1: the guided conversation's « Créer » — its look, its never-list; the arrival plays.
                    onHatch = { p ->
                        val created = createFromProposal(store, p)
                        AgentCopyHub.ensure(created, viewModel.state.value.activeProject?.id)
                        version++
                        tab = AgentsTab.CHAT
                        com.jarves.mh.ui.agents.MascotArrival.fresh(created.id)
                        open = created.id
                    },
                    onBack = onBack,
                    onTab = { tab = it },
                    onOpenAgent = { open = it },
                    onOpenTask = onOpenChat,
                    onCreate = { name, role, glyph, hue, mascot ->
                        val created = store.create(name, role, glyph, hue, mascot)
                        AgentCopyHub.ensure(created, viewModel.state.value.activeProject?.id)
                        version++
                        tab = AgentsTab.CHAT
                        com.jarves.mh.ui.agents.MascotArrival.fresh(created.id)
                        open = created.id
                    },
                    onCreateLook = { name, role, title, look ->
                        val hue = look.tint ?: MASCOT_SPECS.firstOrNull { it.mascot == look.mascot }?.hue ?: com.jarves.mh.outlaw.agents.AgentHue.INDIGO
                        val created = store.create(name, role, com.jarves.mh.outlaw.agents.AgentGlyph.BOT, hue, look.mascot)
                        store.update(created.id) { it.withSettings(created.name, title, role, look, hidden = false) }
                        AgentCopyHub.ensure(created, viewModel.state.value.activeProject?.id)
                        version++
                        tab = AgentsTab.CHAT
                        com.jarves.mh.ui.agents.MascotArrival.fresh(created.id)
                        open = created.id
                    },
                    onDiscuss = { id ->
                        seen.markSeen(id); version++
                        val last = agents.firstOrNull { it.id == id }?.tasks?.maxByOrNull { it.startedAt }
                        if (last != null) onOpenChat(last.projectId, last.chatId) else open = id
                    },
                    onSetHidden = { id, hidden -> store.update(id) { it.copy(hidden = hidden) }; version++ },
                    onSetPinned = { id, pin -> if (!pin || com.jarves.mh.outlaw.agents.AgentPins.canPin(agents)) { store.update(id) { it.copy(pinned = pin) }; version++ } },
                    // 0.2.0 Y1: Dupliquer (same look, role and never-list, no tasks, no memory) · Sections (its page) ·
                    // Renommer (its « Modifier ») · Supprimer (archived, after the confirmation).
                    agentMenu = AgentMenuActions(
                        onDuplicate = { id ->
                            agents.firstOrNull { it.id == id }?.let { a ->
                                val copyName = context.getString(com.jarves.mh.R.string.v020_copy_name, a.name).take(40)
                                val made = store.create(copyName, a.role, com.jarves.mh.outlaw.agents.AgentGlyph.BOT, com.jarves.mh.outlaw.agents.AgentHue.INDIGO)
                                store.update(made.id) { com.jarves.mh.outlaw.agents.duplicateOf(a, it) }
                                version++
                            }
                        },
                        onSections = { id -> open = id },
                        onRename = { id -> open = id; settings = true },
                        onDelete = { id -> viewModel.archiveAgent(id) { version++ } },
                    ),
                    // 0.1.1 groups: a group with a conversation opens it (one row = one group thread); a new one opens its page.
                    onOpenGroup = { gid ->
                        val t = gid?.let { id -> groups.firstOrNull { it.id == id }?.thread }
                        if (t != null) onOpenChat(t.projectId, t.chatId) else group = gid ?: ""
                    },
                ),
            )
        } else if (settings) {
            AgentSettingsScreen(
                agent,
                AgentSettingsActions(
                    onBack = { settings = false },
                    onSave = { edited -> store.update(agent.id) { edited }; version++; settings = false; if (edited.hidden) open = null },
                ),
                engines = AgentEngineBridge.facts(state, viewModel.preferences.geminiCliModel, androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.engine_gemini_model_auto)),
            )
        } else {
            val memory = remember(agent.id, version) { store.memory(agent.id) }
            val schedules = com.jarves.mh.outlaw.run.Autonomy.schedules
            val scheduleList by (schedules?.list ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.jarves.mh.outlaw.run.TaskSchedule>()) }).collectAsState()
            val routines = scheduleList.filter { it.id in agent.routines }.map { routineUi(it, agent.name) }
            val noChat = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.f5_r_no_chat)
            val testNotStarted = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.f5_r_test_not_started)
            // 0.2.0 X3: one way to add a routine, with or without its « nouveau mail » words.
            val mailConnected = remember { com.jarves.mh.outlaw.run.MailTrigger.available(context) }
            fun addRoutine(name: String, instruction: String, hour: Int, minute: Int, repeat: com.jarves.mh.outlaw.run.ScheduleRepeat, day: Int, words: String?): String? {
                val schedules = schedules ?: return noChat

                            // F5 (AUDIT A P1 #12): a routine runs in the agent's own last chat; an agent with none gets a
                            // chat of its own (never the chat that happens to be open, which may be another agent's).
                            val target = when (val r = routineChat(agent, viewModel.state.value.activeProject?.id)) {
                                is RoutineChat.Existing -> r.projectId to r.chatId
                                is RoutineChat.Create -> viewModel.createAgentChat(r.inProject, agent.name)?.also { (p, c) ->
                                    store.recordTask(agent.id, AgentTask(p, c, name.take(80), System.currentTimeMillis()))
                                }
                            }
                            return if (target == null) viewModel.state.value.toastMessage?.also { viewModel.consumeToast() } ?: noChat
                            else runCatching {
                                // v21 (hf2 critic S4): the routine keeps what was typed and the agent's id; its brief (with
                                // the memory as of each run) is put around it when it fires (Schedules.agentPrompt).
                                val s = schedules.add(
                                    target.first, target.second, agent.name + " · " + name,
                                    com.jarves.mh.outlaw.connect.KeyDetector.redact(instruction.trim()), com.jarves.mh.hooks.ProjectApprovalMode.DEMANDER,
                                    hour, minute, repeat, dayOfWeek = day, agentId = agent.id, mailMatch = words,
                                )
                                store.update(agent.id) { it.copy(routines = it.routines + s.id) }
                                version++
                                null
                            }.getOrElse { e -> e.message ?: noChat }
                                    }
            // F5 S7: « Tester » fires the routine through the same path as its scheduled run (Schedules.runNow).
            val routineScope = androidx.compose.runtime.rememberCoroutineScope()
            val notStarted = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.f5_agent_task_not_started)
            // F5 (AUDIT A P1 #10): returns null when the task left, else why it did not (the page shows it and keeps the
            // text). The agent's engine is switched only for a start that was accepted; a refused start puts it back.
            val runTask: (String) -> String? = runTask@{ task ->
                // 2.0.0-beta2 agents B: the main agent's brief names its colleagues (it may hand them work).
                val team = if (com.jarves.mh.outlaw.agents.mainAgentOf(agents)?.id == agent.id) agents.filter { it.id != agent.id && !it.hidden }.map { it.name } else emptyList()
                // 2.0.0-beta2 (lane v2h): connectors + mailbox lines first (no key in chat, no direct send).
                val connect = runCatching { com.jarves.mh.outlaw.connect.AgentConnectBrief.forAgent(com.jarves.mh.outlaw.connect.ConnectorEnv.forApp(context), agent.id) }.getOrDefault("")
                // hf2 (Guest 15:41Z): the bubble, the chat title and a free chat's name are what the person typed; the
                // brief (connectors, persona, memory, blocks, « Tâche : ») goes to the engine only, once.
                // 0.2.0 Z3/Z4: the main agent's first chat asks what the person works on; one tip a day the first 5 days.
                val firstDays = firstDaysBrief(context, agent, isMain = team.isNotEmpty() || com.jarves.mh.outlaw.agents.mainAgentOf(agents)?.id == agent.id)
                val wrap0 = AgentBrief.wrap(agent, store.memory(agent.id), team = team, connect = connect, brain = com.jarves.mh.outlaw.brain.AgentBrain.blockFor(agent, task), firstDays = firstDays, shared = SharedFactsStore.briefLine(context), need = task)
                val shown = task.trim()
                // 0.2.6 item 1: its own copy of the open project (made now if it has none: its next task works there).
                val copyLine = AgentCopyHub.briefFor(context, agent, viewModel.state.value.activeProject?.id)
                val wrap = if (copyLine.isEmpty()) wrap0 else wrap0.copy(before = wrap0.before + copyLine)
                val plan = AgentEngineBridge.plan(agent, viewModel.state.value, viewModel.preferences.geminiCliModel)
                val error = launchAgentTask(plan, viewModel.agentTaskLaunch(plan.modelEngine) {
                    val projectId = viewModel.state.value.activeProject?.id
                    if (projectId != null) viewModel.startMission(projectId, shown, wrap = wrap) else viewModel.startFreeChat(shown, wrap = wrap)
                }, notStarted)
                if (error != null) return@runTask error
                // 2.2: the switch to the agent's own engine (or its fallback) is said once the task has left.
                announceAgentEngine(plan, agent, context)
                val s = viewModel.state.value
                val p = s.activeProject?.id
                val c = s.activeChatId
                if (p != null && c != null) {
                    store.recordTask(agent.id, AgentTask(p, c, shown.lineSequence().first().take(80), System.currentTimeMillis()))
                    version++
                    onOpenChat(p, c)
                }
                null
            }
            // B4H2: a Cerveau chosen or changed seeds the agent at once (its pack's cases in the Vécu, its core in the
            // Mémoire; the old pack's seeds go), so the page shows them as soon as the sheet closes.
            val brainRows = rememberAgentBrainRows(agent, onSeeded = { version++ }, toolBackends = viewModel.toolBackends) { slug ->
                // B4.3: the person's pick (or « none ») is theirs: the role never overrides it again.
                store.update(agent.id) { com.jarves.mh.outlaw.brain.BrainAuto.pick(it, slug) }
                store.all().firstOrNull { it.id == agent.id }?.let { com.jarves.mh.outlaw.brain.AgentBrain.seed(context, store, it) }
                version++
            }
            // 0.2.0 D4: the connectors any agent can use (connected ones), « Retirer l’accès » = the Connecteurs' own disconnect.
            val connectorEnv = remember { com.jarves.mh.outlaw.connect.ConnectorEnv.forApp(context) }
            var connectorsVersion by remember { mutableIntStateOf(0) }
            val connectorScope = androidx.compose.runtime.rememberCoroutineScope()
            val agentConnectors by androidx.compose.runtime.produceState(emptyList<AgentConnectorUi>(), connectorsVersion) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.jarves.mh.outlaw.connect.ConnectorId.entries
                        .filter { runCatching { connectorEnv.store.status(it).connected }.getOrDefault(false) }
                        .map { id ->
                            AgentConnectorUi(id.slot, id.brand) {
                                connectorScope.launch {
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { connectorEnv.client.disconnect(id) } }
                                    connectorsVersion++
                                }
                            }
                        }
                }
            }
            // 0.2.0 T1: its goals (written by the agent in its chats, ticked here).
            val goalStore = remember { com.jarves.mh.outlaw.agents.AgentGoalStore(java.io.File(context.filesDir, "outlaw-agents")) }
            var goalsVersion by remember { androidx.compose.runtime.mutableIntStateOf(0) }
            val goals = remember(agent.id, version, goalsVersion) { goalStore.all(agent.id) }
            // 0.2.0 AD2–AD4: its Bibliothèque, its last tidy, the shared facts.
            val library = remember { com.jarves.mh.outlaw.agents.AgentLibrary(java.io.File(context.filesDir, "outlaw-agents")) }
            var libVersion by remember { androidx.compose.runtime.mutableIntStateOf(0) }
            val items = remember(agent.id, version, libVersion) { library.all(agent.id) }
            val tidy = remember(agent.id, version) { MemoryTidyRunner.last(context, agent.id) }
            val facts = remember(libVersion) { SharedFactsStore.facts(context) }
            AgentDetailScreen(
                brain = brainRows,
                ui = AgentDetailUi(agent, memory, tasks.filter { it.agent.id == agent.id }, rows.firstOrNull { it.agent.id == agent.id }?.running == true, routines, connectors = agentConnectors, goals = goals, library = items, tidy = tidy, facts = facts),
                actions = AgentDetailActions(
                    onBack = { open = null; settings = false },
                    onSaveMemory = { store.setMemory(agent.id, it); version++ },
                    readMemory = { store.memory(agent.id) },
                    onSavePersonality = { p -> store.update(agent.id) { it.copy(personality = p.trim().take(SOUL_MAX_CHARS).ifEmpty { null }) }; version++ },
                    // Code critic B1 R2 M3 + S2: archived on the ViewModel's scope; the list re-reads once it is written.
                    onDelete = { viewModel.archiveAgent(agent.id) { version++ }; open = null },
                    onOpenTask = onOpenChat,
                    onSettings = { settings = true },
                    onRun = runTask,
                    onGoalDone = { g, done -> goalStore.setDone(agent.id, g.key, done); goalsVersion++ },
                    onShare = { runCatching { AgentShareIntake.share(context, agent) } },
                    onFirstName = { SharedFactsStore.setFirstName(context, it); libVersion++ },
                    onLibraryPin = { it, pin -> library.setPinned(agent.id, it.key, pin); libVersion++ },
                    onLibraryOpen = { openLibraryItem(context, viewModel, agent, it) },
                    // 0.2.0 D3: the running task's « Arrêter » is the chat's own stop, for this agent's chats.
                    onStop = { viewModel.stopAgent(agent.id) { version++ } },
                    routineActions = AgentRoutineActions(
                        onAdd = if (schedules == null) null else { name, instruction, hour, minute, repeat, day -> addRoutine(name, instruction, hour, minute, repeat, day, null) },
                        // 0.2.0 X3: only with a mailbox connected.
                        onAddMail = if (schedules == null || !mailConnected) null else { name, instruction, hour, minute, repeat, day, words -> addRoutine(name, instruction, hour, minute, repeat, day, words) },
                        onToggle = { id, on -> schedules?.setEnabled(id, on) },
                        onTest = { id ->
                            // F5 S7 (root decision 2026-10-27): the same path as the night run — the agent's own engine and
                            // model, the run host's queue (it waits while that engine runs a chat), never the open chat's engine.
                            val sch = schedules
                            if (sch != null && scheduleList.any { it.id == id }) routineScope.launch {
                                if (sch.runNow(id) == null) android.widget.Toast.makeText(context, testNotStarted, android.widget.Toast.LENGTH_LONG).show()
                            }
                        },
                        onDelete = { id -> schedules?.remove(id); store.update(agent.id) { it.copy(routines = it.routines - id) }; version++ },
                    ),
                ),
            )
        }
    }
}

/** F5 (AUDIT A P1 #12): where an agent's new routine runs. */
internal sealed interface RoutineChat {
    /** The agent's own latest chat. */
    data class Existing(val projectId: String, val chatId: String) : RoutineChat
    /** The agent has no chat yet: a new one of its own, in [inProject] (the open project) or, with none, a new free chat. */
    data class Create(val inProject: String?) : RoutineChat
}

/** Never the open chat: only the agent's own chats count, else a new one is made for it. */
internal fun routineChat(agent: PersonalAgent, openProjectId: String?): RoutineChat =
    agent.tasks.maxByOrNull { it.startedAt }?.let { RoutineChat.Existing(it.projectId, it.chatId) } ?: RoutineChat.Create(openProjectId)

/**
 * « Tester » on a routine runs what the person typed: a v21 routine stores it as is (agentId set); a 2.0.0-beta2 one stored
 * the composed brief, whose instruction is split out. Blank → the routine's title.
 */
internal fun routineTestText(s: com.jarves.mh.outlaw.run.TaskSchedule): String {
    val typed = if (s.agentId != null) s.prompt
    else AgentBrief.splitComposed(s.prompt)?.second ?: s.prompt.substringAfterLast("Tâche :\n")
    return typed.ifBlank { s.title }
}


/**
 * 2.2: before one of [agent]'s tasks, switch Outlaw to the agent's engine and model ([AgentEngineBridge.plan]); when its
 * choice cannot be used, the task runs on the current engine and a toast says why. The switch is Outlaw's own (the engine
 * and model stay chosen afterwards, as when the person switches them by hand), so a toast says that too.
 */
internal fun applyAgentEngine(viewModel: com.jarves.mh.ui.MainViewModel, agent: com.jarves.mh.outlaw.agents.PersonalAgent, context: android.content.Context) {
    val plan = AgentEngineBridge.plan(agent, viewModel.state.value, viewModel.preferences.geminiCliModel)
    plan.switchTo?.let { viewModel.selectAgent(it) }
    plan.model?.let { m -> plan.modelEngine?.let { viewModel.setEngineModel(it, m) } }
    announceAgentEngine(plan, agent, context)
}

/** The toasts of [applyAgentEngine]: the switch (Outlaw's own engine, it stays chosen) or why the choice could not be used. */
@Suppress("UNUSED_PARAMETER")
internal fun announceAgentEngine(plan: AgentEngineBridge.Plan, agent: com.jarves.mh.outlaw.agents.PersonalAgent, context: android.content.Context) {
    // 0.2.7 polish (Guest, Nov 9 « pas pro, tu montres des mécanismes »): no toast naming an engine (« Claude Code n’est pas
    // installé : cette tâche part sur … », « Moteur … choisi ») when an agent's chat opens or a task starts. The agent just
    // works; which engine runs it stays in the agent's settings. [plan], [agent] and [context] are kept for the callers.
}

/**
 * F5 (AUDIT A P1 #10): what starting an agent's task needs from the app — the engine in use, the switch, the start, and
 * the reason the app gave for a refusal (null = none given).
 */
internal class AgentTaskLaunch(
    val currentEngine: () -> Pair<com.jarves.mh.model.AgentKind, String>,
    val switchEngine: (kind: com.jarves.mh.model.AgentKind?, model: String?) -> Unit,
    val start: () -> Boolean,
    val refusal: () -> String?,
)

/**
 * Switches to the agent's engine/model ([plan]), starts, and on a refused start puts the person's engine and model back,
 * so a task that did not leave never changes the engine Outlaw uses. Returns null when it left, else the words to show.
 */
internal fun launchAgentTask(plan: AgentEngineBridge.Plan, launch: AgentTaskLaunch, notStarted: String): String? {
    val (kind, model) = launch.currentEngine()
    if (plan.switchTo != null || plan.model != null) launch.switchEngine(plan.switchTo, plan.model)
    if (launch.start()) return null
    if (plan.switchTo != null || plan.model != null) launch.switchEngine(plan.switchTo?.let { kind }, plan.model?.let { model })
    return launch.refusal()?.takeIf { it.isNotBlank() } ?: notStarted
}

/** [AgentTaskLaunch] on the view model: its engine switches, and the toast its refusals leave as the reason. */
internal fun com.jarves.mh.ui.MainViewModel.agentTaskLaunch(
    /** B4H2: the engine whose saved model the plan sets (Antigravity when none is named), and puts back on a refusal. */
    modelEngine: com.jarves.mh.model.AgentKind? = null,
    start: () -> Boolean,
): AgentTaskLaunch {
    val before = state.value.toastMessage
    val modelOf = modelEngine ?: com.jarves.mh.model.AgentKind.ANTIGRAVITY
    return AgentTaskLaunch(
        currentEngine = { state.value.agentKind to engineModel(modelOf) },
        switchEngine = { k, m -> k?.let(::selectAgent); m?.let { setEngineModel(modelOf, it) } },
        start = start,
        refusal = { state.value.toastMessage?.takeIf { it != before }?.also { consumeToast() } },
    )
}
