package com.jarves.mh.ui.v022

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * 0.2.2 item 1b (Guest 3 Nov 1:42 PM « ce truc qui s'ouvre dans les conversations gâche le côté pro », 1:47 PM « comme grok
 * bot … on copiera sur comment chatgpt fait »): an agent's steps in plain words. One function maps a step (tool + command)
 * to a human phrase; consecutive similar steps group (« A parcouru 4 dossiers »). Raw commands and paths only in a row's
 * detail, relative to the project, never the workspace's internal name.
 */
object StepSummary {
    enum class Kind { BROWSED_DIR, READ_FILE, SEARCHED_PROJECT, SEARCHED_WEB, RAN_TESTS, EDITED_FILE, LOOKED_CHANGES, COMMITTED, FETCHED, BROWSED_WEB, RAN_COMMAND, THOUGHT, USED_TOOL, SUBAGENT, MEMORY }

    /** One row: its kind, the thing it touched (a folder, a file, a query, a site; null = none to say), how many steps. */
    data class Row(
        val kind: Kind, val arg: String?, val count: Int, val details: List<String>,
        /** 0.2.2 n°1 (builder #3): a step that ended in error — its own row, its reason in plain words, « Réessayer ». */
        val failed: Boolean = false,
        val reason: com.jarves.mh.ui.obsidian.ToolFailure.Reason? = null,
        val exitCode: Int? = null,
        /** « verbe · objet → résultat »: the lines a single read returned (« A lu main.py · 1 331 lignes »). */
        val lines: Int? = null,
        /** The raw output kept for the detail view (a failure's words, behind the tap). */
        val output: String? = null,
        /** A second grey line: an external tool's target (« theme.json (write file) »), under its readable name. */
        val sub: String? = null,
    )

    /** Reads, listings, searches and thinking: the quiet steps, drawn faded (Grok); writes and errors stand out. */
    fun isQuiet(row: Row): Boolean = !row.failed && row.kind in QUIET
    private val QUIET = setOf(Kind.BROWSED_DIR, Kind.READ_FILE, Kind.SEARCHED_PROJECT, Kind.LOOKED_CHANGES, Kind.THOUGHT)

    /** Sub-agents and memory show as one-line chips (Claude / ChatGPT), never as step rows. */
    fun isChip(kind: Kind): Boolean = kind == Kind.SUBAGENT || kind == Kind.MEMORY

    /** Brand names an external tool's server id reads as (« github » → « GitHub »); else McpPill's readable id. */
    private val BRANDS = mapOf(
        "github" to "GitHub", "gitlab" to "GitLab", "google_drive" to "Google Drive", "gdrive" to "Google Drive", "drive" to "Google Drive",
        "google_docs" to "Google Docs", "google_sheets" to "Google Sheets", "gmail" to "Gmail", "google_calendar" to "Google Agenda",
        "calendar" to "Agenda", "notion" to "Notion", "slack" to "Slack", "linear" to "Linear", "youtube" to "YouTube", "figma" to "Figma",
    )
    fun toolName(server: String): String =
        BRANDS[server.trim().lowercase().replace('-', '_')] ?: com.jarves.mh.ui.obsidian.McpPill.label(server)
    private val AGY_READ = setOf("view_file", "view_file_outline", "view_code_item", "read_file")
    private val AGY_LIST = setOf("list_dir", "list_directory")
    private val AGY_SEARCH = setOf("grep_search", "find_by_name", "codebase_search")
    private val AGY_EDIT = setOf("write_to_file", "replace_file_content", "multi_replace_file_content", "edit_file")
    private val SUBAGENT_TOOLS = setOf("task", "agent", "subagent", "spawn_agent", "invoke_subagent")
    private val MEMORY_PATH = Regex("(^|/)(\\.outlaw/memory/|MEMORY\\.md$)")

    private val TESTS = Regex("(gradle\\S*\\s+\\S*(test|check|lint)|gradlew\\s+\\S*(test|check|lint)|npm (run )?test|pnpm test|yarn test|pytest|jest|vitest|cargo test|go test|mvn test)")
    private val READERS = setOf("cat", "head", "tail", "sed", "less", "more", "wc", "stat", "file", "bat")
    private val LISTERS = setOf("ls", "tree", "find", "du", "pwd", "realpath")
    private val SEARCHERS = setOf("rg", "grep", "ag", "ack")

