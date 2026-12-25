package com.jarves.mh.ui.myagents

import com.jarves.mh.ui.design.ios.IosType
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import com.jarves.mh.outlaw.agents.PersonalAgent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.mainAgentOf
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.obsidian.MIN_TOUCH
import com.jarves.mh.ui.obsidian.ObsidianFinesse
import com.jarves.mh.ui.obsidian.ObsidianType
import com.jarves.mh.ui.theme.OutlawTheme

const val AGENTS_LIST_TAG = "f22-agents-list"
const val AGENTS_LIST_ROW_TAG = "f22-agents-row"
const val AGENTS_FEATURED_TAG = "f22-agents-featured"
const val AGENTS_PLUS_TAG = "f22-agents-plus"
const val AGENTS_TEAM_TAG = "v023-agents-team"
const val AGENTS_SEARCH_TAG = "f22-agents-search"
const val AGENTS_ARCHIVED_CHAT_TAG = "f22-agents-archived-chat"

/** The three big mascots at the top (Guest 09:50Z, Grok): the main agent, then the two most recently busy. */
internal fun featuredAgents(rows: List<AgentRowUi>): List<AgentRowUi> {
    val visible = rows.filterNot { it.agent.hidden }
    val main = mainAgentOf(visible.map { it.agent })?.id
    val first = visible.firstOrNull { it.agent.id == main }
    val recent = visible.filter { it.agent.id != main }.sortedByDescending { r -> r.at ?: r.agent.tasks.maxOfOrNull { it.startedAt } ?: r.agent.createdAt }
    return (listOfNotNull(first) + recent).take(3)
}

/**
 * The list's order (VIDEO_UX_NOTES §11 rule 12): « T’attend » first, then what is running, then the most recent; an agent
 * that never worked comes last (by name).
 */
internal fun sortAgentRows(rows: List<AgentRowUi>): List<AgentRowUi> = rows.sortedWith(
    compareByDescending<AgentRowUi> { it.waiting }
        .thenByDescending { it.running }
        .thenByDescending { it.at ?: Long.MIN_VALUE }
        .thenBy { it.agent.name.lowercase() },
)

/** The list's search: name, tag, role and last words, accents and case ignored. */
internal fun matchesAgentQuery(r: AgentRowUi, query: String): Boolean {
    val q = foldAgentText(query).trim()
    if (q.isEmpty()) return true
    return listOfNotNull(r.agent.name, r.agent.title, r.agent.role, r.preview, r.lastLine).any { foldAgentText(it).contains(q) }
}

internal fun foldAgentText(s: String): String =
    java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

/**
 * 2.2 Agents list (Guest 2026-10-26 09:50Z « Cet écran change », 09:56Z Manus = the structure to copy): a profile button
 * on the start side (back to Outlaw), search and « + » on the end side; « Agents » with « N agents · M t’attendent »;
 * the three big mascots; then one FLAT list — mascot, name and role tag, one line of last words, the time or the state,
 * thin dividers — like a messaging app. No cards, no « Discuter » slab: creating an agent or a group sits behind « + ».
 * The bottom bar Chat / Tâches / Créer stays.
 */
/** Design loop r15: the list's bar and its centred title (measured by V027DesignLoopR15Test). */
const val AGENTS_BAR_TAG = "v027-agents-bar"
const val AGENTS_TITLE_TAG = "v027-agents-title"

