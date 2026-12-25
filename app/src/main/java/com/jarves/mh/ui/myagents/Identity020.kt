package com.jarves.mh.ui.myagents

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.MemoryNotes
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.obsidian.MIN_TOUCH
import com.jarves.mh.ui.obsidian.ObsidianType
import com.jarves.mh.ui.theme.OutlawTheme

/*
 * OUTLAW 0.2.0 A6 (Guest 2 Nov 4:47: « comme pour Meta Muse aussi mémoire soul et mémoires »; « Oui » to the graph):
 * the agent page's Mémoire tab is Muse's « Identity » — « Âme » (its personality) and « Mémoire » (its MEMORY.md drawn
 * as text), each read here and edited full screen with « Enregistrer »; « Liste / Graphe » over the Mémoire; « Oublier »
 * on every note, asked once. The grey line says when it is read and that it is tidied (MemoryTidyRunner runs once a day).
 * Nothing moves: the graph is drawn still (so reduce-motion has nothing to stop).
 */

enum class MemoryView { LIST, GRAPH }
enum class IdentityEditor { SOUL, MEMORY }

const val IDENTITY_SOUL_TAG = "v020m-soul"
const val IDENTITY_SOUL_EDITOR_TAG = "v020m-soul-editor"
const val IDENTITY_EDITOR_SAVE_TAG = "v020m-editor-save"
const val IDENTITY_EDITOR_CANCEL_TAG = "v020m-editor-cancel"
const val IDENTITY_VIEW_TAG = "v020m-view-"
const val IDENTITY_GRAPH_TAG = "v020m-graph"
const val IDENTITY_DOT_TAG = "v020m-dot-"
const val IDENTITY_FORGET_TAG = "v020m-forget-"
const val IDENTITY_FORGET_CONFIRM_TAG = "v020m-forget-confirm"
const val IDENTITY_READ_LINE_TAG = "v020m-read-line"
const val IDENTITY_NOTE_SHEET_TAG = "v020m-note-sheet"
const val IDENTITY_SEE_ALL_TAG = "v020m-see-all"

/** « Liste » shows this many notes before « Tout voir ». */
const val LIST_FOLDED = 3

/** The personality's length, as in « Modifier » (Z2) and a shared agent file (Z5). */
const val SOUL_MAX_CHARS = 400

