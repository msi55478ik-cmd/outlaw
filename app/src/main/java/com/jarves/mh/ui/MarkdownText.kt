package com.jarves.mh.ui

import com.jarves.mh.ui.design.OutlawIcons
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.CompositionLocalProvider
import com.jarves.mh.ui.design.rightFadeCue
import com.jarves.mh.ui.design.edgeFadeCue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import com.jarves.mh.ui.design.CodeTextStyle
import com.jarves.mh.ui.design.JetBrainsMono
import com.jarves.mh.ui.design.ChatDensity
import com.jarves.mh.ui.design.chatBodyStyle
import com.jarves.mh.ui.design.chatHeadingStyle
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.design.Radius
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Image as ImageGlyph
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import androidx.compose.foundation.gestures.transformable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.text.SpanStyle
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Renders chat Markdown. Built for streaming on a slow phone (critique M4): the parser keeps every
 * finished block (same instance, so its composable is skipped) and only re-parses the open tail;
 * finished code blocks come from a process-wide highlight cache and the code block still being
 * streamed is highlighted incrementally, line by line. A finished message renders exactly as a
 * one-shot parse would.
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    onRunCode: ((String) -> Unit)? = null,
    /** The reply is still being written: an outlaw-vecu fence not closed yet is hidden until it closes (F7 critic R3 N-R3-2). */
    stillStreaming: Boolean = false,
) {
    val parser = remember { IncrementalMarkdownParser() }
    val streaming = remember { StreamingCodeHighlighter() }
    val blocks = remember(markdown) { parser.parse(markdown) }
    val dark = OutlawTheme.colors.isDark
    // v22-dupimg (critic R1 M2): the chat's media plan names inline images already drawn in the turn by their ordinal
    // among the text's images; the text is drawn as written, those images are skipped.
    val skipImages = LocalMarkdownSkipImages.current
    val firstImage = remember(blocks) { var n = 0; blocks.map { b -> n.also { if (b is MarkdownBlock.Images) n += b.images.size } } }
    // Design loop r9: every image of the answer, so the viewer counts « 2 sur 3 » across image lines.
    val allImages = remember(blocks) { blocks.sumOf { b -> if (b is MarkdownBlock.Images) b.images.size else 0 } }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(ChatDensity.blockGap)) {
        blocks.forEachIndexed { index, block ->
            when (block) {
                is MarkdownBlock.Header -> ContentDirection(block.text) { HeaderBlock(block) }
                // OBSIDIAN media bridge: a finished ```mermaid block is drawn as a diagram (source one tap away).
                is MarkdownBlock.CodeBlock -> if (block.closed && block.language.trim().lowercase() == "mermaid") {
                    com.jarves.mh.ui.obsidian.MermaidCard(block.code)
                } else if ((block.closed || stillStreaming) && block.language.trim().lowercase().let { it == com.jarves.mh.outlaw.brain.VecuDetector.LANG || it == com.jarves.mh.outlaw.brain.LessonDetector.LANG || it == com.jarves.mh.harness.SmartTitles.LANG }) {
                    // v25: the outlaw-lecon note (its lesson) is hidden the same way.
                    // F7 critic S1 + R2 N-R2-4: the agent's outlaw-vecu note is for its Vécu, never shown as raw JSON, not even while it streams.
                    // R3 N-R3-2: a fence the agent never closed runs to the end of the reply; once the reply is finished it shows as code
                    // again, so nothing written after it is lost.
                } else if (block.closed && block.language.trim().lowercase() == com.jarves.mh.outlaw.agents.AgentActions.LANG &&
                    com.jarves.mh.outlaw.agents.AgentActions.parseBlock(block.code) != null
                ) {
                    // 2.0 Agents: an agent's proposed action is a card (Envoyer / Pas maintenant), never raw JSON.
                    val action = remember(block) { com.jarves.mh.outlaw.agents.AgentActions.parseBlock(block.code) }
                    val scope = "${com.jarves.mh.ui.f5.LocalCardMessageId.current.orEmpty()}#$index"
                    // 0.2.0 Éclore EC3: an agent proposing another agent — the creation card, created only on « Créer ».
                    if (action != null && action.kind == com.jarves.mh.outlaw.agents.Hatch.KIND) com.jarves.mh.ui.myagents.HatchActionCard(action, scope)
                    // 0.2.0 E2/L1: a purchase (test mode) — the exact amount on « Payer », paid only on that tap.
                    else if (action != null && action.kind == com.jarves.mh.ui.myagents.PAY_KIND && com.jarves.mh.ui.myagents.payRequestOf(action, "") != null) com.jarves.mh.ui.myagents.PayActionCard(action, scope)
                    else if (action != null) com.jarves.mh.ui.myagents.AgentActionCard(action, cardScope = scope)
                } else if (block.closed && block.language.trim().lowercase() == com.jarves.mh.outlaw.connect.AgentConnectBrief.CONNECT_LANG &&
                    com.jarves.mh.outlaw.connect.AgentConnectBrief.parseBlocks(block.code).isNotEmpty()
                ) {
                    // 2.0.0-beta2 (lane v2h): an agent asks for a connection with an « Associer » card, never for a key in chat.
                    // 0.2.0 V1: one card can list several connectors.
                    val reqs = remember(block) { com.jarves.mh.outlaw.connect.AgentConnectBrief.parseBlocks(block.code) }
                    if (reqs.size > 1) com.jarves.mh.ui.connect.ConnectorsNeededCard(reqs)
                    else reqs.firstOrNull()?.let { req ->
                        val id = req.id
                        if (id != null) com.jarves.mh.ui.connect.ConnectorAssociateCard(id, req.why, access = req.access) else com.jarves.mh.ui.connect.CustomAssociateCard(req.domain, req.why)
                    }
                } else if (block.language.trim().lowercase() == com.jarves.mh.outlaw.agents.AgentReactions.LANG && (!block.closed || com.jarves.mh.outlaw.agents.AgentReactions.valid(block.code.trim()))) {
                    // 0.2.0 audit A3: an agent's reaction is drawn on the person's bubble, never as text here.
                } else if (block.closed && block.language.trim().lowercase() == com.jarves.mh.outlaw.agents.AgentActions.MEMORY_LANG && block.code.isNotBlank()) {
                    com.jarves.mh.ui.myagents.AgentMemoryNote(block.code.trim())
                } else if (block.language.trim().lowercase() in com.jarves.mh.outlaw.genui.OpenUi.LANGS && (block.closed || stillStreaming)) {
                    // 0.2.6 item 2: an OpenUI dashboard (charts, table, filters) drawn while the model writes it, then kept.
                    com.jarves.mh.ui.genui.OpenUiCard(block.code, streaming = !block.closed)
                } else if (com.jarves.mh.outlaw.smartui.SmartUi.isUiLang(block.language) &&
                    ((!block.closed && stillStreaming) || (block.closed && com.jarves.mh.outlaw.smartui.SmartUi.parseCached(block.code) != null))
                ) {
                    // B4.4 D « Interface intelligente »: an agent's UI block drawn natively; while it streams, a short line.
                    // An invalid one (or a fence never closed) falls through to the code box below, like any other block.
                    if (!block.closed) {
                        Text(stringResource(R.string.b44_ui_building), style = com.jarves.mh.ui.theme.OutlawType.bodySmall, color = OutlawTheme.colors.textSecondary)
                    } else {
                        val ui = com.jarves.mh.outlaw.smartui.SmartUi.parseCached(block.code)
                        if (ui != null) com.jarves.mh.ui.smartui.SmartUiBlock(ui, scope = com.jarves.mh.ui.f5.LocalCardMessageId.current?.let { "$it#$index" })
                    }
                } else if (block.closed && com.jarves.mh.ui.myagents.isAgentCardBlock(block.language, block.code)) {
                    // 2.0.0-beta2 agents B: question (A/B/C/D), delegation, task, payment, metrics and booking cards.
                    com.jarves.mh.ui.myagents.AgentCardBlock(block.language, block.code)
                } else if (block.closed && com.jarves.mh.ui.v021.V021Fences.handles(block.language, block.code)) {
                    // 0.2.1: Antigravity-style cards in the thread (plugin, automation, chart, task list, plan…), per lane.
                    com.jarves.mh.ui.v021.V021Fences.Render(block.language, block.code, com.jarves.mh.ui.f5.LocalCardMessageId.current?.let { "$it#$index" })
                } else {
                    // 0.2.0 (carried): in an agent's or a group's chat a code block is an anthracite card in both themes,
                    // so it is highlighted with the dark palette; the code chat keeps its cream box.
                    val anthracite = CodeCard.applies(com.jarves.mh.ui.myagents.LocalChatAgent.current != null, com.jarves.mh.ui.myagents.LocalChatGroup.current != null)
                    val codeDark = dark || anthracite
                    val highlighted = remember(block, codeDark) {
                        if (block.closed) {
                            CodeHighlightCache.get(block.code, block.language, codeDark)
                        } else {
                            streaming.highlight(block.code, block.language, codeDark)
                        }
                    }
                    CodeSnippetBlock(block, highlighted, onRunCode, anthracite)
                }
                is MarkdownBlock.BulletItem -> ContentDirection(block.text) { BulletBlock(block, color) }
                is MarkdownBlock.NumberedItem -> ContentDirection(block.text) { NumberedBlock(block, color) }
                is MarkdownBlock.BlockQuote -> ContentDirection(block.text) { QuoteBlock(block) }
                is MarkdownBlock.HorizontalRule -> HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    modifier = Modifier.padding(vertical = 4.dp),
                )
                is MarkdownBlock.Paragraph -> ContentDirection(block.text) { ParagraphBlock(block, color) }
                is MarkdownBlock.Table -> ContentDirection(block.header.joinToString(" ")) { TableBlock(block, color) }
                is MarkdownBlock.Images -> ImagesBlock(block, firstImage[index], skipImages, allImages)
            }
        }
    }
}