@Composable
internal fun AgentsListTab(ui: MyAgentsUi, actions: MyAgentsActions, bar: @Composable () -> Unit) {
    val c = OutlawTheme.colors
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var showHidden by rememberSaveable { mutableStateOf(false) }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    androidx.activity.compose.BackHandler(enabled = searching) { searching = false; query = "" }
    val visible = ui.rows.filterNot { it.agent.hidden }
    val hidden = ui.rows.filter { it.agent.hidden }
    // 0.2.0 N1: pinned agents sit in the row at the top, and only there (never twice: Guest's Stitch review).
    val pinned = if (searching) emptyList() else visible.filter { it.agent.pinned }.take(com.jarves.mh.outlaw.agents.AgentPins.MAX)

    val shown = sortAgentRows(visible.filter { matchesAgentQuery(it, query) && it !in pinned })
    var menuFor by remember { mutableStateOf<String?>(null) }
    val canPin = visible.count { it.agent.pinned } < com.jarves.mh.outlaw.agents.AgentPins.MAX
    val groups = ui.groups.filter { g -> query.isBlank() || foldAgentText(g.group.name).contains(foldAgentText(query).trim()) }
    Box(Modifier.fillMaxSize().background(c.background).testTag(AGENTS_LIST_TAG)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 112.dp)) {
            item(key = "bar") {
                // Design loop r11 (judges r10 + r10b: ‹ at 12 dp, + at 8.5 dp): the chat header's 12 dp row, every disc on the 16 dp gutter.
                // Design loop r15 (judges r14 + r14b: « Agents » centred between ‹ and the two discs, 24 dp left of the screen's
                // axis): the title on the SCREEN's centre, the discs on their own sides.
                Box(Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 56.dp).padding(horizontal = com.jarves.mh.ui.obsidian.HEADER_ROW_PADDING, vertical = 4.dp).testTag(AGENTS_BAR_TAG)) {
                    Box(Modifier.align(Alignment.CenterStart)) {
                    // F5 (AUDIT A P1 #19): the standard « ‹ Outlaw » back link (a « profile » silhouette that only went back
                    // promised a profile that does not exist).
                    BackLink(actions.onBack)
                    }
                    // 0.2.2 (x-refs/guest/codeglitch-0.jpg, Grok Bot in X Chat): the list's name centred in the bar.
                    Text(
                        stringResource(R.string.v2_agents_title),
                        style = IosType.headline,
                        color = c.textPrimary,
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = 104.dp).semantics { heading() }.testTag(AGENTS_TITLE_TAG),
                    )
                    Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                    // 0.2.3: the team (Clawboo) — graph, « À toi de jouer », « En cours », the shared discussion.
                    if (ui.rows.size > 1) BarGlyph(OutlawIcons.Network, stringResource(R.string.v023_team_title), Modifier.testTag(AGENTS_TEAM_TAG)) { actions.onTab(AgentsTab.TEAM) }
                    Box {
                        BarGlyph(OutlawIcons.Plus, stringResource(R.string.f22a_new), Modifier.testTag(AGENTS_PLUS_TAG)) { menu = true }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            MenuRow(OutlawIcons.Bot, stringResource(R.string.f22a_menu_agent)) { menu = false; actions.onTab(AgentsTab.CREATE) }
                            MenuRow(OutlawIcons.Users, stringResource(R.string.f22a_menu_group)) { menu = false; actions.onOpenGroup(null) }
                        }
                    }
                    }
                }
            }
            // 0.2.2 n°4 (Grok Bot): no big title and no count — the bar, the hero row, then the list.
            if (searching) item(key = "search") {
                SearchField(query, { query = it }, onDone = { focus.clearFocus() })
            } else if (ui.rows.isNotEmpty()) item(key = "search-pill") {
                // 0.2.2 (x-refs/guest/codeglitch-0.jpg): a rounded search field under the bar, always there; a tap opens it.
                SearchPill { searching = true }
            }
            if (ui.rows.isEmpty()) {
                item(key = "empty") { AgentsEmptyState(onCreate = { actions.onTab(AgentsTab.CREATE) }) }
                // Code critic B1 R2 M3: deleting the last agent must not hide its archived chats.
                if (!searching) archivedSection(ui.archived, showArchived, { showArchived = !showArchived }, actions, ui.archivedAgents)
                return@LazyColumn
            }
            // 0.1.1 (Guest's Stitch review: « le doublon entre le carrousel du haut et les premières lignes »): no strip of
            // big mascots above the list — each agent is one row, like a messaging app's chat list.
            if (pinned.isNotEmpty()) item(key = "pinned") {
                Box {
                    PinnedAgentsRow(pinned, onOpen = actions.onDiscuss, onLongClick = { id -> if (actions.onSetPinned != null) menuFor = id })
                    pinned.firstOrNull { it.agent.id == menuFor }?.let { r ->
                        AgentRowMenu(true, r.agent, canPin, onDismiss = { menuFor = null }, more = actions.agentMenu) { p -> actions.onSetPinned?.invoke(r.agent.id, p) }
                    }
                }
            }
            if (shown.isEmpty() && groups.isEmpty() && pinned.isEmpty()) item(key = "none") {
                Text(stringResource(R.string.f22a_no_results), style = ObsidianType.quiet, color = c.textSecondary, modifier = Modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center)
            }
            shown.forEachIndexed { i, r ->
                item(key = "a-" + r.agent.id) {
                    // Guest 11:11Z: a reorder (« T’attend » rising to the top) slides; nothing moves under reduced motion.
                    val reorder = if (com.jarves.mh.ui.motion.LocalReducedMotion.current) Modifier else Modifier.animateItem()
                    Box(reorder) {
                        AgentListRow(
                            r, divider = i < shown.lastIndex || groups.isNotEmpty(), query = query,
                            onLongClick = actions.onSetPinned?.let { { menuFor = r.agent.id } },
                        ) { actions.onDiscuss(r.agent.id) }
                        AgentRowMenu(menuFor == r.agent.id, r.agent, canPin, onDismiss = { menuFor = null }, more = actions.agentMenu) { p -> actions.onSetPinned?.invoke(r.agent.id, p) }
                    }
                }
            }
            groups.forEachIndexed { i, g ->
                item(key = "g-" + g.group.id) { GroupListRow(g, divider = i < groups.lastIndex) { actions.onOpenGroup(g.group.id) } }
            }
            if (!searching && hidden.isNotEmpty()) {
                item(key = "hidden") {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH).clickable(role = Role.Button) { showHidden = !showHidden }.padding(horizontal = 20.dp, vertical = 12.dp)
                            .testTag(AGENTS_HIDDEN_ROW_TAG),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(OutlawIcons.Eye, null, tint = c.textSecondary, modifier = Modifier.size(ObsidianFinesse.iconSmall))
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.ab2_home_hidden), style = ObsidianType.quietRow, color = c.textPrimary, modifier = Modifier.weight(1f))
                        Text(hidden.size.toString(), style = ObsidianType.quiet, color = c.textSecondary)
                    }
                }
                if (showHidden) hidden.forEach { r ->
                    item(key = "h-" + r.agent.id) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH).clickable(role = Role.Button) { actions.onSetHidden(r.agent.id, false) }.padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AgentAvatar(r.agent, 32.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(r.agent.name, style = ObsidianType.quietRow, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(stringResource(R.string.ab2_home_show), style = ObsidianType.quiet, color = c.accent)
                        }
                    }
                }
            }
            if (!searching) archivedSection(ui.archived, showArchived, { showArchived = !showArchived }, actions, ui.archivedAgents)
        }
        Box(Modifier.align(Alignment.BottomCenter)) { bar() }
    }
}

