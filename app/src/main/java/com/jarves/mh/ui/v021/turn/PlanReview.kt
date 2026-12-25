package com.jarves.mh.ui.v021.turn

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jarves.mh.R
import com.jarves.mh.ui.MarkdownText
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * OUTLAW 0.2.1 n°14 (Antigravity's implementation plan, reviewed): the agent writes its plan in an ```outlaw-plan
 * fence (Markdown); the thread shows a « Plan » card, a tap opens it full screen, a long press on a passage adds a
 * comment, and the bottom bar answers in one message: « Continuer » (emerald) or « Relire » (all comments at once).
 */
typealias TurnSend = (String) -> Unit

/** Sends a message in this chat as the person (the composer's send); null in a read-only chat = no buttons. */
val LocalTurnSend = staticCompositionLocalOf<TurnSend?> { null }

@Immutable
data class PlanDoc(val title: String?, val passages: List<String>)

object PlanParse {
    /** Splits the plan into passages a finger can pick: headings, paragraphs, each list item, each code block. */
    fun parse(markdown: String): PlanDoc? {
        val text = markdown.replace("\r\n", "\n").trim()
        if (text.isEmpty()) return null
        val passages = ArrayList<String>()
        val cur = StringBuilder()
        var inCode = false
        fun flush() { cur.toString().trim().takeIf { it.isNotEmpty() }?.let(passages::add); cur.setLength(0) }
        for (line in text.lines()) {
            val t = line.trimStart()
            if (t.startsWith("```")) {
                if (!inCode) { flush(); inCode = true; cur.appendLine(line) } else { cur.appendLine(line); inCode = false; flush() }
                continue
            }
            if (inCode) { cur.appendLine(line); continue }
            when {
                t.isEmpty() -> flush()
                t.startsWith("#") -> { flush(); passages += line.trim() }
                Regex("^([-*+]|\\d+[.)])\\s+.*").matches(t) -> { flush(); cur.appendLine(line) }
                else -> cur.appendLine(line)
            }
        }
        flush()
        if (passages.isEmpty()) return null
        val title = passages.firstOrNull()?.takeIf { it.startsWith("#") }?.trimStart('#')?.trim()?.takeIf { it.isNotEmpty() }
        return PlanDoc(title, passages.take(400))
    }

    /** The plain words of a passage (no Markdown marks), for a quote. */
    fun plain(passage: String): String = passage.lines().joinToString(" ") { l ->
        l.trim().removePrefix("```").trimStart('#', '-', '*', '+', '>', ' ').replace(Regex("^\\d+[.)]\\s+"), "").replace("**", "").replace("`", "")
    }.replace(Regex("\\s+"), " ").trim()

    /** « Relire »: one message with every comment under the words it is about, in plan order. */
    fun reviewMessage(intro: String, doc: PlanDoc, comments: Map<Int, String>): String = buildString {
        append(intro)
        comments.toSortedMap().forEach { (i, note) ->
            val quote = doc.passages.getOrNull(i)?.let(::plain)?.take(240) ?: return@forEach
            append("\n\n> ").append(quote).append('\n').append(note.trim())
        }
    }
}

/** Comments survive closing the full-screen view (one map per plan block, by its stable scope). */
object PlanReviews {
    private val maps = HashMap<String, SnapshotStateMap<Int, String>>()
    private val answered = mutableStateMapOf<String, Boolean>()
    fun comments(scope: String): SnapshotStateMap<Int, String> = maps.getOrPut(scope) { mutableStateMapOf() }
    /** True = continued, false = review sent; absent = not answered yet. */
    fun answer(scope: String): Boolean? = answered[scope]
    fun answered(scope: String, continued: Boolean) { answered[scope] = continued }
    fun reset() { maps.clear(); answered.clear() }
}

const val PLAN_CARD_TAG = "v021t_plan_card"
const val PLAN_SCREEN_TAG = "v021t_plan_screen"
const val PLAN_CONTINUE_TAG = "v021t_plan_continue"
const val PLAN_REVIEW_TAG = "v021t_plan_review"
const val PLAN_PASSAGE_TAG = "v021t_plan_passage_"

@Composable
fun PlanBlock(doc: PlanDoc, scope: String) {
    var open by rememberSaveable(scope) { mutableStateOf(false) }
    PlanCard(doc, scope, onOpen = { open = true })
    if (open) {
        Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            PlanScreen(doc, scope, onClose = { open = false })
        }
    }
}

@Composable
fun PlanCard(doc: PlanDoc, scope: String, onOpen: () -> Unit) {
    val c = OutlawTheme.colors
    val comments = PlanReviews.comments(scope)
    val answer = PlanReviews.answer(scope)
    val openA11y = stringResource(R.string.v021t_plan_open)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(
            onClick = onOpen, shape = RoundedCornerShape(14.dp), color = c.surface,
            border = androidx.compose.foundation.BorderStroke(1.dp, c.border),
            modifier = Modifier.fillMaxWidth().testTag(PLAN_CARD_TAG).semantics { role = Role.Button; contentDescription = openA11y + ". " + (doc.title ?: "") },
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(10.dp), color = c.surfaceRaised, modifier = Modifier.size(40.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(OutlawIcons.FileText, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(20.dp)) }
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(stringResource(R.string.v021t_plan_title), style = MaterialTheme.typography.labelMedium, color = c.textSecondary)
                    Text(
                        doc.title ?: PlanParse.plain(doc.passages.first()), style = MaterialTheme.typography.bodyLarge, color = c.textPrimary,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (comments.isNotEmpty()) CountBadge(comments.size)
                Icon(OutlawIcons.ChevronRight, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
            }
        }
        when (answer) {
            true -> GreyNote(stringResource(R.string.v021t_plan_continued))
            false -> GreyNote(stringResource(R.string.v021t_plan_reviewed))
            null -> Unit
        }
    }
}