/**
 * Minor 1 (Arabic): a block's direction follows its own first strong character, so a French or
 * English paragraph or list item in the Arabic UI is laid out LTR (bullet on the left, punctuation
 * in place) and an Arabic one in a French UI RTL. Text with no strong character keeps the UI's.
 */
internal fun firstStrongDirection(text: String): LayoutDirection? {
    for (ch in text) {
        when (Character.getDirectionality(ch)) {
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return LayoutDirection.Ltr
            Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return LayoutDirection.Rtl
            else -> Unit
        }
    }
    return null
}

@Composable
private fun ContentDirection(text: String, content: @Composable () -> Unit) {
    val ui = LocalLayoutDirection.current
    val direction = remember(text) { firstStrongDirection(text) } ?: ui
    if (direction == ui) content() else CompositionLocalProvider(LocalLayoutDirection provides direction, content = content)
}

@Composable
private fun ParagraphBlock(block: MarkdownBlock.Paragraph, color: Color) {
    // 0.2.5: a paragraph that is one display formula ($$…$$ or \[…\]) is its own centred block.
    val display = remember(block.text) {
        com.jarves.mh.ui.math.MathSpans.split(block.text.trim()).singleOrNull() as? com.jarves.mh.ui.math.MathSpans.Math
    }
    // 0.2.5.1: in « mode sûr » no formula is drawn (the text stays as written).
    if (display != null && display.display && !com.jarves.mh.boot.BootGuard.safeMode) {
        com.jarves.mh.ui.math.MathBlock(display.tex, color)
        return
    }
    val text = formatInlineMarkdown(block.text)
    Text(
        text = text,
        style = chatBodyStyle(),
        color = color,
        inlineContent = com.jarves.mh.ui.math.mathInlineContent(text, color, chatBodyStyle().fontSize),
        // Full width so an LTR paragraph in the Arabic UI starts on the left, not wrapped on the right.
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * UX-A: widest a column may grow before its cells wrap. DRFIX MUST 5: 360 dp (a whole phone width; the table scrolls
 * sideways), so a typical note stays on one line: at 220 dp the off-screen « Remarque » column wrapped and doubled the
 * height of the rows whose visible cells were short, leaving dead space under them.
 */
internal val TABLE_MAX_COLUMN = 360.dp

/**
 * DRFIX4 (MUST 5 at 150 % text): the column cap grows with the user's text size, so a cell that fits on one line at
 * 100 % still fits on one line at 150 % (at a fixed 360 dp the off-screen « Remarque » cell wrapped again and doubled
 * the visible rows' height).
 */
internal fun tableMaxColumnPx(density: Density): Int = with(density) { (TABLE_MAX_COLUMN * fontScale).roundToPx() }

/**
 * 0.2.2 A3-7 (Guest's audit: « Hors ligne » cut at the right edge while « Moteur » and « Prix / mois » had room):
 * the columns share the width the bubble actually has, the way ChatGPT and Claude lay out a table on a phone.
 * Each column wants its widest cell ([max]) and needs at least its longest word ([min]).
 * - Everything fits: every column at its natural width (a narrow table hugs its content).
 * - Too wide, but the longest words fit: each column keeps its longest word and the spare width goes to the
 *   columns in proportion to how much more they want, so the table fills exactly [avail] and long cells wrap.
 * - Even the longest words do not fit: natural widths, and the table scrolls sideways behind its edge fade.
 */
internal fun fitTableColumns(min: IntArray, max: IntArray, avail: Int): IntArray {
    val natural = IntArray(max.size) { maxOf(max[it], min[it]) }
    if (avail <= 0 || natural.sum() <= avail) return natural
    val minSum = min.sum()
    if (minSum >= avail) return natural
    val spare = avail - minSum
    val wants = IntArray(max.size) { natural[it] - min[it] }
    val wantSum = wants.sum().coerceAtLeast(1)
    val out = IntArray(max.size) { min[it] + (spare.toLong() * wants[it] / wantSum).toInt() }
    // Rounding leftovers go to the last column that still wants width, so the sum is exactly [avail].
    var rest = avail - out.sum()
    for (k in out.indices.reversed()) { if (rest <= 0) break; val add = minOf(rest, natural[k] - out[k]); if (add > 0) { out[k] += add; rest -= add } }
    return out
}

/** DRFIX MUST 5: the table's fixed rounded container (test hook). */
internal const val TABLE_CONTAINER_TAG = "markdown_table_container"


/**
 * UX-A: a Markdown table as a real grid. Each column is as wide as its widest cell (up to
 * [TABLE_MAX_COLUMN], then cells wrap), each row as tall as its tallest cell, header in semibold on
 * the overlay tint, thin neutral rules (no accent colour). Wider than the bubble: it scrolls sideways.
 */
@Composable
private fun TableBlock(table: MarkdownBlock.Table, color: Color) {
    val colors = OutlawTheme.colors
    val body = chatBodyStyle()
    val cellPad = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
    val columns = table.header.size
    val cells = ArrayList<@Composable () -> Unit>((table.rows.size + 1) * columns)
    fun align(k: Int) = when (table.alignments.getOrElse(k) { TableAlign.START }) {
        TableAlign.START -> TextAlign.Start
        TableAlign.CENTER -> TextAlign.Center
        TableAlign.END -> TextAlign.End
    }
    table.header.forEachIndexed { k, h ->
        cells.add {
            Box(Modifier.background(colors.surfaceRaised).then(cellPad)) {
                Text(formatInlineMarkdown(h), style = body.copy(fontWeight = FontWeight.SemiBold, textAlign = align(k)), color = colors.textPrimary, modifier = Modifier.fillMaxWidth())
            }
        }
    }
    table.rows.forEach { row ->
        row.forEachIndexed { k, c ->
            cells.add { Box(cellPad) { Text(formatInlineMarkdown(c), style = body.copy(textAlign = align(k)), color = color, modifier = Modifier.fillMaxWidth()) } }
        }
    }
    val scroll = rememberScrollState()
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var full by remember { mutableStateOf(false) }
    val openLabel = stringResource(R.string.v020_table_full)
    // DRFIX MUST 5: the rounded border is the fixed container, inside the 16 dp content inset; the grid scrolls inside
    // it (clipped to its corners), so the table never runs to the screen edge. It hugs a narrow table.
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
    // The grid's room inside the 1 dp border on each side.
    val fitPx = with(LocalDensity.current) { (maxWidth - 2.dp).roundToPx() }
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .wrapContentWidth(Alignment.Start)
                .clip(Radius.shapeS)
                .border(BorderStroke(1.dp, colors.border), Radius.shapeS)
                // 0.2.0 P2: a tap opens the table full screen, with two-finger zoom.
                .clickable(onClickLabel = openLabel, role = Role.Button) { full = true }
                .testTag(TABLE_CONTAINER_TAG),
        ) {
            Box(
                Modifier
                    // A cut-off table reads as « more this way »: a fade on each edge that still has columns behind it
                    // (end edge first, the start edge once scrolled; mirrored in RTL). It stops at 85 % so the last
                    // visible cell still reads (legibility ≥ 2.3:1 at 150 % font).
                    .edgeFadeCue(scroll, colors.background, maxAlpha = 0.85f)
                    .horizontalScroll(scroll)
                    .semantics { contentDescription = "table" },
            ) {
                MarkdownTableGrid(columns = columns, rows = table.rows.size + 1, ruleColor = colors.border, cells = cells, fitWidthPx = fitPx)
            }
        }
        // 0.2.0 P1: « Copier le tableau » puts it on the clipboard as Markdown (pastes as a table anywhere).
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            androidx.compose.material3.TextButton(
                onClick = { clipboard.setText(AnnotatedString(CopyText.tableMarkdown(table))) },
                modifier = Modifier.heightIn(min = 40.dp).testTag(TABLE_COPY_TAG),
            ) {
                Icon(OutlawIcons.Copy, null, Modifier.size(14.dp), tint = colors.textSecondary)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.v020_table_copy), style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
            }
        }
    }
    }
    if (full) TableFullScreen(onDismiss = { full = false }) {
        MarkdownTableGrid(columns = columns, rows = table.rows.size + 1, ruleColor = colors.border, cells = cells)
    }
}

