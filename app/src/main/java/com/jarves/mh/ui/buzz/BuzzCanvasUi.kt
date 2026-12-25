package com.jarves.mh.ui.buzz

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.BuzzCanvas
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.SecondaryButton
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme

/*
 * OUTLAW 0.2.5 item 5 C (Guest 10:59 Nov 6, Buzz « shared canvas », block/buzz Apache-2.0): the room's shared page — opened
 * from the room header, read as formatted text, rewritten by the person or by a member, every change kept as a version.
 */

const val CANVAS_SHEET_TAG = "v025-canvas-sheet"
const val CANVAS_EDIT_TAG = "v025-canvas-edit"
const val CANVAS_FIELD_TAG = "v025-canvas-field"
const val CANVAS_SAVE_TAG = "v025-canvas-save"
const val CANVAS_LINE_TAG = "v025-canvas-line"
const val CANVAS_RESTORE_TAG = "v025-canvas-restore"
const val CANVAS_HEADER_TAG = "v025-canvas-header"

class RoomCanvasActions(
    val history: (groupId: String) -> List<BuzzCanvas.Version>,
    /** The person writes the page; true when it changed. */
    val save: (groupId: String, text: String) -> Boolean,
)

val LocalRoomCanvas = staticCompositionLocalOf<RoomCanvasActions?> { null }

/** Which room's canvas is open (the header button and the bubbles' « a mis à jour le canevas » open it). */
object RoomCanvasUi { val open = mutableStateOf<String?>(null) }

/** In a member's bubble: « A mis à jour le canevas › » (the block itself never shows). */
@Composable
fun CanvasUpdatedLine(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Row(
        // Design loop r2 (judge r1, Buzz): a system line — grey 13 sp, no box — not a card heavier than the messages.
        modifier.padding(top = 2.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onOpen).padding(end = 8.dp).testTag(CANVAS_LINE_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(OutlawIcons.Pin, null, tint = c.textSecondary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.v025_canvas_updated), style = IosType.footnote, color = c.textSecondary)
        Spacer(Modifier.width(4.dp))
        Icon(OutlawIcons.ChevronRight, null, tint = c.textTertiary, modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun whenText(at: Long): String =
    android.text.format.DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString()

/** The canvas page: who changed it last, the page (formatted), « Modifier », and the earlier versions with « Remettre ». */
@Composable
fun RoomCanvasSheetContent(groupId: String, members: List<PersonalAgent>, actions: RoomCanvasActions, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    var version by remember { mutableIntStateOf(0) }
    val history = remember(groupId, version) { actions.history(groupId) }
    val current = history.lastOrNull()
    var editing by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable(groupId) { mutableStateOf(current?.text.orEmpty()) }
    val you = stringResource(R.string.v025_canvas_you)
    val nameOf = { by: String? -> if (by == null) you else members.firstOrNull { it.id == by }?.name ?: "—" }
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.background).verticalScroll(rememberScrollState())
            .padding(vertical = 12.dp).testTag(CANVAS_SHEET_TAG),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(OutlawIcons.Pin, null, tint = c.accentText, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.v025_canvas_title), style = IosType.headline, color = c.textPrimary, modifier = Modifier.weight(1f).semantics { heading() })
            val close = stringResource(R.string.action_cancel)
            Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { onClose() }.semantics { contentDescription = close }, contentAlignment = Alignment.Center) {
                Icon(OutlawIcons.Close, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
            }
        }
        if (current != null) Text(
            stringResource(R.string.v025_canvas_by, nameOf(current.by), whenText(current.at)),
            style = IosType.footnote, color = c.textSecondary, modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface)
                .border(0.5.dp, c.border, RoundedCornerShape(16.dp)).padding(16.dp),
        ) {
            if (editing) {
                Box {
                    if (draft.isEmpty()) Text(stringResource(R.string.v025_canvas_hint), style = IosType.body, color = c.textTertiary)
                    BasicTextField(
                        draft, { draft = it.take(BuzzCanvas.MAX) }, minLines = 8, textStyle = IosType.body.copy(color = c.textPrimary),
                        cursorBrush = SolidColor(c.accent), modifier = Modifier.fillMaxWidth().testTag(CANVAS_FIELD_TAG),
                    )
                }
            } else if (current == null || current.text.isBlank()) {
                Text(stringResource(R.string.v025_canvas_empty), style = IosType.body, color = c.textSecondary)
            } else {
                com.jarves.mh.ui.MarkdownText(current.text, color = c.textPrimary)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (editing) {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(stringResource(R.string.action_cancel), onClick = { editing = false; draft = current?.text.orEmpty() }, modifier = Modifier.weight(1f))
                PrimaryButton(stringResource(R.string.v025_canvas_save), onClick = { actions.save(groupId, draft); editing = false; version++ }, modifier = Modifier.weight(1f).testTag(CANVAS_SAVE_TAG))
            }
        } else {
            PrimaryButton(
                stringResource(R.string.v025_canvas_edit), onClick = { draft = current?.text.orEmpty(); editing = true },
                icon = OutlawIcons.Pencil, modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().testTag(CANVAS_EDIT_TAG),
            )
        }
        val older = history.dropLast(1).asReversed()
        if (older.isNotEmpty() && !editing) {
            Text(stringResource(R.string.v025_canvas_versions), style = IosType.footnote, color = c.textSecondary, modifier = Modifier.padding(start = 32.dp, top = 16.dp, bottom = 6.dp).semantics { heading() })
            Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface)) {
                older.take(6).forEachIndexed { i, v ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text(v.text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.trimStart('#', ' ').orEmpty(), style = IosType.subheadline, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(com.jarves.mh.ui.design.joinParts(nameOf(v.by), whenText(v.at)), style = IosType.footnote, color = c.textSecondary, maxLines = 1)
                        }
                        Box(
                            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { actions.save(groupId, v.text); version++ }
                                .padding(horizontal = 12.dp).testTag(CANVAS_RESTORE_TAG),
                            contentAlignment = Alignment.Center,
                        ) { Text(stringResource(R.string.v025_canvas_restore), style = IosType.subheadline.copy(fontWeight = FontWeight.W600), color = c.accentText) }
                    }
                    if (i < older.take(6).lastIndex) Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(c.border))
                }
            }
        }
    }
}

/** The canvas of [groupId] when it is the open one. */
@Composable
fun RoomCanvasDialog(groupId: String, members: List<PersonalAgent>) {
    val actions = LocalRoomCanvas.current ?: return
    if (RoomCanvasUi.open.value != groupId) return
    Dialog(onDismissRequest = { RoomCanvasUi.open.value = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        RoomCanvasSheetContent(groupId, members, actions, onClose = { RoomCanvasUi.open.value = null }, modifier = Modifier.padding(12.dp))
    }
}
