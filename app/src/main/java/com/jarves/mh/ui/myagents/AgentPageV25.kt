package com.jarves.mh.ui.myagents

import com.jarves.mh.ui.agents.arrivalPop
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.design.IosTileColors
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.obsidian.MIN_TOUCH
import com.jarves.mh.ui.obsidian.ObsidianType
import com.jarves.mh.ui.theme.OutlawTheme

const val AGENT_HEADER_NAME_TAG = "v25-agent-name"
const val AGENT_HEADER_PILL_TAG = "v25-agent-pill"
const val AGENT_MEMORY_PREVIEW_TAG = "v25-agent-memory-preview"
const val AGENT_MEMORY_MORE_TAG = "v25-agent-memory-more"
const val AGENT_MEMORY_EDITOR_TAG = "v25-agent-memory-editor"

/**
 * v25 (Guest's agent-page review): the agent's head, centred — its avatar (tap = Modifier), its name under it, then one
 * small pill « Au repos · Designer UI » (state · trade). Nothing else.
 */
@Composable
fun AgentHeader(agent: PersonalAgent, running: Boolean, onEdit: (() -> Unit)?) {
    val c = OutlawTheme.colors
    // 0.2.0 D1 (Dot / Muse profile pages): the agent itself, big — its living mascot at 110 dp (idle at rest, working while
    // it runs), a small pencil on its lower end corner that opens its settings, the name at 28 sp semibold, a grey status line.
    Column(Modifier.fillMaxWidth().padding(horizontal = IosMetrics.layoutMargin, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(AGENT_PAGE_MASCOT + 8.dp).testTag(AGENT_PAGE_MASCOT_TAG), contentAlignment = Alignment.Center) {
            // 0.2.0: a just-made agent arrives on its page with a turn and a pop; another agent swapped in does the same.
            val arrives = androidx.compose.runtime.remember(agent.id) { com.jarves.mh.ui.agents.MascotArrival.take(agent.id) }
            AgentAvatar(
                agent, AGENT_PAGE_MASCOT,
                androidx.compose.ui.Modifier.arrivalPop(agent.id, playOnStart = arrives),
                running = running,
                state = if (running) com.jarves.mh.ui.agents.AgentMotion.State.WORKING else com.jarves.mh.ui.agents.AgentMotion.State.IDLE,
            )
            if (onEdit != null) {
                val editLabel = stringResource(R.string.v020_edit_agent, agent.name)
                // A 32 dp disc inside a 48 dp target, on the mascot's lower end corner (mirrors in RTL).
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 10.dp, y = 6.dp)
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onEdit)
                        .semantics { contentDescription = editLabel }
                        .testTag(AGENT_PAGE_EDIT_TAG),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(c.surfaceRaised).border(0.5.dp, c.border, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { androidx.compose.material3.Icon(com.jarves.mh.ui.design.OutlawIcons.Pencil, null, tint = c.textPrimary, modifier = Modifier.size(16.dp)) }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            agent.name, style = IosType.title2.copy(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.W600, textAlign = TextAlign.Center), color = c.textPrimary,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().semantics { heading() }.testTag(AGENT_HEADER_NAME_TAG),
        )
        Spacer(Modifier.height(4.dp))
        val state = stringResource(if (running) R.string.v2_agents_running_bg else R.string.v2_agents_idle)
        val trade = agent.brain?.let { brainPackTitle(it) }
        Text(
            if (trade == null) state else com.jarves.mh.ui.design.joinParts(state, trade),
            style = IosType.footnote,
            color = if (!running) c.textSecondary else if (c.isDark) IosTileColors.green(true) else c.accentText, // gauntlet R1: AA on the light page
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(AGENT_HEADER_PILL_TAG),
        )
    }
}

/** 0.2.0 D1: the page's mascot size (Dot's profile character). */
val AGENT_PAGE_MASCOT = 110.dp
const val AGENT_PAGE_MASCOT_TAG = "v020-agent-page-mascot"
const val AGENT_PAGE_EDIT_TAG = "v020-agent-page-edit"

/** How many lines of the Mémoire the agent's page shows before « Lire tout ». */
const val MEMORY_PREVIEW_LINES = 4

/**
 * v25: the Mémoire's Markdown as the page shows it — a heading in bold without its #, a bullet as « • », **bold** in bold,
 * `code` and links' brackets without their marks. Never the raw marks (Guest: « ## Designer UI/UX » on the card).
 */