const val TABLE_COPY_TAG = "v020-table-copy"
const val TABLE_FULLSCREEN_TAG = "v020-table-full"

/** 0.2.0 P2: the table alone on the screen; two fingers zoom (1× to 4×) and move it, ✕ closes. */
@Composable
private fun TableFullScreen(onDismiss: () -> Unit, grid: @Composable () -> Unit) {
    val colors = OutlawTheme.colors
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val zoom = androidx.compose.foundation.gestures.rememberTransformableState { z, pan, _ ->
        scale = (scale * z).coerceIn(1f, 4f)
        offset = if (scale == 1f) androidx.compose.ui.geometry.Offset.Zero else offset + pan
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(colors.background).testTag(TABLE_FULLSCREEN_TAG)) {
            Box(
                Modifier.fillMaxSize().padding(top = 56.dp).transformable(zoom).horizontalScroll(rememberScrollState()).verticalScroll(rememberScrollState())
                    .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f) }
                    .padding(16.dp),
            ) { grid() }
            androidx.compose.material3.IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                Icon(OutlawIcons.Close, stringResource(R.string.v020_table_close), tint = colors.textPrimary)
            }
        }
    }
}

/** 0.2.0 P1: what « Copier » puts on the clipboard — the answer's Markdown (titles, lists, links) without hidden cards. */
object CopyText {
    private val HIDDEN_FENCE = Regex("""(?ms)^[ \t]*```outlaw-[\w-]*[^\n]*\n.*?^[ \t]*```[ \t]*\n?""")

    fun forClipboard(markdown: String): String =
        markdown.replace(HIDDEN_FENCE, "").replace(Regex("\n{3,}"), "\n\n").trim()

    internal fun tableMarkdown(t: MarkdownBlock.Table): String = buildString {
        fun row(cells: List<String>) = cells.joinToString(" | ", "| ", " |") { it.replace("|", "\\|") }
        appendLine(row(t.header))
        appendLine(t.header.indices.joinToString(" | ", "| ", " |") { k ->
            when (t.alignments.getOrElse(k) { TableAlign.START }) { TableAlign.START -> "---"; TableAlign.CENTER -> ":---:"; TableAlign.END -> "---:" }
        })
        t.rows.forEach { appendLine(row(it)) }
    }.trimEnd()
}

/** Column edges and row edges of the last layout, read by the rule drawing of the same frame. */
private class TableGridLines {
    var xs: IntArray = IntArray(0)
    var ys: IntArray = IntArray(0)
}

