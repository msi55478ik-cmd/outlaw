package com.jarves.mh.ui.myagents

import android.app.NotificationChannel
import com.jarves.mh.ui.design.forMessage
import com.jarves.mh.ui.design.bidiIsolate
import android.app.NotificationManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.team.TeamWork
import com.jarves.mh.ui.AppStrings
import com.jarves.mh.ui.design.OutlawTextField
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.OutlawSheet
import com.jarves.mh.ui.theme.OutlawTheme
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

const val TEAM_GOAL_TAG = "v025-team-goal"
const val TEAM_TICKET_TAG = "v025-team-ticket-"
const val TEAM_TICKET_CHIP_TAG = "v025-team-chip-"
const val TEAM_NEW_TICKET_TAG = "v025-team-new-ticket"

/** 0.2.5 item 9 (Paperclip): the team's goal and tickets, one JSON file beside the agents. */
object TeamWorkStore {
    /** 0.2.6 item 1: each ticket's agent-to-agent relay (the switch, no ping-pong); the person's comment resets it. */
    private val relays = HashMap<String, com.jarves.mh.outlaw.agents.AgentRelay>()
    @Synchronized fun relay(ticketId: String, context: Context): com.jarves.mh.outlaw.agents.AgentRelay =
        relays.getOrPut(ticketId) { com.jarves.mh.outlaw.agents.AgentRelay(talk = { com.jarves.mh.outlaw.agents.AgentTalk.enabled(context) }) }
    private val mutable = MutableStateFlow(TeamWork.Board())
    val board: StateFlow<TeamWork.Board> = mutable
    @Volatile private var file: File? = null

    @Volatile private var crashDir: File? = null

    /**
     * 0.2.5.2 (Guest 8 nov., itel P55+): loading Équipe is fail-soft. A broken file or a TeamWork class whose static init
     * throws (the 0.2.5.1 crash) is written to the crash folder and the board starts empty; it never kills the shell.
     */
    @Synchronized fun init(filesDir: File, load: (String?) -> TeamWork.Board = { TeamWork.fromJson(it) }) {
        if (file != null) return
        crashDir = File(filesDir, com.jarves.mh.outlaw.devtools.CrashLog.DIR)
        val f = File(filesDir, "outlaw-agents/team-work.json")
        file = f
        mutable.value = try {
            load(runCatching { f.readText() }.getOrNull())
        } catch (t: Throwable) {
            if (t is VirtualMachineError && t !is OutOfMemoryError) throw t
            failed("load", t)
            TeamWork.Board()
        }
    }

    @Synchronized fun update(f: (TeamWork.Board) -> TeamWork.Board): TeamWork.Board {
        val next = try { f(mutable.value) } catch (t: Throwable) {
            if (t is VirtualMachineError && t !is OutOfMemoryError) throw t
            failed("update", t)
            return mutable.value
        }
        mutable.value = next
        file?.let { out -> runCatching { out.parentFile?.mkdirs(); val tmp = File(out.parentFile, out.name + ".tmp"); tmp.writeText(TeamWork.toJson(next)); tmp.renameTo(out) } }
        return next
    }

    private fun failed(step: String, t: Throwable) {
        val dir = crashDir ?: return
        runCatching {
            val now = System.currentTimeMillis()
            com.jarves.mh.outlaw.devtools.CrashLog.write(
                dir,
                "Outlaw Équipe « $step » failed (the app went on)\n" + com.jarves.mh.outlaw.devtools.CrashLog.format(t, false, now, null),
                now,
            )
        }
    }

    /** Tests only: forget the file so [init] reads again. */
    @Synchronized internal fun resetForTest() { file = null; crashDir = null; mutable.value = TeamWork.Board() }
}

/** What the Équipe screen needs for Paperclip's part (null = the 0.2.3 screen as it was). */
data class TeamWorkUi(
    val board: TeamWork.Board,
    val agents: List<PersonalAgent>,
    val onGoal: (String) -> Unit = {},
    val onCreate: (title: String, assigneeId: String?) -> Unit = { _, _ -> },
    val onMove: (id: String, to: TeamWork.State) -> Unit = { _, _ -> },
    val onComment: (id: String, text: String) -> Unit = { _, _ -> },
)

/** The brief an agent gets for a ticket (its own language: the app's strings). */
fun ticketBrief(context: Context, title: String, goal: String?): String =
    AppStrings.get(context, R.string.v025_team_brief, title, goal?.let { " " + AppStrings.get(context, R.string.v025_team_goal_line, it) }.orEmpty())

/**
 * The WATCHDOG's pass over the team (called every couple of minutes while the app runs): each En cours ticket whose agent
 * stopped is closed (it said it finished), nudged ([ping], the agent's own task again) or, after two nudges, Bloqué with a
 * notification for the person. [rows] are the Agents space rows (running, waiting, last answer, when).
 */
