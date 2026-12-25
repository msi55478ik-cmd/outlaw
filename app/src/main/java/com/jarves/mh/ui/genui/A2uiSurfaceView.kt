package com.jarves.mh.ui.genui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.genui.A2ui
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.myagents.CardCapsule
import com.jarves.mh.ui.myagents.CardShell
import com.jarves.mh.ui.myagents.LocalAgentCardHandler
import com.jarves.mh.ui.theme.OutlawTheme

const val A2UI_SURFACE_TAG = "v025-a2ui-surface"
const val A2UI_BUTTON_TAG = "v025-a2ui-button-"
const val A2UI_ERROR_TAG = "v025-a2ui-error"

/**
 * 0.2.5 item 7: an A2UI surface drawn with Outlaw's own components (the catalogue in [A2ui.CATALOG]). Fields and boxes
 * keep what the person typed; a button sends its action (and those values) to the agent as the next message, once.
 */
@Composable
fun A2uiSurfaceView(surface: A2ui.Surface, modifier: Modifier = Modifier, onBind: ((state: String, value: String) -> Unit)? = null) {
    val handler = LocalAgentCardHandler.current
    val values = remember(surface.key) { mutableStateMapOf<String, String>() }
    var sent by rememberSaveable(surface.key) { mutableStateOf<String?>(null) }
    val root = surface.root ?: return
    CardShell(modifier.testTag(A2UI_SURFACE_TAG), A2UI_SURFACE_TAG) {
        Node(surface, root, values, depth = 0, sent = sent, onBind = onBind) { button ->
            if (sent == null) {
                val text = A2ui.actionText(surface, button, values.toMap())
                if (handler?.onAnswer?.invoke(text) != false) sent = button.id
            }
        }
        if (surface.errors.isNotEmpty()) Text(
            stringResource(R.string.v025_a2ui_unknown, surface.errors.size),
            style = IosType.footnote, color = OutlawTheme.colors.textSecondary, modifier = Modifier.testTag(A2UI_ERROR_TAG),
        )
    }
}

@Composable
private fun Node(
    s: A2ui.Surface, c: A2ui.Component, values: SnapshotStateMap<String, String>, depth: Int, sent: String?,
    onBind: ((String, String) -> Unit)? = null, onButton: (A2ui.Component) -> Unit,
) {
    if (depth > A2ui.MAX_DEPTH) return
    val colors = OutlawTheme.colors
    val kids = c.children().mapNotNull { s.components[it] }.filter { it.id != c.id }
    when (c.type) {
        "Text" -> {
            val t = s.text(c.props.opt("text")).orEmpty()
            val style = when (c.props.optString("variant", c.props.optString("usageHint"))) {
                "h1" -> IosType.title2
                "h2", "h3" -> IosType.headline
                "caption" -> IosType.footnote
                else -> IosType.callout
            }
            Text(t, style = style.copy(textDirection = TextDirection.Content), color = if (style == IosType.footnote) colors.textSecondary else colors.textPrimary)
        }
        // Astryx Card: radius 12, padding 16 with the hairline drawn inside it; « sunk » = the muted card, « clear » = no box.
        "Column", "List", "Card" -> Column(
            when {
                c.type != "Card" || depth == 0 -> Modifier.fillMaxWidth()
                c.props.optString("variant") == "clear" -> Modifier.fillMaxWidth()
                c.props.optString("variant") == "sunk" -> Modifier.fillMaxWidth().clip(ContinuousCornerShape(Astryx.radiusContainer))
                    .background(colors.textPrimary.copy(alpha = if (colors.isDark) 0.06f else 0.04f)).padding(Astryx.cardPadding)
                else -> Modifier.fillMaxWidth().clip(ContinuousCornerShape(Astryx.radiusContainer))
                    .border(Astryx.hairline, colors.border, ContinuousCornerShape(Astryx.radiusContainer)).padding(Astryx.cardPadding)
            },
            verticalArrangement = Arrangement.spacedBy(if (c.type == "Card") Astryx.space3 else Astryx.space2),
        ) { kids.forEach { Node(s, it, values, depth + 1, sent, onBind, onButton) } }
        "Row" -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            kids.forEach { k -> Box(Modifier.weight(1f)) { Node(s, k, values, depth + 1, sent, onBind, onButton) } }
        }
        "Divider" -> Box(Modifier.fillMaxWidth().height(1.dp).background(colors.border))
        "Button" -> {
            val label = kids.firstOrNull { it.type == "Text" }?.let { s.text(it.props.opt("text")) } ?: s.text(c.props.opt("label")) ?: c.id
            val variant = c.props.optString("variant").ifBlank { if (c.props.optBoolean("primary", true)) "primary" else "secondary" }
            A2uiButton(
                label, variant, sent = sent == c.id, enabled = sent == null,
                modifier = Modifier.fillMaxWidth().testTag(A2UI_BUTTON_TAG + c.id),
            ) { onButton(c) }
        }
        "CheckBox" -> {
            val label = s.text(c.props.opt("label")).orEmpty()
            val initial = (c.props.optJSONObject("value")?.optString("path")?.let { s.read(it) } ?: c.props.opt("value"))?.toString() == "true"
            val checked = (values[c.id] ?: initial.toString()) == "true"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = checked, onCheckedChange = { values[c.id] = it.toString() }, enabled = sent == null)
                Text(label, style = IosType.callout, color = colors.textPrimary)
            }
        }
        "TextField" -> {
            val label = s.text(c.props.opt("label")).orEmpty()
            val initial = s.text(c.props.opt("text") ?: c.props.opt("value")).orEmpty()
            OutlinedTextField(
                value = values[c.id] ?: initial, onValueChange = { values[c.id] = it.take(500) }, label = { Text(label) },
                enabled = sent == null, maxLines = 3, modifier = Modifier.fillMaxWidth(),
            )
        }
        // 0.2.6 item 2: dashboards (OpenUI programs and A2UI JSON alike) — charts, tables, filters, tags, callouts.
        "Chart" -> A2uiChart(c.props)
        "Table" -> A2uiTable(c.props)
        "Tag" -> A2uiTag(c.props)
        "Callout" -> A2uiCallout(c.props)
        "Select" -> {
            val bind = c.props.optString("bind").ifBlank { null }
            // A bound filter is the program's state (read again by its card); a plain one rides the button's answer.
            val key = c.props.optString("name").ifBlank { c.id }
            val picked = if (bind != null) s.text(c.props.opt("value")) else values[key] ?: s.text(c.props.opt("value"))
            A2uiSelect(c.props, picked, enabled = sent == null) { v -> if (bind != null && onBind != null) onBind(bind, v) else values[key] = v }
        }
        // Remote media are not fetched from an agent's block: its description stands in.
        "Image", "Icon" -> s.text(c.props.opt("alt") ?: c.props.opt("name"))?.let { Text("▢ $it", style = IosType.footnote, color = colors.textSecondary) }
        else -> Unit
    }
}