@Composable
private fun MarkdownTableGrid(columns: Int, rows: Int, ruleColor: Color, cells: List<@Composable () -> Unit>, fitWidthPx: Int = 0) {
    val density = LocalDensity.current
    val maxCol = tableMaxColumnPx(density)
    val rule = with(density) { 1.dp.roundToPx().coerceAtLeast(1) }
    val lines = remember { TableGridLines() }
    Layout(
        content = { cells.forEach { it() } },
        modifier = Modifier.drawBehind {
            val stroke = rule.toFloat()
            lines.xs.forEach { x -> drawRect(ruleColor, topLeft = Offset(x.toFloat(), 0f), size = Size(stroke, size.height)) }
            lines.ys.forEach { y -> drawRect(ruleColor, topLeft = Offset(0f, y.toFloat()), size = Size(size.width, stroke)) }
        },
    ) { measurables, _ ->
        val wants = IntArray(columns)
        val needs = IntArray(columns)
        measurables.forEachIndexed { i, m ->
            val k = i % columns
            wants[k] = maxOf(wants[k], minOf(m.maxIntrinsicWidth(Int.MAX_VALUE), maxCol))
            needs[k] = maxOf(needs[k], minOf(m.minIntrinsicWidth(Int.MAX_VALUE), maxCol))
        }
        // 0.2.2 A3-7: in the thread the columns share the bubble's width; full screen keeps natural widths.
        val widths = if (fitWidthPx > 0) fitTableColumns(needs, wants, fitWidthPx - rule * (columns - 1)) else wants
        // Each row as tall as its tallest cell, and every cell of the row measured at that height, so a header cell's
        // tint (or any cell background) fills the whole row when a neighbour wraps onto two lines.
        val heights = IntArray(rows) { r -> (0 until columns).maxOf { k -> measurables[r * columns + k].maxIntrinsicHeight(widths[k]) } }
        val placeables = measurables.mapIndexed { i, m ->
            val w = widths[i % columns]
            val h = heights[i / columns]
            m.measure(Constraints(minWidth = w, maxWidth = w, minHeight = h))
        }
        for (r in 0 until rows) heights[r] = (0 until columns).maxOf { k -> placeables[r * columns + k].height }
        val xs = IntArray(maxOf(0, columns - 1))
        val ys = IntArray(maxOf(0, rows - 1))
        var acc = 0
        for (k in 0 until columns - 1) { acc += widths[k]; xs[k] = acc; acc += rule }
        acc = 0
        for (r in 0 until rows - 1) { acc += heights[r]; ys[r] = acc; acc += rule }
        lines.xs = xs
        lines.ys = ys
        val width = widths.sum() + rule * (columns - 1)
        val height = heights.sum() + rule * (rows - 1)
        layout(width, height) {
            var y = 0
            for (r in 0 until rows) {
                var x = 0
                for (k in 0 until columns) {
                    // place (not placeRelative): the column edges in [lines] are left-to-right.
                    placeables[r * columns + k].place(x, y)
                    x += widths[k] + rule
                }
                y += heights[r] + rule
            }
        }
    }
}

@Composable
private fun HeaderBlock(header: MarkdownBlock.Header) {
    // 0.1.1 (WhatsApp density): a heading is semibold and at most 2 sp above the body.
    val style = chatHeadingStyle(header.level)
    Text(
        text = formatInlineMarkdown(header.text),
        style = style,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
    )
}

@Composable
private fun BulletBlock(item: MarkdownBlock.BulletItem, color: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ChatDensity.listIndent * item.depth),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                // Centred on the first 20 sp line: (20 − 5) / 2.
                .padding(top = 7.5.dp, start = 2.dp, end = 8.dp)
                .size(5.dp)
                .background(OutlawTheme.colors.textSecondary, CircleShape),
        )
        val itemText = formatInlineMarkdown(item.text)
        Text(
            text = itemText,
            style = chatBodyStyle(),
            color = color,
            inlineContent = com.jarves.mh.ui.math.mathInlineContent(itemText, color, chatBodyStyle().fontSize),
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 2.2.0-beta2 (critic R3 N6, « 1. » vs « 2. » hung unevenly): the number sits in a fixed-width column, end-aligned in
 * tabular figures, as wide as a two-digit marker (« 00. »), so every item's text starts on the same edge up to 99.
 */
internal const val NUMBER_MARKER_TEMPLATE = "00."
internal const val NUMBER_MARKER_TAG = "markdown_number_marker"

@Composable
private fun NumberedBlock(item: MarkdownBlock.NumberedItem, color: Color) {
    val markerStyle = chatBodyStyle().copy(
        color = OutlawTheme.colors.textSecondary,
        fontFeatureSettings = "tnum",
        textAlign = TextAlign.End,
    )
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = LocalDensity.current
    val template = if (item.number.length > NUMBER_MARKER_TEMPLATE.length) "0".repeat(item.number.length - 1) + "." else NUMBER_MARKER_TEMPLATE
    val markerWidth = remember(markerStyle, template, density) {
        with(density) { measurer.measure(template, markerStyle).size.width.toDp() }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = item.number,
            style = markerStyle,
            maxLines = 1,
            modifier = Modifier.width(markerWidth).testTag(NUMBER_MARKER_TAG),
        )
        Spacer(Modifier.width(8.dp))
        val itemText = formatInlineMarkdown(item.text)
        Text(
            text = itemText,
            style = chatBodyStyle(),
            color = color,
            inlineContent = com.jarves.mh.ui.math.mathInlineContent(itemText, color, chatBodyStyle().fontSize),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun QuoteBlock(quote: MarkdownBlock.BlockQuote) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Radius.shapeS)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(20.dp)
                .background(OutlawTheme.colors.border, Radius.shapeS),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = formatInlineMarkdown(quote.text),
            style = chatBodyStyle().copy(color = OutlawTheme.colors.textSecondary),
        )
    }
}