    /** A path as the person may see it: relative to the project; internal folders (workspace name, harness) → null. */
    fun relative(path: String): String? {
        var p = path.trim().trim('"', '\'').removeSuffix("/")
        if (p.isEmpty() || p.contains(".outlaw-harness") || p.contains("/.gemini") || p.startsWith("~")) return null
        val ws = Regex("^/workspace/[^/]+/?").find(p)
        if (ws != null) p = p.substring(ws.value.length)
        else if (p.startsWith("/")) return null
        p = p.removePrefix("./")
        return p.ifEmpty { null }
    }

    private fun base(path: String?): String? = path?.let { relative(it) }?.substringAfterLast('/')?.takeIf { it.isNotBlank() && it != "." }
    private fun args(cmd: String): List<String> = cmd.trim().split(Regex("\\s+")).drop(1).filter { !it.startsWith("-") && it != "|" }
    private fun host(url: String): String? = Regex("https?://([^/\\s:?#]+)").find(url)?.groupValues?.get(1)?.removePrefix("www.")
    private fun quoted(q: String?): String? = q?.trim()?.trim('"', '\'')?.take(40)?.takeIf { it.isNotBlank() }

    fun of(item: ActivityItem): Row {
        val base = classify(item)
        if (!item.failed) {
            val lines = if (base.kind == Kind.READ_FILE) item.output?.takeIf { it.isNotBlank() }?.trimEnd('\n')?.lines()?.size else null
            return base.copy(lines = lines)
        }
        val why = com.jarves.mh.ui.obsidian.ToolFailure.explain(item.tool, item.output, item.detail)
        // 0.2.2 B3 (A3-10): a task that had already finished when it was stopped is not a failed step.
        if (why.reason == com.jarves.mh.ui.obsidian.ToolFailure.Reason.TASK_GONE) return base
        return base.copy(failed = true, reason = why.reason, exitCode = why.exitCode, output = item.output)
    }

    private fun classify(item: ActivityItem): Row {
        val detail = item.detail.trim()
        val tool = item.tool?.lowercase().orEmpty()
        fun row(kind: Kind, arg: String?) = Row(kind, arg, 1, listOfNotNull(detail.takeIf { it.isNotEmpty() }))
        if (item.kind == ActivityKind.THINK) return Row(Kind.THOUGHT, null, 1, emptyList())
        // The readable name of an external tool (« A utilisé GitHub · create issue »), as the step card showed it.
        com.jarves.mh.ui.obsidian.McpPill.parse(item.tool, item.detail)?.let { p ->
            if (p.server.lowercase().contains("memory")) return row(Kind.MEMORY, null)
            return row(Kind.USED_TOOL, toolName(p.server)).copy(sub = p.target.takeIf { it.isNotBlank() })
        }
        if (tool in SUBAGENT_TOOLS) return row(Kind.SUBAGENT, detail.lineSequence().firstOrNull()?.trim()?.take(60)?.takeIf { it.isNotBlank() && !it.startsWith("{") })
        if (tool in setOf("write", "edit", "multiedit") + AGY_EDIT && MEMORY_PATH.containsMatchIn(detail)) return row(Kind.MEMORY, null)
        if (tool == "bash" || item.isCommand) {
            val line = detail.split(Regex("\\s*(&&|;|\\|\\|)\\s*")).firstOrNull { it.substringBefore(' ') !in setOf("cd", "export", "set", "source") } ?: detail
            val p = LiveStatus.program(line)
            val a = args(line.substring(line.indexOf(p).coerceAtLeast(0)))
            return when {
                TESTS.containsMatchIn(detail.lowercase()) -> row(Kind.RAN_TESTS, null)
                p == "find" -> row(Kind.BROWSED_DIR, a.firstOrNull()?.let(::base))
                p in LISTERS -> row(Kind.BROWSED_DIR, a.lastOrNull()?.let(::base))
                p in READERS -> row(Kind.READ_FILE, a.lastOrNull()?.let(::base))
                p in SEARCHERS -> row(Kind.SEARCHED_PROJECT, quoted(a.firstOrNull()))
                p == "git" -> row(if (a.firstOrNull() == "commit") Kind.COMMITTED else Kind.LOOKED_CHANGES, null)
                p == "curl" || p == "wget" -> row(Kind.FETCHED, host(detail))
                else -> row(Kind.RAN_COMMAND, null)
            }
        }
        return when {
            tool == "read" || tool in AGY_READ -> row(Kind.READ_FILE, base(detail))
            tool == "list files" || tool in AGY_LIST -> row(Kind.BROWSED_DIR, base(detail))
            tool in AGY_EDIT -> row(Kind.EDITED_FILE, base(detail))
            tool == "search" || tool == "grep" || tool == "glob" || tool in AGY_SEARCH -> row(Kind.SEARCHED_PROJECT, quoted(detail.takeIf { !it.contains('/') }))
            tool in setOf("write", "edit", "multiedit", "notebookedit") -> row(Kind.EDITED_FILE, base(detail))
            tool.contains("browser") || tool.contains("navigate") -> row(Kind.BROWSED_WEB, host(detail))
            tool.contains("url") || tool == "webfetch" -> row(Kind.FETCHED, host(detail))
            tool.contains("web") -> row(Kind.SEARCHED_WEB, quoted(detail))
            else -> row(Kind.RAN_COMMAND, null)
        }
    }

