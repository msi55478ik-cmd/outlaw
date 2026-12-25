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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.outlaw.agents.AgentFile
import com.jarves.mh.outlaw.agents.AgentSources
import com.jarves.mh.outlaw.agents.AgentTable
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme

const val GENUI_TABLE_TAG = "genui-table"
const val GENUI_SOURCES_TAG = "genui-sources"
const val GENUI_SOURCE_ROW_TAG = "genui-source-row"
const val GENUI_FILE_TAG = "genui-file"

/**
 * 0.2.3 — the compact table inside an agent's reply (x-refs/videos/grokbot-onboarding, « Need | ChatGPT | Claude »):
 * a muted header row, hairlines between rows, small text, horizontal scroll when the columns do not fit.
 * Port of CopilotKit's generative-UI table (MIT, see NOTICE), drawn with Outlaw's tokens.
 */
@Composable
fun AgentTableCard(t: AgentTable, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    CardShell(modifier, GENUI_TABLE_TAG) {
        t.title?.let { Text(it, style = IosType.subheadline.copy(fontWeight = FontWeight.W600), color = c.textPrimary) }
        Column(Modifier.horizontalScroll(rememberScrollState())) {
            Row(Modifier.padding(vertical = 6.dp)) {
                t.columns.forEachIndexed { i, h ->
                    Text(
                        h, style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary,
                        maxLines = 2, modifier = Modifier.width(colWidth(i)).padding(end = 12.dp),
                    )
                }
            }
            t.rows.forEach { r ->
                Box(Modifier.width(t.columns.indices.sumOf { colWidth(it).value.toInt() }.dp).height(0.5.dp).background(c.border))
                Row(Modifier.padding(vertical = 8.dp)) {
                    r.forEachIndexed { i, cell ->
                        Text(
                            cell, style = IosType.footnote.copy(fontWeight = if (i == 0) FontWeight.W500 else FontWeight.Normal),
                            color = c.textPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(colWidth(i)).padding(end = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Fixed column widths so every row lines up (the first column, the row's label, is a little wider). */
private fun colWidth(i: Int) = if (i == 0) 112.dp else 88.dp

/**
 * 0.2.3 — the agent's sources (Grok Bot's first task « with its sources », Hermes' inline sources): numbered rows, a
 * letter tile for the site, the title and the site in grey. A tap opens the page (http(s) only, checked when parsed).
 * Port of CopilotKit's Citation list (MIT, see NOTICE).
 */
@Composable
fun AgentSourcesCard(s: AgentSources, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val uri = LocalUriHandler.current
    CardShell(modifier, GENUI_SOURCES_TAG) {
        Column {
            s.items.forEachIndexed { i, src ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.border))
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { runCatching { uri.openUri(src.url) } }
                        .padding(vertical = 8.dp).testTag(GENUI_SOURCE_ROW_TAG),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(c.textPrimary.copy(alpha = 0.06f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text((src.domain.firstOrNull() ?: '#').uppercase(), style = IosType.caption1.copy(fontWeight = FontWeight.W600), color = c.textSecondary)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(src.title, style = IosType.callout, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(src.domain, style = IosType.footnote.copy(textDirection = TextDirection.Ltr), color = c.textSecondary, maxLines = 1)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("${i + 1}", style = IosType.footnote, color = c.textTertiary)
                }
            }
        }
    }
}

/**
 * 0.2.3 — a file the agent hands back (Grok Bot « files returned », Claude Duet's Health-permit.pdf tile): a type tile,
 * the name, the size. Opens when the agent gave a web link; otherwise it is a plain label (no dead button).
 */
@Composable
fun AgentFileCard(f: AgentFile, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val uri = LocalUriHandler.current
    val url = f.url
    Row(
        modifier
            .widthIn(max = 320.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (c.isDark) androidx.compose.ui.graphics.Color(0xFF1C1C21) else androidx.compose.ui.graphics.Color.White)
            .border(0.5.dp, c.border, RoundedCornerShape(16.dp))
            .then(if (url != null) Modifier.clickable(role = Role.Button) { runCatching { uri.openUri(url) } } else Modifier)
            .heightIn(min = 56.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag(GENUI_FILE_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(width = 36.dp, height = 44.dp).clip(RoundedCornerShape(8.dp)).background(c.textPrimary.copy(alpha = 0.06f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(f.kind ?: "", style = IosType.caption2.copy(fontWeight = FontWeight.W700), color = c.textSecondary, maxLines = 1)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f, fill = false)) {
            Text(f.name, style = IosType.callout.copy(fontWeight = FontWeight.W500), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            f.size?.let { Text(it, style = IosType.footnote, color = c.textSecondary, maxLines = 1) }
        }
    }
}