@Composable
private fun CodeSnippetBlock(
    block: MarkdownBlock.CodeBlock,
    highlighted: AnnotatedString,
    onRunCode: ((String) -> Unit)?,
    anthracite: Boolean = false,
) {
    @Suppress("DEPRECATION") // B0: LocalClipboard (suspend) migration is lane T/M work, not a mechanical bump
    val clipboard = LocalClipboardManager.current
    val view = LocalView.current
    var copied by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val theme = OutlawTheme.colors
    val fill = if (anthracite) CodeCard.FILL else theme.codeBackground
    val meta = if (anthracite) CodeCard.META else theme.textSecondary
    val ink = if (anthracite) CodeCard.INK else theme.textPrimary
    val rule = if (anthracite) CodeCard.RULE else theme.border
    val done = if (anthracite) CodeCard.DONE else theme.success
    val lines = remember(block.code) { block.code.count { it == '\n' } + 1 }
    var expanded by rememberSaveable(block.code) { mutableStateOf(lines <= CODE_COLLAPSED_LINES) }
    val scroll = rememberScrollState()
    val fadeColor = fill

    Surface(
        shape = if (anthracite) CodeCard.SHAPE else Radius.shapeS,
        color = fill,
        border = if (anthracite) null else BorderStroke(1.dp, theme.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = Space.s3),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Full language name ("TypeScript", not "ts"): proper nouns, never translated.
                Text(
                    text = codeLanguageName(block.language) ?: stringResource(R.string.ws_md_code_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = meta,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                val shellLanguage = block.language.lowercase() in SHELL_LANGUAGES
                if (onRunCode != null && shellLanguage) {
                    IconButton(onClick = { onRunCode(block.code.trim()) }) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = stringResource(R.string.ws_md_run_in_terminal),
                            tint = meta,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                // Labelled copy target, 48 dp tall (minor 3): an icon alone was a 16 dp guess.
                val copyLabel = stringResource(if (copied) R.string.chat_copied else R.string.chat_copy)
                val copyDescription = stringResource(if (copied) R.string.chat_copied else R.string.ws_md_copy_code)
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(Radius.shapeS)
                        .clickable(role = Role.Button, onClickLabel = copyDescription) {
                            clipboard.setText(AnnotatedString(block.code))
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            copied = true
                            scope.launch {
                                delay(1_800)
                                copied = false
                            }
                        }
                        .semantics(mergeDescendants = true) { contentDescription = copyDescription }
                        .padding(horizontal = Space.s3),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = if (copied) OutlawIcons.Check else OutlawIcons.Copy,
                        contentDescription = null,
                        tint = if (copied) done else meta,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = copyLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (copied) done else meta,
                        maxLines = 1,
                    )
                }
            }
            HorizontalDivider(color = rule)
            // Code is always left-to-right, even in an Arabic UI (minor 1).
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        // Right-edge fade while more code hides to the right (minor 3). Drawn in
                        // the viewport, before the scroll modifier, so it stays at the edge.
                        .rightFadeCue(scroll, fadeColor, CODE_FADE_WIDTH)
                        .horizontalScroll(scroll)
                        .padding(horizontal = Space.s3, vertical = Space.s3),
                ) {
                    Text(
                        text = highlighted,
                        style = CodeTextStyle.copy(textDirection = TextDirection.Ltr, fontSize = ChatDensity.code, lineHeight = ChatDensity.codeLine),
                        color = ink,
                        softWrap = false,
                        maxLines = if (expanded) Int.MAX_VALUE else CODE_COLLAPSED_LINES,
                    )
                }
            }
            if (lines > CODE_COLLAPSED_LINES) {
                HorizontalDivider(color = rule)
                Text(
                    text = if (expanded) stringResource(R.string.chat_code_show_less) else pluralStringResource(R.plurals.chat_code_show_all, lines, lines),
                    style = MaterialTheme.typography.labelLarge,
                    color = meta,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                        .padding(horizontal = Space.s3, vertical = Space.s3),
                )
            }
        }
    }
}

/**
 * 0.2.0 (carried, agent side only): a code block in an agent's or a group's chat is an anthracite card — #1E2024 in both
 * themes, radius 16, no border, text #E8E8E8, meta #A1A1A6, the dark highlighter (every colour ≥ 4.5:1 on it,
 * CodeCard020Test). The code chat (projects) keeps its cream box.
 */
internal object CodeCard {
    val FILL = androidx.compose.ui.graphics.Color(0xFF1E2024)
    val INK = androidx.compose.ui.graphics.Color(0xFFE8E8E8)
    val META = androidx.compose.ui.graphics.Color(0xFFA1A1A6)
    val RULE = androidx.compose.ui.graphics.Color(0xFF2E3036)
    // 0.2.5: « done » is the success green (a state), not the retired emerald action tone.
    val DONE = androidx.compose.ui.graphics.Color(0xFF10B981)
    val SHAPE = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)

    fun applies(agentChat: Boolean, groupChat: Boolean): Boolean = agentChat || groupChat
}

private const val CODE_COLLAPSED_LINES = 24
private val CODE_FADE_WIDTH = 32.dp
private val SHELL_LANGUAGES = setOf("", "bash", "sh", "shell", "zsh", "console", "terminal")

private val LANGUAGE_NAMES = mapOf(
    "kotlin" to "Kotlin", "kt" to "Kotlin", "kts" to "Kotlin",
    "java" to "Java",
    "js" to "JavaScript", "javascript" to "JavaScript", "mjs" to "JavaScript", "cjs" to "JavaScript", "jsx" to "JSX",
    "ts" to "TypeScript", "typescript" to "TypeScript", "tsx" to "TSX",
    "py" to "Python", "python" to "Python", "python3" to "Python",
    "bash" to "Bash", "sh" to "Shell", "shell" to "Shell", "zsh" to "Zsh", "console" to "Terminal", "terminal" to "Terminal",
    "ps1" to "PowerShell", "powershell" to "PowerShell",
    "json" to "JSON", "jsonc" to "JSON", "yaml" to "YAML", "yml" to "YAML", "toml" to "TOML", "xml" to "XML",
    "html" to "HTML", "svg" to "SVG", "css" to "CSS", "scss" to "SCSS", "vue" to "Vue",
    "c" to "C", "h" to "C", "cpp" to "C++", "c++" to "C++", "cs" to "C#", "csharp" to "C#",
    "go" to "Go", "rust" to "Rust", "rs" to "Rust", "swift" to "Swift", "dart" to "Dart", "php" to "PHP",
    "rb" to "Ruby", "ruby" to "Ruby", "scala" to "Scala", "groovy" to "Groovy", "gradle" to "Gradle",
    "sql" to "SQL", "md" to "Markdown", "markdown" to "Markdown", "diff" to "Diff", "patch" to "Diff",
    "dockerfile" to "Dockerfile", "makefile" to "Makefile", "ini" to "INI", "properties" to "Properties",
    "r" to "R", "lua" to "Lua", "text" to "Text", "txt" to "Text", "plaintext" to "Text",
)

/** Display name of a fence's language tag; null when the fence has none. */
internal fun codeLanguageName(tag: String): String? {
    val key = tag.trim()
    if (key.isEmpty()) return null
    return LANGUAGE_NAMES[key.lowercase()] ?: key.replaceFirstChar { it.uppercaseChar() }
}

@Composable
private fun formatInlineMarkdown(text: String): AnnotatedString {
    val codeBg = OutlawTheme.colors.codeBackground
    val codeColor = OutlawTheme.colors.textPrimary
    val primaryColor = MaterialTheme.colorScheme.primary
    // In a right-to-left paragraph, inline code is wrapped in a left-to-right isolate (U+2066 ..
    // U+2069) so "--force" or "./gradlew" never come out mirrored (minor 1). LTR text is untouched.
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    val openFile = LocalOpenWorkspaceFile.current
    return remember(text, codeBg, codeColor, primaryColor, rtl, openFile) {
        buildInlineMarkdown(text, codeBg, codeColor, primaryColor, rtl, openFile)
    }
}

/** R11: opens a project file in Fichiers from a file link in an answer (null = file links are names only). */
internal val LocalOpenWorkspaceFile = androidx.compose.runtime.staticCompositionLocalOf<((String) -> Unit)?> { null }

/**
 * R11: the local file a link points at (`file:///workspace/p/a.png`, `/workspace/p/a.png`, `docs/a.md`), or null for
 * anything else (web addresses are [safeLinkUrl]'s; `javascript:`, `content:`… are nothing).
 */
internal fun localFileTarget(raw: String): String? {
    val t = raw.trim().removeSurrounding("<", ">")
    if (t.isEmpty() || t.any { it.isWhitespace() || it.code < 0x20 }) return null
    if (t.startsWith("file://", ignoreCase = true)) return t.substring(7).takeIf { it.startsWith("/") && it.length > 1 }
    if (Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(t)) return null
    return t.takeIf { it.substringAfterLast('/').isNotEmpty() && !it.startsWith("#") }
}