/**
 * 2.2 (code critic B1 R2 M3): Agents › « Archivés » — the chats of agents the person deleted. A deleted agent is archived:
 * its folder, MEMORY.md and chats stay on the phone; its chats live here, never back in Récent. Folded by default.
 */
private fun androidx.compose.foundation.lazy.LazyListScope.archivedSection(
    archived: List<AgentTaskRowUi>,
    open: Boolean,
    onToggle: () -> Unit,
    actions: MyAgentsActions,
    agents: List<com.jarves.mh.outlaw.agents.PersonalAgent> = emptyList(),
) {
    if (archived.isEmpty() && agents.isEmpty()) return
    item(key = "archived") {
        val c = OutlawTheme.colors
        Row(
            Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH).clickable(role = Role.Button, onClick = onToggle).padding(horizontal = 20.dp, vertical = 12.dp)
                // Code critic B1 R3 N3: TalkBack hears « développé / réduit » (the expand/collapse actions), and a chevron shows it.
                .semantics { if (open) collapse { onToggle(); true } else expand { onToggle(); true } }
                .testTag(AGENTS_ARCHIVED_ROW_TAG),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(OutlawIcons.Archive, null, tint = c.textSecondary, modifier = Modifier.size(ObsidianFinesse.iconSmall))
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.f22h_archived), style = ObsidianType.quietRow, color = c.textPrimary, modifier = Modifier.weight(1f))
            // Design critic B1 R3 NIT: the locale's digits (Arabic-Indic in Arabic, next to « ٤ د » and « ٦ »).
            Text(String.format(androidx.compose.ui.platform.LocalConfiguration.current.locales[0], "%d", maxOf(agents.size, archived.map { it.agent.id }.distinct().size)), style = ObsidianType.quiet, color = c.textSecondary)
            Spacer(Modifier.width(8.dp))
            Icon(if (open) OutlawIcons.ChevronUp else OutlawIcons.ChevronDown, null, tint = c.textTertiary, modifier = Modifier.size(14.dp))
        }
    }
    // F5 (AUDIT A P1 #27): each archived agent, with « Restaurer » (the dialog promised it is kept here).
    if (open) agents.forEach { a ->
        item(key = "ara-" + a.id) {
            val c = OutlawTheme.colors
            Row(
                Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH).padding(horizontal = 20.dp, vertical = 4.dp).testTag(AGENTS_ARCHIVED_AGENT_TAG),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.alpha(0.6f)) { AgentAvatar(a, 32.dp) }
                Spacer(Modifier.width(12.dp))
                Text(a.name, style = ObsidianType.quietRow, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                actions.onRestoreAgent?.let { restore ->
                    com.jarves.mh.ui.design.OutlawButton(
                        stringResource(R.string.f5_agent_restore),
                        { restore(a.id) },
                        Modifier.testTag(AGENTS_RESTORE_TAG_PREFIX + a.id),
                        kind = com.jarves.mh.ui.design.ButtonKind.Quiet,
                    )
                }
            }
        }
    }
    if (open) archived.forEach { r ->
        item(key = "ar-" + r.projectId + "/" + r.chatId) {
            val c = OutlawTheme.colors
            Row(
                Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH).clickable(role = Role.Button) { actions.onOpenTask(r.projectId, r.chatId) }.padding(horizontal = 20.dp, vertical = 8.dp)
                    .testTag(AGENTS_ARCHIVED_CHAT_TAG),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.alpha(0.6f)) { AgentAvatar(r.agent, 32.dp) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.title, style = ObsidianType.quietRow.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(r.agent.name + com.jarves.mh.ui.design.joinSeparator() + r.whenLabel, style = ObsidianType.quiet, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun BarGlyph(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    // Design loop r11 (judge r10b: white hairline discs beside filled grey ones in one bar): the one header disc.
    com.jarves.mh.ui.HeaderCircleButton(icon, label, onClick, modifier)
}

@Composable
private fun MenuRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    DropdownMenuItem(
        text = { Text(label, style = ObsidianType.quietRow, color = c.textPrimary) },
        leadingIcon = { Icon(icon, null, tint = c.textSecondary, modifier = Modifier.size(ObsidianFinesse.iconSmall)) },
        onClick = onClick,
        modifier = Modifier.heightIn(min = MIN_TOUCH),
    )
}

@Composable
private fun SearchPill(onOpen: () -> Unit) {
    val c = OutlawTheme.colors
    val label = stringResource(R.string.f22a_search)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(c.textPrimary.copy(alpha = if (c.isDark) 0.10f else 0.05f))
            .clickable(role = Role.Button, onClickLabel = label, onClick = onOpen)
            .padding(horizontal = 14.dp)
            .testTag(AGENTS_SEARCH_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(OutlawIcons.Search, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
        Text(label, style = IosType.body, color = c.textSecondary, maxLines = 1, modifier = Modifier.padding(start = 10.dp))
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, onDone: () -> Unit) {
    val c = OutlawTheme.colors
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(ObsidianFinesse.tonalFill()).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(OutlawIcons.Search, null, tint = c.textSecondary, modifier = Modifier.size(ObsidianFinesse.iconSmall))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(stringResource(R.string.f22a_search_hint), style = ObsidianType.quietRow, color = c.textTertiary, maxLines = 1)
            BasicTextField(
                value, onChange, singleLine = true,
                textStyle = ObsidianType.quietRow.copy(color = c.textPrimary),
                cursorBrush = SolidColor(c.textPrimary),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onDone() }),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "" },
            )
        }
    }
}

