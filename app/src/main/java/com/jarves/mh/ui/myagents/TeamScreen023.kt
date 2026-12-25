package com.jarves.mh.ui.myagents

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.agents.mainAgentOf
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme

const val TEAM_SCREEN_TAG = "v023-team"
const val TEAM_NEEDS_YOU_TAG = "v023-team-needs-you"
const val TEAM_IN_PROGRESS_TAG = "v023-team-in-progress"
const val TEAM_GRAPH_TAG = "v023-team-graph"
const val TEAM_ROOM_TAG = "v023-team-room"
const val TEAM_NODE_WORKING_TAG = "v024-team-node-working"

/**
 * OUTLAW 0.2.3 — the team, after Clawboo (github.com/clawboo/clawboo, MIT; claw.boo; see NOTICE): the leader agent with
 * its specialists as a small tree (« Qui fait quoi »), the board « À toi de jouer » (an agent waits on the person) then
 * « En cours » (an agent works), and the team's shared discussion (the existing group chat). Pure model, unit-tested.
 */
@Immutable
data class TeamBoard(
    val leader: AgentRowUi?,
    val specialists: List<AgentRowUi>,
    val needsYou: List<AgentRowUi>,
    val inProgress: List<AgentRowUi>,
) {
    val isEmpty: Boolean get() = leader == null && specialists.isEmpty()

    companion object {
        const val MAX_SPECIALISTS = 9

        fun of(rows: List<AgentRowUi>): TeamBoard {
            val visible = rows.filterNot { it.agent.hidden }
            val leadId = mainAgentOf(visible.map { it.agent })?.id
            val leader = visible.firstOrNull { it.agent.id == leadId }
            val others = visible.filter { it.agent.id != leadId }.sortedBy { it.agent.name.lowercase() }.take(MAX_SPECIALISTS)
            // An agent that waits on the person is « À toi de jouer » even while a step still runs: the person comes first.
            val needs = visible.filter { it.waiting }
            val busy = visible.filter { it.running && !it.waiting }
            return TeamBoard(leader, others, needs, busy)
        }
    }
}

/** The team space (Agents › Équipe). [onOpenAgent] opens an agent's chat; [onOpenRoom] the team's group chat. */
@Composable
fun TeamScreen(
    board: TeamBoard,
    onBack: () -> Unit,
    onOpenAgent: (String) -> Unit,
    onOpenRoom: () -> Unit,
    modifier: Modifier = Modifier,
    /** 0.2.5 item 9 (Paperclip): the team's goal and tickets; null = the screen as in 0.2.3. */
    work: TeamWorkUi? = null,
    initialTicket: String? = null,
) {
    val c = OutlawTheme.colors
    var ticketFilter by rememberSaveable { mutableStateOf(com.jarves.mh.outlaw.team.TeamWork.State.EN_COURS) }
    var openTicket by rememberSaveable { mutableStateOf(initialTicket) }
    var newTicket by rememberSaveable { mutableStateOf(false) }
    var editGoal by rememberSaveable { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(onBack = onBack)
    LazyColumn(
        modifier.fillMaxSize().background(c.background).testTag(TEAM_SCREEN_TAG),
        contentPadding = PaddingValues(bottom = 40.dp),
    ) {
        item(key = "bar") {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.padding(start = 4.dp).width(88.dp)) { BackLink(onBack) }
                Text(
                    stringResource(R.string.v023_team_title), style = IosType.headline, color = c.textPrimary, maxLines = 1,
                    textAlign = TextAlign.Center, modifier = Modifier.weight(1f).semantics { heading() },
                )
                Spacer(Modifier.width(92.dp))
            }
        }
        if (board.needsYou.isNotEmpty()) {
            item(key = "needs-h") { SectionHeader(stringResource(R.string.v023_team_needs_you), board.needsYou.size) }
            board.needsYou.forEachIndexed { i, r ->
                item(key = "n-" + r.agent.id) {
                    BoardRow(r, r.preview ?: r.lastLine, stringResource(R.string.v024_team_waits), i < board.needsYou.lastIndex, Modifier.testTag(TEAM_NEEDS_YOU_TAG)) { onOpenAgent(r.agent.id) }
                }
            }
        }
        if (board.inProgress.isNotEmpty()) {
            item(key = "busy-h") { SectionHeader(stringResource(R.string.v023_team_in_progress), board.inProgress.size) }
            board.inProgress.forEachIndexed { i, r ->
                item(key = "b-" + r.agent.id) {
                    val step = stringResource(com.jarves.mh.ui.v022.LiveStatus.label(r.step ?: com.jarves.mh.ui.v022.LiveStatus.Step.THINKS))
                    BoardRow(r, r.lastLine?.takeIf { it.isNotBlank() }, step, i < board.inProgress.lastIndex, Modifier.testTag(TEAM_IN_PROGRESS_TAG)) { onOpenAgent(r.agent.id) }
                }
            }
        }
        if (board.needsYou.isEmpty() && board.inProgress.isEmpty()) item(key = "quiet") {
            Text(
                stringResource(R.string.v023_team_quiet), style = IosType.callout, color = c.textSecondary,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            )
        }
        if (work != null) {
            item(key = "goal") { TeamGoalRow(work.board.goal) { editGoal = true } }
            item(key = "tickets-h") { SectionHeader(stringResource(R.string.v025_team_tickets), work.board.tickets.count { it.state != com.jarves.mh.outlaw.team.TeamWork.State.FINI }) }
            item(key = "tickets") { TeamTicketsBlock(work, ticketFilter, { ticketFilter = it }, { openTicket = it }, { newTicket = true }) }
        }
        if (!board.isEmpty) {
            item(key = "graph-h") { SectionHeader(stringResource(R.string.v023_team_graph), null) }
            item(key = "graph") { TeamGraph(board, onOpenAgent) }
        }
        item(key = "room") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .border(0.5.dp, c.border, RoundedCornerShape(16.dp))
                    .clickable(role = Role.Button, onClick = onOpenRoom)
                    .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag(TEAM_ROOM_TAG),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.Icon(com.jarves.mh.ui.design.OutlawIcons.Users, null, tint = c.textPrimary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.v023_team_room), style = IosType.callout.copy(fontWeight = FontWeight.W600), color = c.textPrimary)
                    Text(stringResource(R.string.v023_team_room_sub), style = IosType.footnote, color = c.textSecondary)
                }
                androidx.compose.material3.Icon(com.jarves.mh.ui.design.OutlawIcons.ChevronRight, null, tint = c.textTertiary, modifier = Modifier.size(18.dp))
            }
        }
    }
    if (work != null) TeamWorkSheets(work, openTicket, { openTicket = null }, newTicket, { newTicket = false }, editGoal, { editGoal = false })
}