    /** The turn's rows: thinking and folded markers left out, consecutive rows of the same kind grouped. */
    fun rows(items: List<ActivityItem>): List<Row> {
        val out = mutableListOf<Row>()
        items.filter { it.kind != ActivityKind.EARLIER && it.kind != ActivityKind.STOPPED && it.kind != ActivityKind.THINK }.map(::of).forEach { r ->
            val last = out.lastOrNull()
            if (last != null && last.kind == r.kind && !last.failed && !r.failed && !isChip(r.kind) && r.kind != Kind.USED_TOOL) {
                val sameArg = last.arg == r.arg
                out[out.lastIndex] = Row(r.kind, if (sameArg) r.arg else null, if (sameArg && r.arg != null) last.count else last.count + 1, last.details + r.details, lines = if (sameArg) r.lines else null)
            } else out += r
        }
        return out
    }

    @Composable fun text(row: Row): String {
        val n = row.count
        val a = row.arg
        return when (row.kind) {
            Kind.BROWSED_DIR -> if (n > 1) pluralStringResource(R.plurals.v022_step_dirs, n, n) else if (a != null) stringResource(R.string.v022_step_dir, a) else stringResource(R.string.v022_step_project)
            Kind.READ_FILE -> if (n > 1) pluralStringResource(R.plurals.v022_step_files_read, n, n) else if (a != null) stringResource(R.string.v022_step_read, a) else pluralStringResource(R.plurals.v022_step_files_read, 1, 1)
            Kind.SEARCHED_PROJECT -> if (n > 1 || a == null) pluralStringResource(R.plurals.v022_step_searches, n, n) else stringResource(R.string.v022_step_search_project, a)
            Kind.SEARCHED_WEB -> if (n > 1 || a == null) pluralStringResource(R.plurals.v022_step_web_searches, n, n) else stringResource(R.string.v022_step_search_web, a)
            Kind.RAN_TESTS -> stringResource(R.string.v022_step_tests)
            Kind.EDITED_FILE -> if (n > 1) pluralStringResource(R.plurals.v022_step_files_edited, n, n) else if (a != null) stringResource(R.string.v022_step_edited, a) else pluralStringResource(R.plurals.v022_step_files_edited, 1, 1)
            Kind.LOOKED_CHANGES -> stringResource(R.string.v022_step_changes)
            Kind.COMMITTED -> stringResource(R.string.v022_step_commit)
            Kind.FETCHED -> if (n > 1 || a == null) pluralStringResource(R.plurals.v022_step_pages, n, n) else stringResource(R.string.v022_step_fetched, a)
            Kind.BROWSED_WEB -> if (a != null && n == 1) stringResource(R.string.v022_step_browsed, a) else stringResource(R.string.v022_step_browsed_web)
            Kind.RAN_COMMAND -> pluralStringResource(R.plurals.v022_step_commands, n, n)
            Kind.THOUGHT -> stringResource(R.string.v022_step_thought)
            Kind.USED_TOOL -> if (a != null) a else pluralStringResource(R.plurals.v022_step_commands, n, n)
            Kind.SUBAGENT -> if (a != null) stringResource(R.string.v022c_step_subagent, a) else stringResource(R.string.v022c_step_subagent_plain)
            Kind.MEMORY -> stringResource(R.string.v022c_step_memory)
        }.let { words ->
            // « verbe · objet → résultat » (ChatGPT / Grok): a single read says how much it read, in the app's numbers.
            val l = row.lines
            if (l != null && row.kind == Kind.READ_FILE && n == 1 && a != null) {
                val num = java.text.NumberFormat.getIntegerInstance(androidx.compose.ui.text.intl.Locale.current.platformLocale).format(l.toLong())
                com.jarves.mh.ui.design.joinParts(words, pluralStringResource(R.plurals.v022c_lines, l, num))
            } else words
        }
    }