fun teamWatchdogPass(
    context: Context, rows: List<AgentRowUi>, now: Long, ping: (PersonalAgent, String) -> Unit,
    /** 0.2.6 item 1: an agent named a teammate in its answer on its ticket (from, to, the teammate's task). */
    handOver: (PersonalAgent, PersonalAgent, String) -> Unit = { _, _, _ -> },
) {
    val board = TeamWorkStore.board.value
    if (board.tickets.none { it.state == TeamWork.State.EN_COURS }) return
    val byId = rows.associateBy { it.agent.id }
    val runs = rows.associate { r -> r.agent.id to TeamWork.AgentRun(r.running, r.waiting, r.at, r.preview ?: r.lastLine) }
    // 0.2.6 item 1 (Paperclip `issue_comment_mentioned`): read before the watchdog moves anything.
    val team = rows.map { com.jarves.mh.outlaw.agents.BuzzRoom.Member(it.agent.id, it.agent.name) }
    val handoffs = TeamWork.handoffs(board, runs, team)
    val verdicts = TeamWork.watchdog(board, runs, now)
    if (handoffs.isNotEmpty()) {
        var wakes: List<TeamWork.Handoff> = emptyList()
        TeamWorkStore.update { b -> TeamWork.applyHandoffs(b, handoffs, now) { id -> TeamWorkStore.relay(id, context) }.also { wakes = it.second }.first }
        wakes.forEach { h ->
            val from = byId[h.from]?.agent ?: return@forEach
            h.to.forEach { m -> byId[m.id]?.agent?.let { to -> handOver(from, to, AppStrings.get(context, R.string.v026_team_mention_agent, from.name, h.title, h.text.take(TeamWork.MAX_COMMENT))) } }
        }
    }
    if (verdicts.isEmpty()) return
    val name = { t: TeamWork.Ticket -> t.assignee?.let { byId[it]?.agent?.name } ?: "" }
    val (_, pings) = TeamWork.applyWatchdog(board, verdicts, now) { v, t ->
        AppStrings.get(context, when (v) {
            TeamWork.Verdict.FINISHED -> R.string.v025_team_wd_done
            TeamWork.Verdict.SILENTLY_BLOCKED -> R.string.v025_team_wd_ping
            TeamWork.Verdict.GIVE_UP -> R.string.v025_team_wd_gave_up
        }, name(t))
    }.also { (next, _) -> TeamWorkStore.update { next } }
    pings.forEach { (agentId, t) -> byId[agentId]?.agent?.let { ping(it, AppStrings.get(context, R.string.v025_team_ping, t.title)) } }
    verdicts.filter { it.second == TeamWork.Verdict.GIVE_UP }.forEach { (t, _) ->
        runCatching {
            val m = context.getSystemService(NotificationManager::class.java) ?: return@runCatching
            m.createNotificationChannel(NotificationChannel("team", AppStrings.get(context, R.string.v025_team_channel), NotificationManager.IMPORTANCE_DEFAULT))
            m.notify(6300 + (t.id.hashCode() and 0xFFF), NotificationCompat.Builder(context, "team").setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(AppStrings.get(context, R.string.v025_team_notif_blocked, t.title))
                .setContentText(AppStrings.get(context, R.string.v025_team_wd_gave_up, name(t))).setAutoCancel(true).build())
        }
    }
}

@Composable
fun ticketStateLabel(s: TeamWork.State): String = stringResource(
    when (s) {
        TeamWork.State.A_FAIRE -> R.string.v025_team_st_todo
        TeamWork.State.EN_COURS -> R.string.v025_team_st_doing
        TeamWork.State.BLOQUE -> R.string.v025_team_st_blocked
        TeamWork.State.FINI -> R.string.v025_team_st_done
    },
)

@Composable
fun ticketStateColor(s: TeamWork.State): Color {
    val c = OutlawTheme.colors
    return when (s) {
        TeamWork.State.A_FAIRE -> c.textTertiary
        TeamWork.State.EN_COURS -> com.jarves.mh.ui.theme.Spatial.accent(c.isDark)
        TeamWork.State.BLOQUE -> c.warning
        TeamWork.State.FINI -> c.success
    }
}

@Composable
private fun TeamChip(text: String, selected: Boolean, tag: String, dot: Color?, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    val accent = com.jarves.mh.ui.theme.Spatial.accent(c.isDark)
    // 0.2.6 polish: a 48 dp target around the 40 dp pill (the pill keeps its look; the finger gets the room).
    Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onClick).testTag(tag), contentAlignment = Alignment.Center) { Row(
        Modifier.heightIn(min = 40.dp).background(if (selected) accent.copy(alpha = 0.16f) else c.surfaceRaised, RoundedCornerShape(20.dp))
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (dot != null) Box(Modifier.size(8.dp).background(dot, CircleShape))
        Text(text, style = IosType.subheadline.forMessage(), color = if (selected) accent else c.textPrimary)
    } }
}