internal const val AGENTS_LIST_TIME_TAG = "f22-agents-list-time"
internal const val AGENTS_LIST_TYPING_TAG = "o11-agents-list-typing"
internal const val AGENTS_LIST_PREVIEW_TAG = "v027-agents-list-preview"

/** One agent, flat: mascot, name and role tag, the time (or the state), one line of last words, « T’attend ». */
@Composable
internal fun AgentListRow(r: AgentRowUi, divider: Boolean, modifier: Modifier = Modifier, query: String = "", onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    val a = r.agent
    val click = if (onLongClick != null) Modifier.androidx_combined(onClick, onLongClick, stringResource(R.string.v020_agent_menu)) else Modifier.clickable(role = Role.Button, onClick = onClick)
    Column(modifier.fillMaxWidth().then(click).testTag(AGENTS_LIST_ROW_TAG)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            AgentAvatar(a, 52.dp, running = r.running)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    // Design critic B1 R1 MUST: name + tag take the row, then 8 dp, then the time pinned to the row's end
                    // (the end edge in LTR and in RTL), like a messaging app.
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(com.jarves.mh.ui.search.SearchWords.highlight(a.name, query), style = ObsidianType.navRow.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        // 0.2.2 n°4: no role chip (Grok Bot shows the name alone).
                    }
                    // 0.1.1 (messaging app): the time of the last message on the right, always; « en train d'écrire… » is
                    // the preview line while the agent works.
                    val trailing = r.at?.let { relativeTime(it) }
                    if (trailing != null) {
                        Spacer(Modifier.width(8.dp))
                        Text(trailing, style = ObsidianType.caption, color = if (r.waiting || r.unread) c.accent else c.textTertiary, maxLines = 1,
                            modifier = Modifier.testTag(AGENTS_LIST_TIME_TAG))
                    }
                    // 0.2.0 N2: unread — one emerald dot, like a messaging app (TalkBack says « Non lu »).
                    if (r.unread && !r.running) {
                        Spacer(Modifier.width(6.dp))
                        val unreadLabel = stringResource(R.string.v020_unread)
                        Box(Modifier.size(10.dp).clip(CircleShape).background(c.accent).semantics { contentDescription = unreadLabel }.testTag(AGENTS_LIST_UNREAD_TAG))
                    }
                }
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Design critic B1 R1 S1: a French preview inside an RTL row keeps its own direction (no flipped « ? » or « … »).
                    if (r.running) {
                        // 0.2.2 item 3: the real step (« recherche… », « lit des fichiers… »), never always « en train d'écrire… ».
                        Text(stringResource(com.jarves.mh.ui.v022.LiveStatus.label(r.step ?: com.jarves.mh.ui.v022.LiveStatus.Step.THINKS)).replaceFirstChar { it.uppercase() }, style = ObsidianType.quiet, color = c.accent, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).testTag(AGENTS_LIST_TYPING_TAG))
                    } else {
                        Text(com.jarves.mh.ui.search.SearchWords.highlight(agentSubtitle(r) ?: agentTagline(a), query), style = ObsidianType.quiet.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textSecondary, maxLines = 2, // 0.2.0 N1: two lines of last words, like Messages
                             // Design loop r3 (judge r2, RTL zigzag): the words keep their own direction, but the line sits on
                             // the list's start edge, under the name, whatever language it is in (Messages, WhatsApp).
                             textAlign = if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left,
                             overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).testTag(AGENTS_LIST_PREVIEW_TAG))
                    }
                    if (r.waiting) {
                        Spacer(Modifier.width(8.dp))
                        // A state, not chrome: the accent dot and the word (TalkBack reads the word).
                        WaitingDot()
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.ab2_home_waits), style = ObsidianType.caption, color = c.textPrimary, maxLines = 1)
                    }
                }
            }
        }
        // 0.2.2 n°4 (Grok + Hark): no dividers — air between rows instead ([divider] kept for callers).
    }
}