@Composable
private fun SectionHeader(text: String, count: Int?) {
    val c = OutlawTheme.colors
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = IosType.subheadline.copy(fontWeight = FontWeight.W600), color = c.textPrimary, modifier = Modifier.semantics { heading() })
        if (count != null) {
            Spacer(Modifier.width(6.dp))
            Text(count.toString(), style = IosType.footnote, color = c.textSecondary)
        }
    }
}

/**
 * 0.2.4 (Clawboo board-kanban.png / team-space.png « Tasks »): a row reads the task first, then « status · agent », the
 * agent's small face at the end; with no task known, the agent's name leads.
 */
@Composable
private fun BoardRow(r: AgentRowUi, task: String?, status: String, divider: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Column(modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(task ?: r.agent.name, style = IosType.callout.copy(fontWeight = FontWeight.W600), color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.v024_team_row, status, r.agent.name), style = IosType.footnote, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(12.dp))
            r.whenLabel?.let { Text(it, style = IosType.footnote, color = c.textTertiary); Spacer(Modifier.width(8.dp)) }
            AgentAvatar(r.agent, 28.dp, running = r.running)
        }
        if (divider) Box(Modifier.padding(start = 20.dp).fillMaxWidth().height(0.5.dp).background(c.border))
    }
}

/** The leader on top, the specialists below in rows of four, joined by hairlines (Clawboo's team graph, as a tree). */
@Composable
private fun TeamGraph(board: TeamBoard, onOpen: (String) -> Unit) {
    val c = OutlawTheme.colors
    val line = c.borderStrong
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag(TEAM_GRAPH_TAG), horizontalAlignment = Alignment.CenterHorizontally) {
        board.leader?.let { GraphNode(it, lead = true) { onOpen(it.agent.id) } }
        // Rows of four: the spine from the leader runs down between the 2nd and 3rd node of a full row, so a node of
        // the next row never reads as reporting to the node above it (only the last row can be short).
        val rows = board.specialists.chunked(4)
        rows.forEachIndexed { ri, rowNodes ->
            val n = rowNodes.size
            Canvas(Modifier.fillMaxWidth().height(24.dp)) {
                val mid = size.width / 2f
                val y = size.height / 2f
                val stroke = 1.dp.toPx()
                drawLine(line, Offset(mid, 0f), Offset(mid, y), stroke)
                val xs = if (n == 1) listOf(mid) else (0 until n).map { size.width * (it + 0.5f) / n }
                drawLine(line, Offset(xs.first().coerceAtMost(mid), y), Offset(xs.last().coerceAtLeast(mid), y), stroke)
                xs.forEach { x -> drawLine(line, Offset(x, y), Offset(x, size.height), stroke) }
                if (ri < rows.lastIndex) drawLine(line, Offset(mid, y), Offset(mid, size.height), stroke)
            }
            Box(Modifier.fillMaxWidth()) {
                if (ri < rows.lastIndex) Canvas(Modifier.matchParentSize()) { drawLine(line, Offset(size.width / 2f, 0f), Offset(size.width / 2f, size.height), 1.dp.toPx()) }
                Row(Modifier.fillMaxWidth()) {
                    rowNodes.forEach { r -> Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { GraphNode(r, lead = false) { onOpen(r.agent.id) } } }
                }
            }
        }
    }
}

@Composable
private fun GraphNode(r: AgentRowUi, lead: Boolean, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Column(
        Modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            AgentAvatar(r.agent, if (lead) 52.dp else 40.dp, running = r.running)
            if (r.waiting) Box(Modifier.align(Alignment.TopEnd).size(12.dp).clip(CircleShape).background(c.background).padding(2.dp).clip(CircleShape).background(c.needsYouDot))
        }
        Spacer(Modifier.height(4.dp))
        Text(r.agent.name, style = IosType.footnote.copy(fontWeight = if (lead) FontWeight.W600 else FontWeight.W500), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (lead) Text(stringResource(R.string.v023_team_lead), style = IosType.caption1, color = c.textSecondary, maxLines = 1)
        // 0.2.4 (Clawboo team-space.png): a working node carries the « Working » chip.
        if (r.running) Text(
            stringResource(R.string.v024_team_working), style = IosType.caption2.copy(fontWeight = FontWeight.W500), color = c.textPrimary, maxLines = 1, softWrap = false,
            // unbounded: in a four-across row the node is narrower than « Au travail » plus its padding; the chip may pass it.
            modifier = Modifier.padding(top = 3.dp).wrapContentWidth(unbounded = true).clip(CircleShape).background(com.jarves.mh.ui.obsidian.ObsidianFinesse.tonalFill())
                .padding(horizontal = 6.dp, vertical = 2.dp).testTag(TEAM_NODE_WORKING_TAG),
        )
    }
}