/** The goal row: the team's goal, or « Fixer un objectif ». */
@Composable
fun TeamGoalRow(goal: String?, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).background(c.surfaceRaised, RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp).testTag(TEAM_GOAL_TAG),
    ) {
        Text(stringResource(R.string.v025_team_goal), style = IosType.footnote, color = c.textSecondary)
        Text(goal ?: stringResource(R.string.v025_team_goal_set), style = IosType.callout.copy(fontWeight = FontWeight.W600).forMessage(), color = if (goal == null) com.jarves.mh.ui.theme.Spatial.accent(c.isDark) else c.textPrimary, modifier = Modifier.fillMaxWidth())
    }
}

/** The four states as chips with their counts, then the filtered tickets and « Nouveau ticket ». */
@Composable
fun TeamTicketsBlock(work: TeamWorkUi, filter: TeamWork.State, onFilter: (TeamWork.State) -> Unit, onOpen: (String) -> Unit, onNew: () -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TeamWork.State.values().forEach { s -> TeamChip(ticketStateLabel(s) + " " + work.board.of(s).size, filter == s, TEAM_TICKET_CHIP_TAG + s.name, ticketStateColor(s)) { onFilter(s) } }
        }
        work.board.of(filter).forEach { t ->
            val who = t.assignee?.let { id -> work.agents.firstOrNull { it.id == id } }
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(t.id) }.heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 8.dp).testTag(TEAM_TICKET_TAG + t.id),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).background(ticketStateColor(t.state), CircleShape))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.title, style = IosType.callout.copy(fontWeight = FontWeight.W600).forMessage(), color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                    val last = t.comments.lastOrNull()
                    Text(
                        com.jarves.mh.ui.design.joinParts(*listOfNotNull(who?.name ?: stringResource(R.string.v025_team_nobody), last?.let { commentAuthor(it.author, work.agents) + " : " + bidiIsolate(it.text) }).toTypedArray()),
                        style = IosType.footnote.forMessage(), color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (who != null) { Spacer(Modifier.width(8.dp)); AgentAvatar(who, 28.dp) }
            }
        }
        Text(
            "+ " + stringResource(R.string.v025_team_new_ticket), style = IosType.callout, color = com.jarves.mh.ui.theme.Spatial.accent(c.isDark),
            modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onNew).heightIn(min = 48.dp).padding(horizontal = 20.dp, vertical = 12.dp).testTag(TEAM_NEW_TICKET_TAG),
        )
    }
}

@Composable
private fun commentAuthor(author: String, agents: List<PersonalAgent>): String = when (author) {
    TeamWork.PERSON -> stringResource(R.string.v025_team_you)
    TeamWork.WATCHDOG -> stringResource(R.string.v025_team_watchdog)
    else -> agents.firstOrNull { it.id == author }?.name ?: author
}

/** One ticket: its state (tap to move), who it is for, and its threaded comments with a box to add one. */
@Composable
fun TicketSheetContent(work: TeamWorkUi, id: String) {
    val c = OutlawTheme.colors
    val t = work.board.tickets.firstOrNull { it.id == id } ?: return
    var draft by rememberSaveable(id) { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(t.title, style = IosType.title3.forMessage(), color = c.textPrimary, modifier = Modifier.fillMaxWidth())
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TeamWork.State.values().forEach { s -> TeamChip(ticketStateLabel(s), t.state == s, "v025-ticket-move-" + s.name, ticketStateColor(s)) { work.onMove(t.id, s) } }
        }
        val who = t.assignee?.let { aid -> work.agents.firstOrNull { it.id == aid } }
        Text(stringResource(R.string.v025_team_assignee) + " : " + (who?.name ?: stringResource(R.string.v025_team_nobody)), style = IosType.subheadline, color = c.textSecondary)
        t.comments.forEach { cm ->
            Column(Modifier.fillMaxWidth().background(c.surfaceRaised, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(commentAuthor(cm.author, work.agents), style = IosType.footnote.copy(fontWeight = FontWeight.W600).forMessage(), color = if (cm.author == TeamWork.WATCHDOG) c.warning else c.textSecondary)
                Text(cm.text, style = IosType.callout.forMessage(), color = c.textPrimary, modifier = Modifier.fillMaxWidth())
            }
        }
        OutlawTextField(draft, { draft = it }, placeholder = stringResource(R.string.v025_team_comment_hint), singleLine = false, filled = true, modifier = Modifier.fillMaxWidth().testTag("v025-ticket-comment"))
        PrimaryButton(text = stringResource(R.string.v025_team_send), enabled = draft.isNotBlank(), onClick = { work.onComment(t.id, draft); draft = "" }, modifier = Modifier.fillMaxWidth())
    }
}