    /** A failed step's reason, in plain words (the step cards' own sentences). */
    @Composable fun reason(row: Row): String? {
        val r = row.reason ?: return null
        return if (r == com.jarves.mh.ui.obsidian.ToolFailure.Reason.EXIT_CODE && row.exitCode != null) stringResource(r.res, row.exitCode) else stringResource(r.res)
    }

    fun icon(kind: Kind): ImageVector = when (kind) {
        Kind.USED_TOOL -> OutlawIcons.Plug
        Kind.SUBAGENT -> OutlawIcons.Bot
        Kind.MEMORY -> OutlawIcons.Brain
        Kind.BROWSED_DIR -> OutlawIcons.Folder
        Kind.READ_FILE, Kind.EDITED_FILE -> OutlawIcons.FileText
        Kind.SEARCHED_PROJECT, Kind.SEARCHED_WEB -> OutlawIcons.Search
        Kind.FETCHED, Kind.BROWSED_WEB -> OutlawIcons.Globe
        else -> OutlawIcons.Terminal
    }

    /** A raw detail for the detail view: the workspace's internal path replaced by the project-relative one. */
    fun cleanDetail(raw: String): String = raw.replace(Regex("/workspace/[^/\\s]+/?"), "").replace(Regex("\\S*\\.outlaw-harness\\S*"), "…")
}

const val V022_LIVE_LINE_TAG = "v022_live_line"
const val V022_STEPS_SHEET_TAG = "v022_steps_sheet"
const val V022_STEP_ROW_TAG = "v022_step_row"

/**
 * Grok Bot's live view: under the last message, the agent's small shape (gently breathing, still under reduce-motion) and
 * ONE short phrase for the real step (« Lit des fichiers… »). No card, no timer, no command.
 */
@Composable
fun LiveStepLine(step: LiveStatus.Step, modifier: Modifier = Modifier, shape: @Composable (Modifier) -> Unit) {
    val reduced = com.jarves.mh.ui.motion.LocalReducedMotion.current
    val pulse = if (reduced) 1f else {
        val t = rememberInfiniteTransition(label = "live-shape")
        t.animateFloat(0.86f, 1f, com.jarves.mh.ui.motion.Beta2Motion.pulse(), label = "live-shape-scale").value
    }
    val words = stringResource(LiveStatus.label(step)).replaceFirstChar { it.uppercase() }
    Row(
        modifier.heightIn(min = 32.dp).padding(vertical = 4.dp).testTag(V022_LIVE_LINE_TAG).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(20.dp).scale(pulse), contentAlignment = Alignment.Center) { shape(Modifier.size(20.dp)) }
        Text(words, style = TextStyle(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium), color = LiveStatus.color(step), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * ChatGPT's trace after the turn: the plain-language step list in a sheet, with « Copier » for the whole list; a tap on
 * a row shows its command. Reads are faded and errors stand out with their reason and « Réessayer » (builder #3).
 */
@Composable
fun WorkStepsSheet(items: List<ActivityItem>, title: String, onRetry: (() -> Unit)? = null, onDismiss: () -> Unit) {
    val rows = remember(items) { StepSummary.rows(items) }
    com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = onDismiss) {
        StepsList(rows, title, onRetry)
    }
}

const val V022_STEPS_COPY_TAG = "v022_steps_copy"
const val V022_STEP_CHIP_TAG = "v022_step_chip"
const val V022_STEP_RETRY_TAG = "v022_step_retry"

/** The sheet's body (also drawn alone in goldens). */
@Composable
fun StepsList(rows: List<StepSummary.Row>, title: String, onRetry: (() -> Unit)? = null) {
    val c = OutlawTheme.colors
    val clipboard = LocalClipboardManager.current
    val sep = com.jarves.mh.ui.design.joinSeparator()
    val texts = rows.map { r -> StepSummary.text(r) + (r.sub?.let { sep + it } ?: "") + (StepSummary.reason(r)?.let { " — $it" } ?: "") }
    val lastFailed = rows.indexOfLast { it.failed }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp).testTag(V022_STEPS_SHEET_TAG)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold), color = c.textPrimary, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
            TextButton(onClick = { clipboard.setText(AnnotatedString(texts.joinToString("\n") { "• $it" })) }, modifier = Modifier.heightIn(min = 48.dp).testTag(V022_STEPS_COPY_TAG)) {
                Icon(OutlawIcons.Copy, null, tint = c.accentText, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.v022_copy), color = c.accentText, modifier = Modifier.padding(start = 6.dp))
            }
        }
        rows.forEachIndexed { i, r -> StepRow(r, key = "$i", onRetry = if (i == lastFailed) onRetry else null) }
    }
}

