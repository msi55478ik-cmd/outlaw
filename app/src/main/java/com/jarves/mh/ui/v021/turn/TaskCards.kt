package com.jarves.mh.ui.v021.turn

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/**
 * OUTLAW 0.2.1 n°13 (Antigravity's task list + walkthrough). agy's headless stream carries no task events (only
 * step_update steps, ag-more/docs/cli_headless.md), so the agent writes two small fences the thread draws natively:
 *   ```outlaw-tasks  {"id":"t1","title":"…","items":["…","…"],"done":[0]}   — the list (once), then updates
 *   ```outlaw-tasks  {"id":"t1","done":[0,1]}                                 — ticks: the first card ticks live
 *   ```outlaw-report {"summary":"…","changes":["…"],"files":["…"],"media":["…png"]}  — « Compte rendu » at the end
 */
@Immutable
data class TaskList(val id: String, val title: String?, val items: List<String>, val done: Set<Int>)

@Immutable
data class TurnReport(val summary: String, val changes: List<String>, val files: List<String>, val media: List<String>)

object TurnFenceParse {
    private const val MAX_ITEMS = 40
    private const val MAX_LEN = 300

    fun tasks(code: String): TaskList? = runCatching {
        val o = JSONObject(code.trim())
        val id = o.optString("id").trim().ifEmpty { "tasks" }.take(64)
        val items = o.optJSONArray("items").strings().take(MAX_ITEMS)
        val doneArr = o.optJSONArray("done")
        val done = buildSet { if (doneArr != null) for (i in 0 until doneArr.length()) doneArr.optInt(i, -1).takeIf { it >= 0 }?.let(::add) }
        if (items.isEmpty() && doneArr == null) return null
        TaskList(id, o.optString("title").trim().takeIf { it.isNotEmpty() }?.take(80), items, done)
    }.getOrNull()

    fun report(code: String): TurnReport? = runCatching {
        val o = JSONObject(code.trim())
        val r = TurnReport(
            summary = o.optString("summary").trim().take(1_200),
            changes = o.optJSONArray("changes").strings().take(MAX_ITEMS),
            files = o.optJSONArray("files").strings().take(MAX_ITEMS),
            media = o.optJSONArray("media").strings().take(12),
        )
        r.takeIf { it.summary.isNotEmpty() || it.changes.isNotEmpty() || it.files.isNotEmpty() || it.media.isNotEmpty() }
    }.getOrNull()

    private fun JSONArray?.strings(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { i -> optString(i).trim().takeIf { it.isNotEmpty() && it != "null" }?.take(MAX_LEN) }
    }
}

/**
 * The live state of each task list by id: the list's names (from the block that has them) and every tick seen so
 * far (a union, so it does not matter which block the screen draws first).
 */
object TaskBoard {
    private val _lists = MutableStateFlow<Map<String, TaskList>>(emptyMap())
    val lists: StateFlow<Map<String, TaskList>> = _lists.asStateFlow()

    fun publish(list: TaskList) = _lists.update { all ->
        val old = all[list.id]
        val merged = if (old == null) list else TaskList(
            id = list.id,
            title = old.title ?: list.title,
            items = if (old.items.size >= list.items.size) old.items else list.items,
            done = old.done + list.done,
        )
        if (merged == old) all else all + (list.id to merged)
    }

    fun reset() { _lists.value = emptyMap() }
}

/** Opens a file or capture the agent named (the chat's file viewer); null = rows are shown, not tappable. */
val LocalTurnFileOpener = staticCompositionLocalOf<((String) -> Unit)?> { null }

const val TASKS_CARD_TAG = "v021t_tasks_card"
const val TASKS_TICK_TAG = "v021t_tasks_tick"
const val REPORT_CARD_TAG = "v021t_report_card"

@Composable
internal fun TurnCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = OutlawTheme.colors
    Surface(
        shape = RoundedCornerShape(14.dp), color = c.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, c.border),
        modifier = modifier.fillMaxWidth(),
    ) { Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { content() } }
}

/** The block as written; the first block of a list (the one with names) is the live card, later ones a tick line. */
@Composable
fun TasksBlock(block: TaskList) {
    remember(block) { TaskBoard.publish(block); true }
    val board by TaskBoard.lists.collectAsState()
    val live = board[block.id] ?: block
    if (block.items.isEmpty()) TasksTickLine(live) else TasksCard(live)
}

@Composable
fun TasksCard(list: TaskList) {
    val c = OutlawTheme.colors
    val doneCount = list.items.indices.count { it in list.done }
    TurnCard(Modifier.testTag(TASKS_CARD_TAG)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 32.dp)) {
            Icon(OutlawIcons.ListChecks, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
            Text(
                list.title ?: stringResource(R.string.v021t_tasks_title),
                style = MaterialTheme.typography.titleSmall, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 8.dp).semantics { heading() },
            )
            Text(stringResource(R.string.v021t_tasks_count, doneCount, list.items.size), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
        list.items.forEachIndexed { i, name -> TaskRow(name, i in list.done) }
    }
}