/** « Nouveau ticket »: what needs doing, and for whom (an agent starts on it at once; nobody = À faire). */
@Composable
fun NewTicketSheetContent(work: TeamWorkUi, onDone: () -> Unit) {
    val c = OutlawTheme.colors
    var title by rememberSaveable { mutableStateOf("") }
    var who by rememberSaveable { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.v025_team_new_ticket), style = IosType.title3, color = c.textPrimary)
        OutlawTextField(title, { title = it }, placeholder = stringResource(R.string.v025_team_ticket_hint), singleLine = false, filled = true, modifier = Modifier.fillMaxWidth().testTag("v025-ticket-title"))
        Text(stringResource(R.string.v025_team_assignee), style = IosType.subheadline, color = c.textSecondary)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TeamChip(stringResource(R.string.v025_team_nobody), who == null, "v025-ticket-who-none", null) { who = null }
            work.agents.filterNot { it.hidden }.forEach { a -> TeamChip(a.name, who == a.id, "v025-ticket-who-" + a.id, null) { who = a.id } }
        }
        PrimaryButton(text = stringResource(R.string.v025_team_save), enabled = title.isNotBlank(), onClick = { work.onCreate(title, who); onDone() }, modifier = Modifier.fillMaxWidth().testTag("v025-ticket-save"))
    }
}

/** The goal editor. */
@Composable
fun GoalSheetContent(goal: String?, onSave: (String) -> Unit) {
    val c = OutlawTheme.colors
    var text by rememberSaveable { mutableStateOf(goal.orEmpty()) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.v025_team_goal), style = IosType.title3, color = c.textPrimary)
        OutlawTextField(text, { text = it }, placeholder = stringResource(R.string.v025_team_goal_hint), singleLine = false, filled = true, modifier = Modifier.fillMaxWidth())
        PrimaryButton(text = stringResource(R.string.v025_team_save), onClick = { onSave(text) }, modifier = Modifier.fillMaxWidth())
    }
}

/** Sheets of the Équipe screen's Paperclip part, opened by [TeamWorkHost]'s state. */
@Composable
fun TeamWorkSheets(work: TeamWorkUi, openTicket: String?, onCloseTicket: () -> Unit, newTicket: Boolean, onCloseNew: () -> Unit, editGoal: Boolean, onCloseGoal: () -> Unit) {
    if (openTicket != null) OutlawSheet(onDismiss = onCloseTicket, mediumDetent = false) { TicketSheetContent(work, openTicket) }
    if (newTicket) OutlawSheet(onDismiss = onCloseNew, mediumDetent = false) { NewTicketSheetContent(work, onCloseNew) }
    if (editGoal) OutlawSheet(onDismiss = onCloseGoal, mediumDetent = false) { GoalSheetContent(work.board.goal) { work.onGoal(it); onCloseGoal() } }
}

@Volatile private var watchdogOwner: Any? = null

/** Starts the watchdog once per view model: a pass every two minutes while the app runs. */
fun startTeamWatchdog(viewModel: com.jarves.mh.ui.MainViewModel, store: com.jarves.mh.outlaw.agents.PersonalAgentStore, filesDir: File) {
    if (watchdogOwner === viewModel) return
    watchdogOwner = viewModel
    TeamWorkStore.init(filesDir)
    val app = viewModel.getApplication<android.app.Application>()
    kotlinx.coroutines.MainScope().launchWatchdog(viewModel) {
        val s = viewModel.state.value
        val key = s.activeProject?.id?.let { p -> s.activeChatId?.let { c -> if (s.isRunning) p to c else null } }
        val agents = store.all()
        val rows0 = agentRows(agents, runningChats(key, viewModel.poste.state.value.running)).first
        val words = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { agentLastWords(filesDir, agents) }
        val rows = rows0.map { r -> words[r.agent.id]?.let { w -> r.copy(preview = w.preview, waiting = w.waiting) } ?: r }
        teamWatchdogPass(app, rows, System.currentTimeMillis(), ping = { a, msg ->
            dispatchDelegation(viewModel, store, null, com.jarves.mh.outlaw.agents.AgentDelegation(listOf(a.name), msg))
        }, handOver = { from, to, msg ->
            // An agent's words to another: the switch is checked again by the one relay.
            dispatchDelegation(viewModel, store, from, com.jarves.mh.outlaw.agents.AgentDelegation(listOf(to.name), msg))
        })
    }
}

private fun kotlinx.coroutines.CoroutineScope.launchWatchdog(owner: Any, pass: suspend () -> Unit) = launch {
    while (isActive && watchdogOwner === owner) {
        kotlinx.coroutines.delay(120_000)
        runCatching { pass() }
    }
}