/** R11: [path] (a guest path under /workspace/<slug>/, or already project-relative) as a path inside the project. */
internal fun workspaceRelativePath(path: String, slug: String?): String? {
    val p = path.trim()
    if (!p.startsWith("/")) return p.trimStart('.', '/').takeIf { it.isNotEmpty() && ".." !in it.split('/') }
    val prefix = "/workspace/" + (slug ?: return null) + "/"
    return p.removePrefix(prefix).takeIf { p.startsWith(prefix) && it.isNotEmpty() && ".." !in it.split('/') }
}

/**
 * UxA A2: only web addresses become links — an answer can never make a tap open javascript:, intent:, file: or
 * content: targets. Returns the address to open, or null when [raw] is not a plain http(s) URL.
 */
internal fun safeLinkUrl(raw: String): String? {
    val url = raw.trim()
    if (url.isEmpty() || url.any { it.isWhitespace() || it.code < 0x20 }) return null
    val lower = url.lowercase()
    if (!lower.startsWith("https://") && !lower.startsWith("http://")) return null
    return if (url.length > lower.indexOf("://") + 3) url else null
}

/**
 * UxA A2: the length of a bare web address starting at [start] (« https://… » written as text), or 0. Trailing
 * sentence punctuation is not part of it (« voir https://x.fr/doc. » links « https://x.fr/doc »); a closing
 * parenthesis stays only when the address opened one (Wikipedia-style paths).
 */
internal fun bareUrlLength(text: String, start: Int): Int {
    val starts = text.regionMatches(start, "https://", 0, 8, ignoreCase = true) ||
        text.regionMatches(start, "http://", 0, 7, ignoreCase = true)
    if (!starts) return 0
    if (start > 0 && (text[start - 1].isLetterOrDigit() || text[start - 1] == '/')) return 0
    var end = start
    while (end < text.length && !text[end].isWhitespace() && text[end] !in "<>\"`«»") end++
    while (end > start) {
        val ch = text[end - 1]
        val keepParen = ch == ')' && text.substring(start, end - 1).count { it == '(' } > text.substring(start, end - 1).count { it == ')' }
        if (ch in ".,;:!?’\u0027*_~" || (ch == ')' && !keepParen)) end-- else break
    }
    return if (safeLinkUrl(text.substring(start, end)) != null) end - start else 0
}

/** UxA A2: the inline Markdown of one paragraph as styled text; links carry a [LinkAnnotation.Url] (tap = open, never on its own). */
internal fun buildInlineMarkdown(
    text: String,
    codeBg: Color,
    codeColor: Color,
    primaryColor: Color,
    rtl: Boolean,
    /** R11: opens a project file in Fichiers (a file link's tap); null = a file link is its name, not tappable. */
    onOpenFile: ((String) -> Unit)? = null,
): AnnotatedString {
    val linkStyles = TextLinkStyles(SpanStyle(color = primaryColor, textDecoration = TextDecoration.Underline, fontWeight = FontWeight.Medium))
    return buildAnnotatedString {
            var i = 0
            val len = text.length

            while (i < len) {
                val bare = bareUrlLength(text, i)
                // 0.2.5 (Guest 10:55, raw LaTeX in the room): a formula is one inline placeholder; its plain form
                // (« Δt = 1/60 s ») is the alternate text TalkBack reads and the text shown where nothing draws it.
                val math = if (!com.jarves.mh.boot.BootGuard.safeMode && (text[i] == '$' || text[i] == '\\')) com.jarves.mh.ui.math.MathSpans.matchAt(text, i) else null
                when {
                    math != null -> {
                        appendInlineContent(
                            com.jarves.mh.ui.math.MATH_INLINE_PREFIX + math.first.tex,
                            com.jarves.mh.ui.math.MathSpans.plain(math.first.tex),
                        )
                        i = math.second
                    }
                    text.startsWith("\\$", i) -> { append('$'); i += 2 }
                    // UxA A2: a bare https://… address written in the answer is tappable as it is.
                    bare > 0 -> {
                        val url = text.substring(i, i + bare)
                        withLink(LinkAnnotation.Url(url, linkStyles)) { append(url) }
                        i += bare
                    }
                    // Inline Code: `code`
                    text[i] == '`' -> {
                        val end = text.indexOf('`', i + 1)
                        if (end != -1) {
                            withStyle(
                                SpanStyle(
                                    fontFamily = JetBrainsMono,
                                    background = codeBg,
                                    color = codeColor,
                                    fontSize = ChatDensity.code,
                                ),
                            ) {
                                if (rtl) append(LTR_ISOLATE)
                                append("\u2009${inlineCodeNoBreak(text.substring(i + 1, end))}\u2009")
                                if (rtl) append(POP_ISOLATE)
                            }
                            i = end + 1
                        } else {
                            append(text[i])
                            i++
                        }
                    }
                    // Bold & Italic: ***text***
                    text.startsWith("***", i) -> {
                        val end = text.indexOf("***", i + 3)
                        if (end != -1) {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)) {
                                append(text.substring(i + 3, end))
                            }
                            i = end + 3
                        } else {
                            append(text[i])
                            i++
                        }
                    }
                    // Bold: **text** or __text__
                    text.startsWith("**", i) -> {
                        val end = text.indexOf("**", i + 2)
                        if (end != -1) {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                                append(text.substring(i + 2, end))
                            }
                            i = end + 2
                        } else {
                            append(text[i])
                            i++
                        }
                    }
                    text.startsWith("__", i) -> {
                        val end = text.indexOf("__", i + 2)
                        if (end != -1) {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                                append(text.substring(i + 2, end))
                            }
                            i = end + 2
                        } else {
                            append(text[i])
                            i++
                        }
                    }
                    // Italic: *text* (avoiding single bullet at start)
                    text[i] == '*' -> {
                        val end = text.indexOf('*', i + 1)
                        if (end != -1 && end > i + 1) {
                            withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                                append(text.substring(i + 1, end))
                            }
                            i = end + 1
                        } else {
                            append(text[i])
                            i++
                        }
                    }
                    // Strikethrough: ~~text~~
                    text.startsWith("~~", i) -> {
                        val end = text.indexOf("~~", i + 2)
                        if (end != -1) {
                            withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                                append(text.substring(i + 2, end))
                            }
                            i = end + 2
                        } else {
                            append(text[i])
                            i++
                        }
                    }
                    // Link: [label](url)
                    text[i] == '[' -> {
                        val closeBracket = text.indexOf(']', i + 1)
                        val openParen = if (closeBracket != -1) text.indexOf('(', closeBracket) else -1
                        val closeParen = if (openParen == closeBracket + 1) text.indexOf(')', openParen) else -1

                        if (closeBracket != -1 && openParen == closeBracket + 1 && closeParen != -1) {
                            val rawLabel = text.substring(i + 1, closeBracket)
                            val target = text.substring(openParen + 1, closeParen)
                            val url = safeLinkUrl(target)
                            // R11 (Guest 2026-10-31): a label in backticks is inline code inside the link; a file link
                            // shows the file's name only — never `file:///workspace/…` — and opens it in Fichiers.
                            val codeLabel = rawLabel.length >= 2 && rawLabel.startsWith('`') && rawLabel.endsWith('`')
                            val file = if (url == null) localFileTarget(target) else null
                            val label = (if (codeLabel) rawLabel.substring(1, rawLabel.length - 1) else rawLabel).let { l ->
                                if (file != null && (l.isBlank() || '/' in l || l.startsWith("file:", ignoreCase = true))) file.substringAfterLast('/') else l
                            }
                            val drawLabel: AnnotatedString.Builder.() -> Unit = {
                                if (codeLabel) {
                                    withStyle(SpanStyle(fontFamily = JetBrainsMono, background = codeBg, color = codeColor, fontSize = ChatDensity.code)) {
                                        if (rtl) append(LTR_ISOLATE)
                                        append("\u2009${inlineCodeNoBreak(label)}\u2009")
                                        if (rtl) append(POP_ISOLATE)
                                    }
                                } else {
                                    append(label)
                                }
                            }
                            when {
                                // UxA A2: [texte](https://…) is a real link (opens in the browser on tap).
                                url != null -> withLink(LinkAnnotation.Url(url, linkStyles)) { drawLabel() }
                                file != null && onOpenFile != null ->
                                    withLink(LinkAnnotation.Clickable("file:$file", linkStyles) { onOpenFile(file) }) { drawLabel() }
                                // Not a web address (javascript:, a file with nowhere to open it…): the label only, not tappable.
                                else -> drawLabel()
                            }
                            i = closeParen + 1
                        } else {
                            append(text[i])
                            i++
                        }
                    }
                    else -> {
                        append(text[i])
                        i++
                    }
                }
            }
    }
}