fun memoryPreview(markdown: String): AnnotatedString = buildAnnotatedString {
    val lines = markdown.replace("\r", "").lines().dropWhile(String::isBlank).dropLastWhile(String::isBlank)
    lines.forEach { raw ->
        val t = raw.trim()
        if (t.isEmpty()) return@forEach
        if (length > 0) append("\n")
        val heading = Regex("^#{1,6}\\s+").find(t)
        val bullet = Regex("^([-*+]|\\d+[.)])\\s+").find(t)
        when {
            heading != null -> withStyle(SpanStyle(fontWeight = FontWeight.W700)) { inline(t.substring(heading.range.last + 1)) }
            bullet != null -> { append("•  "); inline(t.substring(bullet.range.last + 1)) }
            else -> inline(t)
        }
    }
}

private fun AnnotatedString.Builder.inline(s: String) {
    val text = s.replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1").replace("`", "")
    var i = 0
    Regex("\\*\\*(.+?)\\*\\*|__(.+?)__").findAll(text).forEach { m ->
        append(text.substring(i, m.range.first))
        withStyle(SpanStyle(fontWeight = FontWeight.W700)) { append(m.groupValues[1].ifEmpty { m.groupValues[2] }) }
        i = m.range.last + 1
    }
    append(text.substring(i))
}

/**
 * v25: the agent's Mémoire card — its notes drawn as text (never the Markdown marks), [MEMORY_PREVIEW_LINES] lines at
 * most with a fade, and « Lire tout » when there is more; the card or « Lire tout » opens the whole text, editable.
 */
@Composable
fun AgentMemoryCard(agentId: String, memory: String, onSave: (String) -> Unit) {
    val c = OutlawTheme.colors
    var open by rememberSaveable(agentId) { mutableStateOf(false) }
    var more by remember(memory) { mutableStateOf(false) }
    InsetGroupedSection(header = stringResource(R.string.v2_agent_memory)) {
        Box(
            Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH).clickable(role = Role.Button, onClickLabel = stringResource(R.string.v25_read_all)) { open = true }
                .padding(16.dp).testTag(AGENT_MEMORY_PREVIEW_TAG),
        ) {
            if (memory.isBlank()) {
                Text(stringResource(R.string.v2_agent_memory_empty), style = IosType.callout, color = c.textTertiary)
            } else {
                Text(
                    memoryPreview(memory),
                    style = IosType.callout.copy(textDirection = TextDirection.Content), color = c.textPrimary,
                    maxLines = MEMORY_PREVIEW_LINES, overflow = TextOverflow.Clip,
                    onTextLayout = { r -> more = r.hasVisualOverflow || r.lineCount > MEMORY_PREVIEW_LINES },
                    modifier = Modifier.fillMaxWidth().then(if (more) Modifier.fade() else Modifier),
                )
            }
        }
        if (more) {
            InsetGroupedRow(
                title = stringResource(R.string.v25_read_all), divider = false, chevron = true, onClick = { open = true },
                modifier = Modifier.testTag(AGENT_MEMORY_MORE_TAG),
            )
        }
    }
    if (open) {
        com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = { open = false }, mediumDetent = false) {
            MemoryEditor(memory, onSave = { onSave(it); open = false })
        }
    }
}

/** The last line fades into the card (a clipped Text drawn through a vertical gradient mask). */
private fun Modifier.fade(): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            Brush.verticalGradient(0.55f to Color.Black, 1f to Color.Transparent, startY = 0f, endY = size.height),
            topLeft = Offset.Zero, size = size, blendMode = BlendMode.DstIn,
        )
    }

/** The whole Mémoire, editable, with « Enregistrer la mémoire » once it changed. */
@Composable
fun MemoryEditor(initial: String, onSave: (String) -> Unit) {
    val c = OutlawTheme.colors
    var text by rememberSaveable(initial) { mutableStateOf(initial) }
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
        Text(
            stringResource(R.string.v2_agent_memory), style = ObsidianType.section, color = c.textPrimary,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp).semantics { heading() },
        )
        Box(Modifier.fillMaxWidth().heightIn(min = 160.dp).padding(horizontal = 20.dp, vertical = 8.dp)) {
            if (text.isEmpty()) Text(stringResource(R.string.v2_agent_memory_empty), style = IosType.callout, color = c.textTertiary)
            BasicTextField(
                value = text, onValueChange = { text = it },
                textStyle = IosType.callout.copy(color = c.textPrimary, textDirection = TextDirection.Content),
                cursorBrush = SolidColor(c.textPrimary),
                modifier = Modifier.fillMaxWidth().testTag(AGENT_MEMORY_EDITOR_TAG),
            )
        }
        if (text != initial) {
            InsetGroupedSection {
                InsetGroupedRow(title = stringResource(R.string.v2_agent_memory_save), divider = false, onClick = { onSave(text) })
            }
        }
    }
}