@Composable
fun AgentIdentityTab(
    agentId: String,
    agentName: String,
    personality: String?,
    memory: String,
    onSavePersonality: (String) -> Unit,
    onSaveMemory: (String) -> Unit,
    initialView: MemoryView = MemoryView.LIST,
    /** Gauntlet R3 (code S3): the Mémoire as it is NOW (a running turn may have added notes since the page was drawn). */
    readMemory: () -> String = { memory },
    /** 0.2.5 item 4: the page's SOUL / SOUVENIR cards open the same editors from outside. */
    openEditor: IdentityEditor? = null,
    onEditorClosed: () -> Unit = {},
    /** 0.2.5: false under the page's SOUL card (the « Âme » row would say it twice). */
    showSoul: Boolean = true,
) {
    val c = OutlawTheme.colors
    var editor by rememberSaveable(agentId) { mutableStateOf<IdentityEditor?>(null) }
    androidx.compose.runtime.LaunchedEffect(openEditor) { if (openEditor != null) editor = openEditor }
    androidx.compose.runtime.LaunchedEffect(editor) { if (editor == null && openEditor != null) onEditorClosed() }
    var view by rememberSaveable(agentId) { mutableStateOf(initialView) }
    var asking by remember(agentId, memory) { mutableStateOf<MemoryNotes.Note?>(null) }
    var openNode by remember(agentId, memory) { mutableStateOf<MemoryNotes.Node?>(null) }
    val notes = remember(memory) { MemoryNotes.notes(memory) }
    var all by rememberSaveable(agentId) { mutableStateOf(false) }
    val edit = stringResource(R.string.chat_edit)
    Column(Modifier.fillMaxWidth()) {
        // « Âme »: its personality, four lines at most, the whole card opens the editor.
        if (showSoul) InsetGroupedSection(header = stringResource(R.string.v020m_soul)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH)
                    .clickable(role = Role.Button, onClickLabel = edit) { editor = IdentityEditor.SOUL }
                    .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp).testTag(IDENTITY_SOUL_TAG),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val soul = personality?.trim().orEmpty()
                Text(
                    soul.ifEmpty { stringResource(R.string.v020m_soul_empty) },
                    style = IosType.callout.copy(textDirection = TextDirection.Content),
                    color = if (soul.isEmpty()) c.textSecondary else c.textPrimary,
                    maxLines = 4, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Icon(OutlawIcons.Pencil, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
            }
        }
        // « Mémoire » with « Modifier » on its header line, then « Liste / Graphe » (only when there is something to draw).
        Row(
            Modifier.fillMaxWidth().padding(start = IosMetrics.layoutMargin + 16.dp, end = IosMetrics.layoutMargin, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.v2_agent_memory), style = IosType.footnote, color = c.textSecondary,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            Box(
                Modifier.heightIn(min = MIN_TOUCH).clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button) { editor = IdentityEditor.MEMORY }
                    .padding(horizontal = 12.dp).testTag(AGENT_MEMORY_MORE_TAG),
                contentAlignment = Alignment.Center,
            ) { Text(edit, style = IosType.subheadline, color = c.accentText) }
        }
        if (notes.isNotEmpty()) ViewToggle(view) { view = it }
        InsetGroupedSection {
            if (view == MemoryView.GRAPH && notes.isNotEmpty()) {
                MemoryGraphView(remember(memory, agentName) { MemoryNotes.graph(memory, agentName) }) { openNode = it }
            } else {
                Column(Modifier.fillMaxWidth().testTag(AGENT_MEMORY_PREVIEW_TAG)) {
                    if (notes.isEmpty()) {
                        Text(
                            stringResource(R.string.v2_agent_memory_empty), style = IosType.callout, color = c.textSecondary,
                            modifier = Modifier.padding(16.dp),
                        )
                    } else {
                        // Three notes, then « Tout voir » opens the rest here (the page keeps its Cerveau in sight).
                        val shown = if (all || notes.size <= LIST_FOLDED + 1) notes else notes.take(LIST_FOLDED)
                        var section: String? = null
                        shown.forEachIndexed { i, n ->
                            if (n.section != null && n.section != section) {
                                Text(
                                    n.section, style = IosType.footnote.copy(fontWeight = FontWeight.W600, textDirection = TextDirection.Content),
                                    color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = if (i == 0) 12.dp else 12.dp).semantics { heading() },
                                )
                            }
                            section = n.section
                            NoteRow(n) { asking = n }
                        }
                        if (shown.size < notes.size) {
                            InsetGroupedRow(
                                title = stringResource(R.string.v020m_see_all, notes.size), divider = false, chevron = true, onClick = { all = true },
                                modifier = Modifier.testTag(IDENTITY_SEE_ALL_TAG),
                            )
                        }
                    }
                }
            }
        }
        Text(
            stringResource(R.string.v020m_read_line), style = IosType.footnote, color = c.textSecondary,
            modifier = Modifier.padding(start = IosMetrics.layoutMargin + 16.dp, end = IosMetrics.layoutMargin + 16.dp, bottom = 8.dp).testTag(IDENTITY_READ_LINE_TAG),
        )
    }
    when (editor) {
        IdentityEditor.SOUL -> IdentityEditorDialog(
            title = stringResource(R.string.v020m_soul), initial = personality.orEmpty(), placeholder = stringResource(R.string.v020_personality_hint),
            fieldTag = IDENTITY_SOUL_EDITOR_TAG, maxChars = SOUL_MAX_CHARS,
            onCancel = { editor = null }, onSave = { onSavePersonality(it.trim()); editor = null },
        )
        IdentityEditor.MEMORY -> IdentityEditorDialog(
            title = stringResource(R.string.v2_agent_memory), initial = memory, placeholder = stringResource(R.string.v2_agent_memory_empty),
            // Gauntlet R3 (code NIT): the file keeps 32 000 characters — the editor says so instead of a silent cut.
            fieldTag = AGENT_MEMORY_EDITOR_TAG, maxChars = com.jarves.mh.outlaw.agents.PersonalAgentStore.MEMORY_FILE_MAX,
            onCancel = { editor = null },
            // Gauntlet R4 (code S1): notes a running turn added while the editor was open are kept, after the edited text.
            onSave = { edited -> onSaveMemory(MemoryNotes.mergeEdit(memory, edited, readMemory())); editor = null },
        )
        null -> Unit
    }
    openNode?.let { node ->
        com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = { openNode = null }) {
            NoteSheet(node, notes.filter { it.id in node.notes }) { asking = it }
        }
    }
    asking?.let { n ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { asking = null },
            modifier = Modifier.padding(horizontal = 24.dp).widthIn(max = 420.dp),
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text(stringResource(R.string.v020m_forget_ask), style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = c.textPrimary) },
            text = { Text(n.text, style = IosType.callout.copy(textDirection = TextDirection.Content), color = c.textSecondary, maxLines = 6, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = { asking = null; openNode = null; onSaveMemory(MemoryNotes.forget(readMemory(), n)) },
                    modifier = Modifier.heightIn(min = MIN_TOUCH).testTag(IDENTITY_FORGET_CONFIRM_TAG),
                ) { Text(stringResource(R.string.v020m_forget), color = c.danger) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { asking = null }, modifier = Modifier.heightIn(min = MIN_TOUCH)) {
                    Text(stringResource(R.string.action_cancel), color = c.textPrimary)
                }
            },
        )
    }
}