private const val LTR_ISOLATE = '\u2066'
private const val POP_ISOLATE = '\u2069'

/**
 * FD4 (critique minor 14): an inline code span must not wrap after "./" or "-" ("Lance ./ gradlew …"): a
 * WORD JOINER after each "/" and "-" keeps "./gradlew" and "--no-daemon" whole; spaces still wrap.
 */
internal fun inlineCodeNoBreak(code: String): String {
    if ('/' !in code && '-' !in code) return code
    val sb = StringBuilder(code.length + 8)
    code.forEachIndexed { k, ch ->
        sb.append(ch)
        if ((ch == '/' || ch == '-') && k < code.lastIndex && !code[k + 1].isWhitespace()) sb.append('\u2060')
    }
    return sb.toString()
}


/**
 * UxA A3: the folder an answer's relative image paths are read from (the open project). Null = no local image is
 * ever read: only web images, shown as a tile to tap.
 */
internal val LocalMarkdownImageRoot = staticCompositionLocalOf<File?> { null }

/** UxA A3: a local image bigger than this is not decoded for a thumbnail. */
internal const val THUMBNAIL_MAX_FILE_BYTES = 20L * 1024 * 1024
internal val THUMBNAIL_HEIGHT = 120.dp
internal val THUMBNAIL_WIDTH = 160.dp
private val THUMBNAIL_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

/** UxA A3: where an image of an answer comes from. */
internal sealed interface ImageSource {
    data class Local(val file: File) : ImageSource
    data class Web(val url: String) : ImageSource
    data object Unavailable : ImageSource
}

/** UxA A3: a web image (http/https only) is known without touching the disk; null for anything else. */
internal fun webImageUrl(src: String): String? = safeLinkUrl(src)

/**
 * UxA A3: resolves [src] against [root]. Reads the disk (canonical paths), so call it off the main thread.
 * A local image must be an image file (by extension), exist, be at most [THUMBNAIL_MAX_FILE_BYTES], and lie
 * inside [root] once `..` and symlinks are resolved; `content:`, `data:`, `intent:` and the like are refused.
 */
internal fun resolveImageSource(src: String, root: File?): ImageSource {
    webImageUrl(src)?.let { return ImageSource.Web(it) }
    val path = if (src.startsWith("file://")) src.removePrefix("file://") else src
    if (root == null || path.isBlank() || path.contains(':')) return ImageSource.Unavailable
    if (path.substringAfterLast('.', "").lowercase() !in THUMBNAIL_EXTENSIONS) return ImageSource.Unavailable
    return try {
        val base = root.canonicalFile
        val file = (if (File(path).isAbsolute) File(path) else File(base, path)).canonicalFile
        if (!file.toPath().startsWith(base.toPath()) || !file.isFile || file.length() > THUMBNAIL_MAX_FILE_BYTES) {
            ImageSource.Unavailable
        } else {
            ImageSource.Local(file)
        }
    } catch (_: Exception) {
        ImageSource.Unavailable
    }
}

/** UxA A3: power-of-two sample size so the decoded bitmap is no more than about [maxPx] on its longer side. */
internal fun thumbnailSampleSize(width: Int, height: Int, maxPx: Int): Int {
    var sample = 1
    val longer = maxOf(width, height)
    while (longer / (sample * 2) >= maxPx) sample *= 2
    return sample
}

/** UxA A3: decodes a small thumbnail of [file]; null when it is not a readable image. Off the main thread only. */
internal fun decodeThumbnail(file: File, maxPx: Int): ImageBitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        null
    } else {
        val options = BitmapFactory.Options().apply { inSampleSize = thumbnailSampleSize(bounds.outWidth, bounds.outHeight, maxPx) }
        BitmapFactory.decodeFile(file.path, options)?.asImageBitmap()
    }
} catch (_: Exception) {
    null
} catch (_: OutOfMemoryError) {
    null
}

private sealed interface ThumbnailState {
    data object Loading : ThumbnailState
    data class Ready(val bitmap: ImageBitmap) : ThumbnailState
    data object Missing : ThumbnailState
}

/**
 * DR-UXA MUST 6: where a local thumbnail is decoded. Production = IO (never the main thread); a screenshot
 * provides an inline context so the real decoded image is in the golden (no timing race).
 */
internal val LocalThumbnailDecodeContext = staticCompositionLocalOf<CoroutineContext> { Dispatchers.IO }

/** DR-UXA MUST 6: the three placeholder tiles of an image row. */
internal enum class ThumbnailKind { Web, Missing, Loading }

/**
 * DR-UXA MUST 6: how a placeholder tile looks. Only the web tile is tappable and filled; the missing tile is
 * inert (no fill, secondary text, broken-image glyph) so it never reads as something to tap.
 */
internal data class ThumbnailLook(val glyph: ImageVector, val filled: Boolean, val tappable: Boolean)

internal fun thumbnailLook(kind: ThumbnailKind): ThumbnailLook = when (kind) {
    ThumbnailKind.Web -> ThumbnailLook(OutlawIcons.Globe, filled = true, tappable = true)
    ThumbnailKind.Missing -> ThumbnailLook(Icons.Outlined.BrokenImage, filled = false, tappable = false)
    ThumbnailKind.Loading -> ThumbnailLook(Icons.Outlined.ImageGlyph, filled = true, tappable = false)
}