const val AGENTS_LIST_UNREAD_TAG = "v020-agents-unread"
const val AGENTS_PINNED_TAG = "v020-agents-pinned"

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun Modifier.androidx_combined(onClick: () -> Unit, onLongClick: () -> Unit, longLabel: String): Modifier =
    this.then(Modifier.combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick, onLongClickLabel = longLabel))

/** 0.2.0 N1: the pinned agents (at most three) as big mascots with their names — each one only here, not again below. */
@Composable
internal fun PinnedAgentsRow(pinned: List<AgentRowUi>, onOpen: (String) -> Unit, onLongClick: (String) -> Unit) {
    val c = OutlawTheme.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 8.dp, bottom = 16.dp).testTag(AGENTS_PINNED_TAG), horizontalArrangement = Arrangement.SpaceEvenly) {
        pinned.take(com.jarves.mh.outlaw.agents.AgentPins.MAX).forEach { r ->
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).androidx_combined({ onOpen(r.agent.id) }, { onLongClick(r.agent.id) }, stringResource(R.string.v020_agent_menu))
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box {
                    // 0.2.2 n°4 (Grok Bot's hero row): about 96 dp, the name under, a star on the main (first pinned) agent.
                    AgentAvatar(r.agent, 88.dp, running = r.running)
                    if (r.agent.pinned && r == pinned.first()) Box(
                        Modifier.align(Alignment.BottomEnd).size(26.dp).clip(CircleShape).background(c.background).padding(3.dp)
                            .clip(CircleShape).background(c.accent).testTag(AGENTS_HERO_STAR_TAG),
                        contentAlignment = Alignment.Center,
                    ) { Icon(OutlawIcons.Star, null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(12.dp)) }
                    if (r.unread && !r.running) Box(Modifier.align(Alignment.TopEnd).size(14.dp).clip(CircleShape).background(c.background).padding(2.dp).clip(CircleShape).background(c.accent))
                }
                Spacer(Modifier.height(6.dp))
                Text(r.agent.name, style = ObsidianType.quietRow.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

const val AGENTS_HERO_STAR_TAG = "v022c-agents-hero-star"

/** 0.2.0 N1 (Y1 adds the rest): the agent's long-press menu. */
@Composable
internal fun AgentRowMenu(expanded: Boolean, agent: PersonalAgent, canPin: Boolean, onDismiss: () -> Unit, more: AgentMenuActions? = null, onPin: (Boolean) -> Unit) {
    var askDelete by androidx.compose.runtime.remember(agent.id) { androidx.compose.runtime.mutableStateOf(false) }
    com.jarves.mh.ui.design.ios.IosContextMenu(expanded = expanded, onDismiss = onDismiss) {
        com.jarves.mh.ui.design.ios.IosContextMenuItem(
            stringResource(if (agent.pinned) R.string.v020_unpin else R.string.v020_pin), OutlawIcons.Pin,
            onClick = { onDismiss(); onPin(!agent.pinned) }, enabled = agent.pinned || canPin, divider = false,
        )
        // 0.2.0 Y1: Épingler · Dupliquer · Sections · Renommer · Supprimer, each with its Lucide glyph.
        if (more != null) {
            com.jarves.mh.ui.design.ios.IosContextMenuItem(stringResource(R.string.v020_menu_duplicate), OutlawIcons.Copy, onClick = { onDismiss(); more.onDuplicate(agent.id) })
            com.jarves.mh.ui.design.ios.IosContextMenuItem(stringResource(R.string.v020_menu_sections), OutlawIcons.ListChecks, onClick = { onDismiss(); more.onSections(agent.id) })
            com.jarves.mh.ui.design.ios.IosContextMenuItem(stringResource(R.string.v020_menu_rename), OutlawIcons.Pencil, onClick = { onDismiss(); more.onRename(agent.id) })
            com.jarves.mh.ui.design.ios.IosContextMenuItem(stringResource(R.string.v020_menu_delete), OutlawIcons.Trash, onClick = { onDismiss(); askDelete = true }, destructive = true)
        }
    }
    if (askDelete && more != null) {
        com.jarves.mh.ui.settings.SettingsGlassDialog(
            title = stringResource(R.string.f22h_delete_title, agent.name),
            body = stringResource(R.string.f22h_delete_body),
            confirm = stringResource(R.string.v020_menu_delete),
            destructive = true,
            onConfirm = { askDelete = false; more.onDelete(agent.id) },
            dismissLabel = stringResource(R.string.action_cancel),
            onDismiss = { askDelete = false },
        )
    }
}

/** 0.2.0 Y1: the rest of an agent's long-press menu (null = Épingler only). */
class AgentMenuActions(
    val onDuplicate: (String) -> Unit = {},
    val onSections: (String) -> Unit = {},
    val onRename: (String) -> Unit = {},
    val onDelete: (String) -> Unit = {},
)

const val GROUP_ROW_PREVIEW_TAG = "o11f-group-row-preview"

/** 0.1.1 groups: up to three members' faces in a square — one large on the start top, two small at the bottom end. */
@Composable
private fun GroupCollage(members: List<PersonalAgent>, modifier: Modifier = Modifier) {
    Box(modifier) {
        when (members.size) {
            0 -> Unit
            1 -> AgentAvatar(members[0], 44.dp)
            2 -> {
                AgentAvatar(members[0], 30.dp)
                AgentAvatar(members[1], 30.dp, Modifier.align(Alignment.BottomEnd))
            }
            else -> {
                AgentAvatar(members[0], 26.dp, Modifier.align(Alignment.TopCenter))
                AgentAvatar(members[1], 24.dp, Modifier.align(Alignment.BottomStart))
                AgentAvatar(members[2], 24.dp, Modifier.align(Alignment.BottomEnd))
            }
        }
    }
}

/** A group, flat like an agent: its members' faces, its name, and its conversation's newest line. */
@Composable
private fun GroupListRow(g: AgentGroupRowUi, divider: Boolean, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).testTag(AGENTS_LIST_ROW_TAG)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            // 0.1.1 groups (WhatsApp): the group's face is its members' faces, up to three, in a 44 dp collage.
            GroupCollage(g.members, Modifier.size(44.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(g.group.name, style = ObsidianType.navRow, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                // « Nom : dernier message » once the group has talked; before that, who is in it.
                val last = g.last
                val who = last?.let { w -> if (w.speaker == null) androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.o11_reply_to_you) else g.members.firstOrNull { it.id == w.speaker }?.name }
                Text(
                    if (last != null && who != null) "$who : ${last.preview}" else joinNames(g.members.map { it.name }),
                    style = ObsidianType.quiet, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag(GROUP_ROW_PREVIEW_TAG),
                )
            }
        }
        // 0.2.2 n°4 (Grok + Hark): no dividers — air between rows instead ([divider] kept for callers).
    }
}