/** A note's words as drawn: an @name is the name in bold (no @). */
internal fun shownWords(raw: String): String = raw.replace(Regex("@([\\p{L}][\\p{L}\\p{N}_\\-]*(?:\\.[\\p{L}\\p{N}_\\-]+)*)"), "**$1**")

/** One note in « Liste »: its words (Markdown drawn, never its marks) and « Oublier » (a 48 dp ×). */
@Composable
private fun NoteRow(n: MemoryNotes.Note, onForget: () -> Unit) {
    val c = OutlawTheme.colors
    val label = stringResource(R.string.v020m_forget_note, n.text)
    Row(
        Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            memoryPreview(shownWords(n.raw)), style = IosType.callout.copy(textDirection = TextDirection.Content), color = c.textPrimary,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
        )
        Box(
            Modifier.size(MIN_TOUCH).clip(CircleShape).clickable(role = Role.Button, onClick = onForget)
                .semantics { contentDescription = label }.testTag(IDENTITY_FORGET_TAG + n.id),
            contentAlignment = Alignment.Center,
        ) { Icon(OutlawIcons.Close, null, tint = c.textSecondary, modifier = Modifier.size(16.dp)) }
    }
}

/** « Liste / Graphe »: two segments, the open one raised (Muse's segmented pill), each a 48 dp tab. */
@Composable
private fun ViewToggle(view: MemoryView, onSelect: (MemoryView) -> Unit) {
    val c = OutlawTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = IosMetrics.layoutMargin, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp)).background(c.textPrimary.copy(alpha = 0.06f)).padding(3.dp).selectableGroup(),
    ) {
        MemoryView.entries.forEach { v ->
            val on = v == view
            Row(
                Modifier.weight(1f).heightIn(min = MIN_TOUCH).clip(RoundedCornerShape(11.dp))
                    .background(if (on) com.jarves.mh.ui.design.ios.IosColors.groupedCell(c) else androidx.compose.ui.graphics.Color.Transparent)
                    .then(if (on) Modifier.border(0.5.dp, c.border, RoundedCornerShape(11.dp)) else Modifier)
                    .selectable(selected = on, role = Role.Tab, onClick = { onSelect(v) })
                    .testTag(IDENTITY_VIEW_TAG + v.name.lowercase()),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (v == MemoryView.LIST) OutlawIcons.Menu else OutlawIcons.CircleDot, null, tint = if (on) c.textPrimary else c.textSecondary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(if (v == MemoryView.LIST) R.string.v020m_list else R.string.v020m_graph),
                    style = IosType.subheadline.copy(fontWeight = if (on) FontWeight.W600 else FontWeight.W400),
                    color = if (on) c.textPrimary else c.textSecondary, maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun kindWord(node: MemoryNotes.Node): String = when (node.type) {
    MemoryNotes.Type.CENTER -> stringResource(R.string.v020m_all)
    MemoryNotes.Type.GROUP -> stringResource(R.string.v020m_kind_group)
    MemoryNotes.Type.PERSON -> stringResource(R.string.v020m_kind_person)
    MemoryNotes.Type.NOTE -> when (node.kind) {
        MemoryNotes.Kind.PERSON -> stringResource(R.string.v020m_kind_person)
        MemoryNotes.Kind.PROJECT -> stringResource(R.string.v020m_kind_project)
        MemoryNotes.Kind.PREFERENCE -> stringResource(R.string.v020m_kind_preference)
        MemoryNotes.Kind.NOTE -> stringResource(R.string.v020m_kind_note)
    }
}

/**
 * « Graphe »: the agent in the middle, its headings around it, its notes on the outer ring, the people it names inside;
 * thin lines, grey dots (a ring = a person, a square = a project), every dot a 48 dp target with its words for TalkBack.
 * Drawn mirrored in RTL; never animated.
 */
@Composable
fun MemoryGraphView(graph: MemoryNotes.Graph, onOpen: (MemoryNotes.Node) -> Unit) {
    val c = OutlawTheme.colors
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp).aspectRatio(1f).testTag(IDENTITY_GRAPH_TAG),
    ) {
        val side = maxWidth
        fun gx(n: MemoryNotes.Node) = if (rtl) 1f - n.x else n.x
        val byKey = graph.nodes.associateBy { it.key }
        val line = c.borderStrong
        Canvas(Modifier.fillMaxSize()) {
            graph.edges.forEach { e ->
                val a = byKey[e.from] ?: return@forEach
                val b = byKey[e.to] ?: return@forEach
                drawLine(line, Offset(gx(a) * size.width, a.y * size.height), Offset(gx(b) * size.width, b.y * size.height), strokeWidth = 1.dp.toPx())
            }
        }
        graph.nodes.forEach { n ->
            val cx = side * gx(n)
            val cy = side * n.y
            val desc = stringResource(R.string.v020m_dot, kindWord(n), n.label)
            Box(
                Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset(cx - MIN_TOUCH / 2, cy - MIN_TOUCH / 2).size(MIN_TOUCH).clip(CircleShape)
                    .clickable(role = Role.Button) { onOpen(n) }
                    .semantics { contentDescription = desc }.testTag(IDENTITY_DOT_TAG + n.key),
                contentAlignment = Alignment.Center,
            ) { Dot(n) }
            if (n.type != MemoryNotes.Type.NOTE) {
                Text(
                    n.label, style = IosType.caption2.copy(textDirection = TextDirection.Content), color = c.textSecondary,
                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset(cx - 42.dp, cy + 14.dp).width(84.dp)
                        .clearAndSetSemantics { }.clip(RoundedCornerShape(6.dp))
                        .background(com.jarves.mh.ui.design.ios.IosColors.groupedCell(c)).padding(horizontal = 4.dp),
                )
            } else {
                // Gauntlet R3 (design S4): a note dot says what it is in two words (the sheet has the whole note).
                Text(
                    MemoryNotes.shortLabel(n.label), style = IosType.caption2.copy(textDirection = TextDirection.Content), color = c.textSecondary,
                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset(cx - 32.dp, cy + 10.dp).width(64.dp)
                        .then(Modifier.wrapContentWidth())
                        .clearAndSetSemantics { }.testTag(IDENTITY_DOT_LABEL_TAG)
                        // Gauntlet R4: on the card's own colour, so a link never runs through the words.
                        .clip(RoundedCornerShape(6.dp)).background(com.jarves.mh.ui.design.ios.IosColors.groupedCell(c)).padding(horizontal = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun Dot(n: MemoryNotes.Node) {
    val c = OutlawTheme.colors
    val cell = com.jarves.mh.ui.design.ios.IosColors.groupedCell(c)
    when (n.type) {
        MemoryNotes.Type.CENTER -> Box(Modifier.size(22.dp).clip(CircleShape).background(c.textPrimary))
        MemoryNotes.Type.GROUP -> Box(Modifier.size(14.dp).clip(CircleShape).background(c.textPrimary))
        MemoryNotes.Type.PERSON -> Box(Modifier.size(14.dp).clip(CircleShape).background(cell).border(2.dp, c.textPrimary, CircleShape))
        MemoryNotes.Type.NOTE -> when (n.kind) {
            MemoryNotes.Kind.PERSON -> Box(Modifier.size(11.dp).clip(CircleShape).background(cell).border(2.dp, c.textSecondary, CircleShape))
            MemoryNotes.Kind.PROJECT -> Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(c.textSecondary))
            else -> Box(Modifier.size(10.dp).clip(CircleShape).background(c.textSecondary))
        }
    }
}

/** A dot's sheet: what it is, then each of its notes with « Oublier ». */
@Composable
private fun NoteSheet(node: MemoryNotes.Node, notes: List<MemoryNotes.Note>, onForget: (MemoryNotes.Note) -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp).testTag(IDENTITY_NOTE_SHEET_TAG)) {
        Text(
            kindWord(node), style = IosType.footnote, color = c.textSecondary,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
        )
        if (node.type != MemoryNotes.Type.NOTE) {
            Text(
                node.label, style = ObsidianType.section.copy(textDirection = TextDirection.Content), color = c.textPrimary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp).semantics { heading() },
            )
        }
        InsetGroupedSection {
            notes.forEachIndexed { i, n ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH).padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        memoryPreview(shownWords(n.raw)), style = IosType.body.copy(textDirection = TextDirection.Content), color = c.textPrimary,
                        modifier = Modifier.weight(1f).padding(vertical = 10.dp),
                    )
                    androidx.compose.material3.TextButton(
                        onClick = { onForget(n) },
                        modifier = Modifier.heightIn(min = MIN_TOUCH).testTag(IDENTITY_FORGET_TAG + n.id),
                    ) { Text(stringResource(R.string.v020m_forget), color = c.danger, style = IosType.body) }
                }
                if (i < notes.lastIndex) Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp).background(c.border))
            }
        }
    }
}