@Composable
fun StepRow(row: StepSummary.Row, key: String, startOpen: Boolean = false, onRetry: (() -> Unit)? = null) {
    val c = OutlawTheme.colors
    var open by rememberSaveable(key) { mutableStateOf(startOpen) }
    val hasDetail = row.details.isNotEmpty() || !row.output.isNullOrBlank()
    if (StepSummary.isChip(row.kind)) {
        // Claude / ChatGPT: a sub-agent or a memory write is one small rounded chip, one line.
        Row(Modifier.heightIn(min = 48.dp).testTag(V022_STEP_CHIP_TAG), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(c.surfaceRaised).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(StepSummary.icon(row.kind), null, tint = c.textSecondary, modifier = Modifier.size(14.dp))
                Text(StepSummary.text(row), style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp), color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        return
    }
    val quiet = StepSummary.isQuiet(row)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .clickable(enabled = hasDetail) { open = !open }.testTag(V022_STEP_ROW_TAG).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(if (row.failed) OutlawIcons.AlertTriangle else StepSummary.icon(row.kind), null, tint = if (row.failed) c.danger else c.textSecondary, modifier = Modifier.size(18.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    StepSummary.text(row), style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = if (row.failed) FontWeight.Medium else FontWeight.Normal),
                    color = if (quiet) c.textSecondary else c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (row.sub != null && !row.failed) Text(row.sub, style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp), color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                StepSummary.reason(row)?.let { Text(it, style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp), color = c.danger, modifier = Modifier.padding(top = 2.dp)) }
            }
            // ChatGPT's results: a finished step that changed something ends with a small ✓.
            if (!row.failed && !quiet && row.kind != StepSummary.Kind.THOUGHT) Icon(OutlawIcons.Check, null, tint = c.accentText, modifier = Modifier.size(14.dp))
        }
        if (row.failed && onRetry != null) {
            TextButton(onClick = onRetry, modifier = Modifier.padding(start = 30.dp).heightIn(min = 48.dp).testTag(V022_STEP_RETRY_TAG)) {
                Icon(OutlawIcons.RefreshCw, null, tint = c.accentText, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.action_retry), color = c.accentText, modifier = Modifier.padding(start = 6.dp))
            }
        }
        if (open && hasDetail) {
            val clipboard = LocalClipboardManager.current
            val raw = (row.details + listOfNotNull(row.output?.takeIf { row.failed })).joinToString("\n") { StepSummary.cleanDetail(it) }.take(2000)
            Column(Modifier.fillMaxWidth().padding(start = 34.dp, bottom = 8.dp).clip(RoundedCornerShape(12.dp)).background(c.surfaceRaised).padding(12.dp)) {
                Text(raw, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp, textDirection = androidx.compose.ui.text.style.TextDirection.Ltr), color = c.textSecondary, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { clipboard.setText(AnnotatedString(raw)) }, modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.v022_copy), color = c.accentText)
                }
            }
        }
    }
}