/**
 * The « T’attend » accent dot: it pulses softly once when it appears (Guest 11:11Z), then stays still; still from the
 * start under reduced motion.
 */
@Composable
private fun WaitingDot() {
    val c = OutlawTheme.colors
    val reduced = com.jarves.mh.ui.motion.LocalReducedMotion.current
    val pulse = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(reduced) {
        if (!reduced) {
            val half = com.jarves.mh.ui.agents.AgentMotion.PULSE_MS / 2
            pulse.animateTo(1f, com.jarves.mh.ui.motion.AgentSpecs.fade(half))
            pulse.animateTo(0f, com.jarves.mh.ui.motion.AgentSpecs.fade(half))
        }
    }
    Box(
        Modifier.size(8.dp)
            .graphicsLayer { val k = 1f + 0.35f * pulse.value; scaleX = k; scaleY = k }
            .clip(CircleShape).background(c.accent),
    )
}

/** F5: an archived agent's row in « Archivés », and its « Restaurer » button (+ the agent id). */
const val AGENTS_ARCHIVED_AGENT_TAG = "f5-archived-agent"
const val AGENTS_RESTORE_TAG_PREFIX = "f5-agent-restore-"

/** 0.2.2 n°4: the row's one line — the last real words or request, never a greeting (« salut » is not a subtitle). */
internal fun agentSubtitle(r: AgentRowUi): String? =
    listOfNotNull(r.preview, r.lastLine).map { it.trim() }.firstOrNull { it.isNotEmpty() && !isSmallTalk(it) }

private val SMALL_TALK = Regex(
    "^(salut|bonjour|bonsoir|coucou|hello|hey|hi|yo|slt|cc|wesh|merci|ok|okay|d\u0027accord|hola|buenas|gracias|привет|здравствуйте|спасибо|你好|您好|谢谢|مرحبا|السلام عليكم|شكرا|नमस्ते|धन्यवाद)" +
        "([\\s,!.?…]*(à toi|a toi|toi|ça va|ca va|tout le monde|there|you|everyone))?[\\s,!.?…🙂😊👋]*$",
    RegexOption.IGNORE_CASE,
)

/** A greeting or a bare thank-you with nothing asked. */
internal fun isSmallTalk(text: String): Boolean = SMALL_TALK.matches(text.trim())