/** Full screen, over everything: « Annuler » · its title · « Enregistrer » (emerald once something changed). */
@Composable
fun IdentityEditorDialog(
    title: String,
    initial: String,
    placeholder: String,
    fieldTag: String,
    maxChars: Int?,
    onCancel: () -> Unit,
    onSave: (String) -> Unit,
) {
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        IdentityEditorScreen(title, initial, placeholder, fieldTag, maxChars, onCancel, onSave)
    }
}

@Composable
fun IdentityEditorScreen(
    title: String,
    initial: String,
    placeholder: String,
    fieldTag: String,
    maxChars: Int?,
    onCancel: () -> Unit,
    onSave: (String) -> Unit,
) {
    val c = OutlawTheme.colors
    var text by rememberSaveable(initial) { mutableStateOf(initial) }
    val changed = text != initial
    Column(Modifier.fillMaxSize().background(c.background).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp)) {
            Box(
                Modifier.align(Alignment.CenterStart).heightIn(min = MIN_TOUCH).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onCancel)
                    .padding(horizontal = 12.dp).testTag(IDENTITY_EDITOR_CANCEL_TAG),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.action_cancel), style = IosType.body, color = c.textPrimary) }
            // The title in the middle of the bar, whatever the width of « Annuler » and « Enregistrer ».
            Text(
                title, style = IosType.headline, color = c.textPrimary, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.Center).widthIn(max = 140.dp).semantics { heading() },
            )
            Box(
                Modifier.align(Alignment.CenterEnd).heightIn(min = MIN_TOUCH).clickable(enabled = changed, role = Role.Button) { onSave(text) }
                    .padding(horizontal = 8.dp, vertical = 6.dp).testTag(IDENTITY_EDITOR_SAVE_TAG),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.action_save), style = IosType.body.copy(fontWeight = FontWeight.W600),
                    color = if (changed) c.onAccent else c.textSecondary,
                    modifier = Modifier.clip(CircleShape).background(if (changed) c.accent else c.textPrimary.copy(alpha = 0.06f)).padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) {
            if (text.isEmpty()) Text(placeholder, style = IosType.body, color = c.textSecondary)
            BasicTextField(
                value = text, onValueChange = { text = if (maxChars != null) it.take(maxChars) else it },
                textStyle = IosType.body.copy(color = c.textPrimary, textDirection = TextDirection.Content),
                cursorBrush = SolidColor(c.textPrimary),
                // Gauntlet R3: TalkBack hears what is being edited (the placeholder is only drawn).
                modifier = Modifier.fillMaxWidth().testTag(fieldTag).semantics { contentDescription = title },
            )
        }
        // Gauntlet R3 (design N6 / code NIT): near the limit, the count shows — nothing is cut without a word.
        if (maxChars != null && text.length >= maxChars * 8 / 10) {
            Text(
                String.format(java.util.Locale.getDefault(), "%d / %d", text.length, maxChars), style = IosType.footnote,
                color = if (text.length >= maxChars) c.danger else c.textSecondary,
                modifier = Modifier.align(Alignment.End).padding(horizontal = 20.dp, vertical = 8.dp).testTag(IDENTITY_EDITOR_COUNT_TAG),
            )
        }
    }
}

const val IDENTITY_EDITOR_COUNT_TAG = "v020m-editor-count"
const val IDENTITY_DOT_LABEL_TAG = "v020m-dot-label"