/** DR-UXA MUST 6: the site a web image comes from, shown on its tile (« www. » dropped); "" when unknown. */
internal fun webImageDomain(url: String): String =
    runCatching { java.net.URI(url).host.orEmpty() }.getOrDefault("").removePrefix("www.")

/**
 * v22-dupimg (critic R1 M2): the ordinals (among all the images of a text's image-only lines, in reading order) that
 * [MarkdownText] does not draw, because the chat's per-turn media registry already drew their content. Empty outside the
 * chat's answers.
 */
val LocalMarkdownSkipImages = androidx.compose.runtime.compositionLocalOf<Set<Int>> { emptySet() }

@Composable
private fun ImagesBlock(block: MarkdownBlock.Images, first: Int, skip: Set<Int>, total: Int = block.images.size) {
    // OUTLAW 0.2.2 A3-2 (Guest's audit: « l'agent te renvoie ta propre image »): the person's own attachments
    // (`.outlaw/attachments/…`) are never drawn again inside an answer — in a project chat or an agent's chat.
    val images = (if (skip.isEmpty()) block.images else block.images.filterIndexed { i, _ -> first + i !in skip })
        .filterNot { AttachmentEcho.isOwnAttachment(it.src) }
    if (images.isEmpty()) return
    val root = LocalMarkdownImageRoot.current
    // OBSIDIAN media bridge (AUDIT v3 §2.3): in the chat (a guest bridge is provided), an image the agent made —
    // a Linux path (/workspace/…, /root/.gemini/antigravity-cli/brain/…) or a project file — is shown full width in
    // its light frame (tap = lightbox, Enregistrer / Partager); web and missing images keep their small tiles.
    val inChat = com.jarves.mh.ui.obsidian.LocalGuestBridge.current != null
    val (large, tiles) = if (inChat) {
        images.partition { com.jarves.mh.ui.obsidian.ProotBridge.isChatMedia(it.src) }
    } else {
        emptyList<MarkdownImage>() to images
    }
    if (large.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.s2)) {
            // Design loop r9 (judge r8b: no « 1 sur N »): images an answer writes in Markdown are one gallery too, so the viewer
            // counts them (C66 only counted the media strip's bare paths).
            val outer = com.jarves.mh.ui.obsidian.LocalMediaSource.current
            large.forEachIndexed { i, img ->
                androidx.compose.runtime.CompositionLocalProvider(com.jarves.mh.ui.obsidian.LocalMediaSource provides outer.copy(index = (first + block.images.indexOf(img)).coerceAtLeast(i), count = maxOf(total, large.size))) {
                    com.jarves.mh.ui.obsidian.MediaCard(com.jarves.mh.ui.obsidian.ProotBridge.guestPathOf(img.src) ?: img.src)
                }
            }
        }
    }
    if (tiles.isNotEmpty()) Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Space.s2),
        verticalAlignment = Alignment.Top,
    ) {
        tiles.forEach { MarkdownThumbnail(it, root) }
    }
}

/**
 * UxA A3: a local image of the project is shown as a thumbnail (decoded off the main thread, downsampled).
 * A web image is never downloaded on its own (no silent network): it is a tile with a globe and its site, a
 * tap opens it. DR-UXA MUST 6: a missing image is an inert tile with a broken-image glyph.
 */
@Composable
private fun MarkdownThumbnail(image: MarkdownImage, root: File?) {
    val colors = OutlawTheme.colors
    val label = image.alt.ifBlank { image.src.substringAfterLast('/') }
    val web = remember(image.src) { webImageUrl(image.src) }
    val tile = Modifier.size(THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT).clip(Radius.shapeM)
    val textTile = Modifier.width(THUMBNAIL_WIDTH).heightIn(min = THUMBNAIL_HEIGHT).clip(Radius.shapeM)
    if (web != null) {
        val uriHandler = LocalUriHandler.current
        val openLabel = stringResource(R.string.uxa_image_open)
        ThumbnailTile(
            look = thumbnailLook(ThumbnailKind.Web),
            label = label,
            detail = webImageDomain(web),
            hint = null,
            modifier = textTile
                .clickable(onClickLabel = openLabel, role = Role.Button) { uriHandler.openUri(web) }
                .semantics { contentDescription = label },
        )
        return
    }
    val maxPx = with(LocalDensity.current) { THUMBNAIL_WIDTH.roundToPx() }
    val decodeContext = LocalThumbnailDecodeContext.current
    val guestBridge = com.jarves.mh.ui.obsidian.LocalGuestBridge.current
    val state by produceState<ThumbnailState>(ThumbnailState.Loading, image.src, root, maxPx, guestBridge) {
        value = withContext(decodeContext) {
            // OBSIDIAN media bridge: an absolute Linux path (/workspace/…, /root/.gemini/…) resolves through PRoot.
            val source = resolveImageSource(image.src, root).let { s ->
                if (s is ImageSource.Unavailable) guestBridge?.invoke(image.src)
                    ?.takeIf { it.isFile && it.length() <= THUMBNAIL_MAX_FILE_BYTES && it.extension.lowercase() in THUMBNAIL_EXTENSIONS }
                    ?.let { ImageSource.Local(it) } ?: s
                else s
            }
            val bitmap = (source as? ImageSource.Local)?.let { decodeThumbnail(it.file, maxPx) }
            if (bitmap != null) ThumbnailState.Ready(bitmap) else ThumbnailState.Missing
        }
    }
    when (val s = state) {
        is ThumbnailState.Ready -> Image(
            bitmap = s.bitmap,
            contentDescription = label,
            contentScale = ContentScale.Crop,
            modifier = tile.border(1.dp, colors.border, Radius.shapeM),
        )
        ThumbnailState.Loading -> Box(
            tile.background(colors.surface).border(1.dp, colors.border, Radius.shapeM),
            contentAlignment = Alignment.Center,
        ) {
            Icon(thumbnailLook(ThumbnailKind.Loading).glyph, contentDescription = null, tint = colors.textTertiary, modifier = Modifier.size(24.dp))
        }
        ThumbnailState.Missing -> ThumbnailTile(
            look = thumbnailLook(ThumbnailKind.Missing),
            label = label,
            detail = null,
            hint = stringResource(R.string.uxa_image_unavailable),
            modifier = textTile.semantics { contentDescription = label },
        )
    }
}

@Composable
private fun ThumbnailTile(look: ThumbnailLook, label: String, detail: String?, hint: String?, modifier: Modifier) {
    val colors = OutlawTheme.colors
    val base = if (look.filled) modifier.background(colors.surface) else modifier
    Box(
        base.border(1.dp, colors.border, Radius.shapeM).padding(Space.s3),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                look.glyph,
                contentDescription = null,
                tint = if (look.tappable) colors.textSecondary else colors.textTertiary,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.height(Space.s1))
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (look.tappable) colors.textPrimary else colors.textSecondary,
                maxLines = if (detail.isNullOrBlank()) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            if (!detail.isNullOrBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
            if (hint != null) Text(
                hint,
                style = MaterialTheme.typography.labelMedium,
                color = if (look.tappable) colors.textSecondary else colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}