@Composable
private fun GreyNote(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 28.dp)) {
        Icon(OutlawIcons.Check, contentDescription = null, tint = OutlawTheme.colors.textSecondary, modifier = Modifier.size(14.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = OutlawTheme.colors.textSecondary, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun CountBadge(n: Int) {
    val c = OutlawTheme.colors
    val a11y = pluralStringResource(R.plurals.v021t_comments, n, n)
    Surface(shape = CircleShape, color = c.accent, modifier = Modifier.padding(end = 6.dp).heightIn(min = 22.dp).semantics { contentDescription = a11y }) {
        Text(n.toString(), color = c.onAccent, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlanScreen(doc: PlanDoc, scope: String, onClose: () -> Unit) {
    val c = OutlawTheme.colors
    val send = LocalTurnSend.current
    val comments = PlanReviews.comments(scope)
    var editing by remember { mutableStateOf<Int?>(null) }
    val continueMsg = stringResource(R.string.v021t_plan_continue_message)
    val reviewIntro = stringResource(R.string.v021t_plan_review_message)
    Surface(color = c.background, modifier = Modifier.fillMaxSize().testTag(PLAN_SCREEN_TAG)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(OutlawIcons.Close, contentDescription = stringResource(R.string.v021t_close), tint = c.textPrimary) }
                Text(
                    doc.title ?: stringResource(R.string.v021t_plan_title), style = MaterialTheme.typography.titleMedium, color = c.textPrimary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).semantics { heading() },
                )
                if (comments.isNotEmpty()) CountBadge(comments.size)
                Spacer(Modifier.width(8.dp))
            }
            HorizontalDivider(color = c.border)
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                item {
                    Text(stringResource(R.string.v021t_plan_hint), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(bottom = 8.dp))
                }
                itemsIndexed(doc.passages) { i, passage ->
                    // The title is already the top bar's; it is not repeated as the first passage.
                    if (i == 0 && doc.title != null && passage.startsWith("#")) return@itemsIndexed
                    val note = comments[i]
                    val commentLabel = stringResource(R.string.v021t_plan_comment)
                    Column(
                        Modifier.fillMaxWidth()
                            .background(if (note != null) c.accentContainer.copy(alpha = 0.35f) else Color.Transparent, RoundedCornerShape(8.dp))
                            .combinedClickable(onClick = {}, onLongClick = { editing = i }, onLongClickLabel = commentLabel)
                            .semantics { customActions = listOf(CustomAccessibilityAction(commentLabel) { editing = i; true }) }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .testTag(PLAN_PASSAGE_TAG + i),
                    ) {
                        MarkdownText(passage, color = c.textPrimary)
                        if (note != null) {
                            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.Top) {
                                Icon(OutlawIcons.Chat, contentDescription = null, tint = c.accentText, modifier = Modifier.size(14.dp).padding(top = 2.dp))
                                Text(note, style = MaterialTheme.typography.bodySmall, color = c.textPrimary, modifier = Modifier.padding(start = 6.dp))
                            }
                        }
                    }
                }
            }
            val editingAt = editing
            if (editingAt != null) {
                HorizontalDivider(color = c.border)
                CommentEditor(
                    passage = PlanParse.plain(doc.passages[editingAt]),
                    initial = comments[editingAt].orEmpty(),
                    onSave = { text -> if (text.isBlank()) comments.remove(editingAt) else comments[editingAt] = text.trim().take(1_000); editing = null },
                    onCancel = { editing = null },
                )
            } else if (send != null) {
                HorizontalDivider(color = c.border)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (comments.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                send(PlanParse.reviewMessage(reviewIntro, doc, comments.toMap()))
                                PlanReviews.answered(scope, continued = false); onClose()
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(PLAN_REVIEW_TAG),
                        ) { Text(stringResource(R.string.v021t_plan_review), color = c.textPrimary) }
                    }
                    Button(
                        onClick = { send(continueMsg); PlanReviews.answered(scope, continued = true); onClose() },
                        colors = ButtonDefaults.buttonColors(containerColor = c.success, contentColor = c.onAccent),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(PLAN_CONTINUE_TAG),
                    ) { Text(stringResource(R.string.v021t_plan_continue)) }
                }
            }
        }
    }
}

const val PLAN_COMMENT_FIELD_TAG = "v021t_plan_comment_field"
const val PLAN_COMMENT_SAVE_TAG = "v021t_plan_comment_save"

/** The comment, written in place of the bottom bar (no dialog over the plan): the passage quoted, a field, Ajouter / Annuler. */
@Composable
private fun CommentEditor(passage: String, initial: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    val c = OutlawTheme.colors
    var text by remember(passage) { mutableStateOf(initial) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.v021t_quote, passage), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        OutlinedTextField(
            value = text, onValueChange = { text = it.take(1_000) },
            placeholder = { Text(stringResource(R.string.v021t_plan_comment_hint), color = c.textSecondary) },
            shape = RoundedCornerShape(14.dp), maxLines = 4,
            modifier = Modifier.fillMaxWidth().testTag(PLAN_COMMENT_FIELD_TAG),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.v021t_cancel), color = c.textPrimary) }
            Button(
                onClick = { onSave(text) },
                colors = ButtonDefaults.buttonColors(containerColor = c.success, contentColor = c.onAccent),
                modifier = Modifier.heightIn(min = 48.dp).testTag(PLAN_COMMENT_SAVE_TAG),
            ) { Text(stringResource(R.string.v021t_plan_comment_save)) }
        }
    }
}
