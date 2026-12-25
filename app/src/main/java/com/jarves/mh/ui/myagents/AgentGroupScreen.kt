package com.jarves.mh.ui.myagents

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentGroup
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.design.IosTileColors
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.theme.OutlawTheme

const val AGENT_GROUP_TAG = "ab2-agent-group"
const val AGENT_GROUP_CHIP_TAG = "ab2-agent-group-chip"

/** A group row on the agents home; [last] = its conversation's newest line (0.1.1: « Nom : dernier message »). */
data class AgentGroupRowUi(val group: AgentGroup, val members: List<PersonalAgent>, val last: GroupLastWord? = null)

/** 0.1.1 groups: the open chat is this group's conversation (its header, and each answer signed by its member). */
data class ChatGroupUi(val group: AgentGroup, val members: List<PersonalAgent>)

val LocalChatGroup = androidx.compose.runtime.staticCompositionLocalOf<ChatGroupUi?> { null }

class AgentGroupActions(
    val onBack: () -> Unit = {},
    /** members (agent ids), message → true when the message left (one task per member). */
    val onSend: (List<String>, String) -> Boolean = { _, _ -> false },
    val onSave: (name: String, members: List<String>, hue: com.jarves.mh.outlaw.agents.AgentHue) -> Unit = { _, _, _ -> },
    val onDelete: (() -> Unit)? = null,
    val onCreateAgent: () -> Unit = {},
    /**
     * F5 (AUDIT A P2 #68): « Ajouter ou créer un agent » with the group as it stands (name, members, colour), so the host
     * keeps it before leaving for the creator. Null = [onCreateAgent] (the draft was lost).
     */
    val onCreateAgentKeeping: ((name: String, members: List<String>, hue: com.jarves.mh.outlaw.agents.AgentHue) -> Unit)? = null,
    /**
     * F5 (AUDIT A P1 #21): members (agent ids, in order), message → how many tasks started (they start in order and stop
     * at the first that cannot). Fewer than all: the message stays, « 2 sur 3 envoyés » shows, and the next send goes to
     * the ones left only. Null = [onSend].
     */
    val onSendTo: ((List<String>, String) -> Int)? = null,
)

/** « Jules, Astra et Opal » (the composer's placeholder and the group's default name). */
@Composable
fun joinNames(names: List<String>): String {
    val and = stringResource(R.string.ab2_g_and)
    return when (names.size) {
        0 -> ""
        1 -> names[0]
        else -> names.dropLast(1).joinToString(", ") + and + names.last()
    }
}

/**
 * A group of agents (2.0.0-beta2 agents B, Guest's refs): « À : » with removable agent chips, a search that adds agents,
 * « Ajouter ou créer un agent », the group's name, and a composer « Écrire à Jules, Astra et Opal » that starts one task
 * per member.
 */