@Composable
private fun TaskRow(name: String, done: Boolean) {
    val c = OutlawTheme.colors
    val state = stringResource(if (done) R.string.v021t_task_done else R.string.v021t_task_todo)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 32.dp).semantics(mergeDescendants = true) { stateDescription = state },
    ) {
        if (done) {
            Surface(shape = CircleShape, color = c.accent, modifier = Modifier.size(18.dp)) {
                Icon(OutlawIcons.Check, contentDescription = null, tint = c.onAccent, modifier = Modifier.padding(3.dp))
            }
        } else {
            Surface(shape = CircleShape, color = Color.Transparent, border = androidx.compose.foundation.BorderStroke(1.5.dp, c.borderStrong), modifier = Modifier.size(18.dp)) {}
        }
        Text(
            name, style = MaterialTheme.typography.bodyMedium,
            color = if (done) c.textSecondary else c.textPrimary,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}

/** A later update of a list: one grey line « Tâches : 2 sur 4 faites » (the card above ticks itself). */
@Composable
fun TasksTickLine(list: TaskList) {
    val c = OutlawTheme.colors
    val total = list.items.size
    val done = if (total > 0) list.items.indices.count { it in list.done } else list.done.size
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 32.dp).testTag(TASKS_TICK_TAG)) {
        Icon(OutlawIcons.CheckCircle, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(16.dp))
        Text(
            if (total > 0) stringResource(R.string.v021t_tasks_progress, done, total) else stringResource(R.string.v021t_tasks_progress_bare, done),
            style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/** « Compte rendu »: what changed, the files, the captures — each openable when the chat can open it. */
@Composable
fun ReportCard(report: TurnReport) {
    val c = OutlawTheme.colors
    val open = LocalTurnFileOpener.current
    TurnCard(Modifier.testTag(REPORT_CARD_TAG)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 32.dp)) {
            Icon(OutlawIcons.FileText, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
            Text(
                stringResource(R.string.v021t_report_title), style = MaterialTheme.typography.titleSmall, color = c.textPrimary,
                modifier = Modifier.padding(start = 8.dp).semantics { heading() },
            )
        }
        if (report.summary.isNotEmpty()) Text(report.summary, style = MaterialTheme.typography.bodyMedium, color = c.textPrimary, modifier = Modifier.padding(vertical = 4.dp))
        if (report.changes.isNotEmpty()) {
            Section(stringResource(R.string.v021t_report_changes))
            report.changes.forEach { line ->
                Row(Modifier.padding(vertical = 2.dp)) {
                    Text("•", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium)
                    Text(line, style = MaterialTheme.typography.bodyMedium, color = c.textPrimary, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
        if (report.files.isNotEmpty()) {
            Section(stringResource(R.string.v021t_report_files))
            report.files.forEach { path -> OpenRow(path, OutlawIcons.FileCode, open) }
        }
        if (report.media.isNotEmpty()) {
            Section(stringResource(R.string.v021t_report_media))
            report.media.forEach { path -> MediaRow(path, open) }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title, style = MaterialTheme.typography.labelMedium, color = OutlawTheme.colors.textSecondary, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
    )
}

private fun shortName(path: String) = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }

@Composable
private fun OpenRow(path: String, icon: androidx.compose.ui.graphics.vector.ImageVector, open: ((String) -> Unit)?, leading: (@Composable () -> Unit)? = null) {
    val c = OutlawTheme.colors
    val name = shortName(path)
    val a11y = stringResource(R.string.v021t_open_named, name)
    val rowContent: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            if (leading != null) leading() else Icon(icon, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(name, style = MaterialTheme.typography.bodyMedium.ltrPath(), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                val folder = path.trimEnd('/').substringBeforeLast('/', "")
                if (folder.isNotEmpty()) Text(folder, style = MaterialTheme.typography.bodySmall.ltrPath(), color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
            }
            if (open != null) Icon(OutlawIcons.ChevronRight, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(16.dp))
        }
    }
    if (open != null) {
        Surface(
            onClick = { open(path) }, color = Color.Transparent,
            modifier = Modifier.semantics { contentDescription = a11y; role = Role.Button },
        ) { rowContent() }
    } else rowContent()
}

@Composable
private fun MediaRow(path: String, open: ((String) -> Unit)?) {
    val thumb = remember(path) {
        runCatching {
            val f = java.io.File(path)
            if (!f.isFile || f.length() > 30L * 1024 * 1024) null
            else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 160 && bounds.outHeight / (sample * 2) >= 160) sample *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }
        }.getOrNull()
    }
    val video = path.substringAfterLast('.').lowercase() in setOf("mp4", "webm", "mov", "mkv", "3gp")
    OpenRow(path, if (video) OutlawIcons.Play else OutlawIcons.Camera, open, leading = thumb?.let { bmp ->
        @Composable { Image(bmp, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp))) }
    })
}

/** A path or a command reads left to right in every language; it still sits on the start side (right in Arabic). */
@Composable
internal fun androidx.compose.ui.text.TextStyle.ltrPath(): androidx.compose.ui.text.TextStyle {
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    return copy(
        textDirection = androidx.compose.ui.text.style.TextDirection.Ltr,
        textAlign = if (rtl) androidx.compose.ui.text.style.TextAlign.Right else androidx.compose.ui.text.style.TextAlign.Left,
    )
}