@Composable
fun AgentGroupScreen(group: AgentGroup?, agents: List<PersonalAgent>, actions: AgentGroupActions, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    androidx.activity.compose.BackHandler(onBack = actions.onBack)
    var members by rememberSaveable(group?.id) { mutableStateOf(group?.members.orEmpty().filter { id -> agents.any { it.id == id } }) }
    var query by rememberSaveable(group?.id) { mutableStateOf("") }
    var name by rememberSaveable(group?.id) { mutableStateOf(group?.name.orEmpty()) }
    var message by rememberSaveable(group?.id) { mutableStateOf("") }
    // F5 (AUDIT A P1 #21): who already got this message (a partial send), and « n sur N envoyés ».
    var delivered by rememberSaveable(group?.id) { mutableStateOf(listOf<String>()) }
    // CRITIC_F5 S9: the « n sur N envoyés » line survives a rotation with [delivered] (kotlin.Pair is Serializable).
    var partial by rememberSaveable(group?.id) { mutableStateOf<Pair<Int, Int>?>(null) }
    var confirmDelete by rememberSaveable(group?.id) { mutableStateOf(false) }
    var hueName by rememberSaveable(group?.id) { mutableStateOf(group?.hue ?: com.jarves.mh.outlaw.agents.AgentHue.INDIGO.name) }
    val hue = com.jarves.mh.outlaw.agents.AgentHue.entries.firstOrNull { it.name == hueName } ?: com.jarves.mh.outlaw.agents.AgentHue.INDIGO
    val chosen = members.mapNotNull { id -> agents.firstOrNull { it.id == id } }
    val others = agents.filter { it.id !in members && (query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) || (agentTag(it)?.contains(query.trim(), ignoreCase = true) == true)) }
    val names = joinNames(chosen.map { it.name })
    val hint = if (chosen.isEmpty()) stringResource(R.string.ab2_g_write_empty) else stringResource(R.string.ab2_g_write_to, names)
    val roomWorkflows = com.jarves.mh.ui.buzz.LocalRoomWorkflows.current
    LargeTitleScaffold(
        title = group?.name ?: stringResource(R.string.ab2_g_new),
        grouped = true,
        navigation = { BackLink(actions.onBack) },
        bottomBar = {
            Column {
                partial?.let { (done, total) ->
                    Text(
                        stringResource(R.string.f5_group_partial, done, total),
                        style = IosType.footnote,
                        color = c.danger,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag(GROUP_PARTIAL_TAG),
                    )
                }
                AgentTaskComposer(message, hint, onChange = { message = it }) {
                    if (message.isBlank() || members.isEmpty()) return@AgentTaskComposer
                    val sendTo = actions.onSendTo
                    if (sendTo == null) {
                        if (actions.onSend(members, message.trim())) message = ""
                        return@AgentTaskComposer
                    }
                    val targets = members.filter { it !in delivered }
                    val n = sendTo(targets, message.trim())
                    if (n >= targets.size) {
                        message = ""; delivered = emptyList(); partial = null
                    } else {
                        delivered = delivered + targets.take(n)
                        partial = delivered.size to members.size
                    }
                }
            }
        },
        modifier = modifier.testTag(AGENT_GROUP_TAG),
    ) {
        item(key = "to") {
            InsetGroupedSection {
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.ab2_g_to), style = IosType.body, color = c.textSecondary)
                    Spacer(Modifier.width(8.dp))
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        chosen.forEach { a ->
                            val remove = stringResource(R.string.ab2_g_remove, a.name)
                            Row(
                                Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(CircleShape)
                                    .background(c.textPrimary.copy(alpha = 0.07f))
                                    .clickable(role = Role.Button, onClickLabel = remove) { members = members - a.id }
                                    .semantics { contentDescription = remove }
                                    .padding(start = 4.dp, end = 10.dp)
                                    .testTag(AGENT_GROUP_CHIP_TAG),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AgentAvatar(a, 26.dp)
                                Spacer(Modifier.width(6.dp))
                                Text(a.name, style = IosType.subheadline.copy(fontWeight = FontWeight.W600), color = c.textPrimary, maxLines = 1)
                                Spacer(Modifier.width(6.dp))
                                Icon(OutlawIcons.Close, null, tint = c.textSecondary, modifier = Modifier.size(13.dp))
                            }
                        }
                    }
                }
                Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(c.border))
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(OutlawIcons.Search, null, tint = c.textTertiary, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
                        if (query.isEmpty()) Text(stringResource(R.string.ab2_g_search), style = IosType.body, color = c.textTertiary, maxLines = 1)
                        BasicTextField(query, { query = it.take(40) }, singleLine = true, textStyle = IosType.body.copy(color = c.textPrimary), cursorBrush = SolidColor(c.textPrimary), modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
        item(key = "suggest") {
            InsetGroupedSection() {
                others.forEach { a ->
                    InsetGroupedRow(
                        title = a.name,
                        value = agentTag(a),
                        leading = { AgentAvatar(a, 34.dp) },
                        trailing = { Icon(OutlawIcons.CirclePlus, null, tint = IosTileColors.blue(c.isDark), modifier = Modifier.size(22.dp)) },
                        onClick = { members = members + a.id; query = "" },
                    )
                }
                InsetGroupedRow(
                    title = stringResource(R.string.ab2_g_add_or_create),
                    leading = { Box(Modifier.size(34.dp).clip(CircleShape).background(c.textSecondary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) { Icon(OutlawIcons.Plus, null, tint = c.textSecondary, modifier = Modifier.size(18.dp)) } },
                    divider = false,
                    onClick = { actions.onCreateAgentKeeping?.invoke(name.ifBlank { names }, members, hue) ?: actions.onCreateAgent() },
                )
            }
        }
        item(key = "name") {
            InsetGroupedSection {
                Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(stringResource(R.string.ab2_g_name), style = IosType.footnote, color = c.textSecondary)
                    Spacer(Modifier.height(2.dp))
                    Box {
                        if (name.isEmpty()) Text(names.ifBlank { stringResource(R.string.ab2_g_name_hint) }, style = IosType.body, color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        BasicTextField(name, { name = it.take(40) }, singleLine = true, textStyle = IosType.body.copy(color = c.textPrimary), cursorBrush = SolidColor(c.textPrimary), modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
        item(key = "colour") {
            InsetGroupedSection(header = stringResource(R.string.ab2_g_colour)) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    com.jarves.mh.outlaw.agents.AgentHue.entries.forEach { h ->
                        val sel = h == hue
                        val label = h.label()
                        Box(
                            Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.RadioButton) { hueName = h.name }
                                .semantics { contentDescription = label; selected = sel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier.size(32.dp).clip(CircleShape)
                                    .then(if (sel) Modifier.border(2.5.dp, c.textPrimary, CircleShape).padding(4.dp).clip(CircleShape) else Modifier)
                                    .background(androidx.compose.ui.graphics.Brush.linearGradient(h.gradient(c.isDark))),
                            )
                        }
                    }
                }
            }
        }
        // 0.2.5 Buzz B: the room's automations (a saved room only).
        if (group != null) roomWorkflows?.let { wf ->
            item(key = "workflows") { com.jarves.mh.ui.buzz.RoomWorkflowsSection(group.id, chosen, wf) }
        }
        item(key = "save") {
            PrimaryButton(
                stringResource(R.string.ab2_g_save),
                onClick = { if (members.isNotEmpty()) actions.onSave(name.ifBlank { names }, members, hue) },
                enabled = members.isNotEmpty(),
                modifier = Modifier.padding(horizontal = IosMetrics.layoutMargin, vertical = 8.dp).fillMaxWidth(),
            )
        }
        actions.onDelete?.let { del ->
            item(key = "delete") {
                // F5 (AUDIT A P1 #36): a confirmation first, like an agent's « Supprimer ».
                InsetGroupedSection { InsetGroupedRow(title = stringResource(R.string.ab2_g_delete), divider = false, destructive = true, onClick = { confirmDelete = true }, modifier = Modifier.testTag(GROUP_DELETE_TAG)) }
            }
        }
    }
    val del = actions.onDelete
    if (confirmDelete && del != null) {
        com.jarves.mh.ui.settings.SettingsGlassDialog(
            title = stringResource(R.string.f5_group_delete_title, group?.name.orEmpty()),
            body = stringResource(R.string.f5_group_delete_body),
            confirm = stringResource(R.string.ab2_g_delete),
            destructive = true,
            onConfirm = { confirmDelete = false; del() },
            dismissLabel = stringResource(R.string.action_cancel),
            onDismiss = { confirmDelete = false },
        )
    }
}

/** F5: the group's « Supprimer le groupe » row, and the partial-send line (tests). */
const val GROUP_DELETE_TAG = "f5-group-delete"
const val GROUP_PARTIAL_TAG = "f5-group-partial"

/** The groups section of the agents home: stacked heads, name, members; then « Créer un groupe ». */
@Composable
internal fun AgentGroupsSection(groups: List<AgentGroupRowUi>, onOpen: (String?) -> Unit) {
    val c = OutlawTheme.colors
    InsetGroupedSection(header = if (groups.isEmpty()) null else stringResource(R.string.ab2_g_section)) {
        groups.forEach { g ->
            InsetGroupedRow(
                title = g.group.name,
                value = joinNames(g.members.map { it.name }),
                leading = { StackedHeads(g.members, size = 30.dp, max = 3) },
                chevron = true,
                onClick = { onOpen(g.group.id) },
            )
        }
        InsetGroupedRow(
            title = stringResource(R.string.ab2_g_new),
            leading = { Box(Modifier.size(29.dp).clip(ContinuousCornerShape(7.dp)).background(IosTileColors.indigo(c.isDark)), contentAlignment = Alignment.Center) { Icon(OutlawIcons.Users, null, tint = Color.White, modifier = Modifier.size(17.dp)) } },
            divider = false,
            onClick = { onOpen(null) },
        )
    }
}
