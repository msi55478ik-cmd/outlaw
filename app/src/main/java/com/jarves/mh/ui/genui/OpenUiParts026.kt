package com.jarves.mh.ui.genui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.genui.OpenUiDashboard
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.v021.viewer.ChartPlot
import com.jarves.mh.ui.v021.viewer.ChartSpec
import com.jarves.mh.ui.v021.viewer.ChartType
import com.jarves.mh.ui.v021.viewer.PieWithLegend
import org.json.JSONObject

const val OPENUI_CARD_TAG = "v026-openui-card"
const val A2UI_CHART_TAG = "v026-a2ui-chart"
const val A2UI_TABLE_TAG = "v026-a2ui-table"
const val A2UI_SELECT_TAG = "v026-a2ui-select-"
const val TABLE_ROWS_SHOWN = 10

/**
 * 0.2.6 item 2: an agent's ```openui dashboard in the thread. Drawn while the model writes it (what has arrived, after
 * implicit closing), then kept; a filter the person picks is state, and the program is read again with it.
 */
@Composable
fun OpenUiCard(code: String, streaming: Boolean, modifier: Modifier = Modifier) {
    val picks = remember { mutableStateMapOf<String, Any?>() }
    val chosen = picks.toMap()
    val surface = remember(code, streaming, chosen) { OpenUiDashboard.surface(code, chosen, streaming) }
    if (surface == null) {
        if (streaming) OpenUiPending(modifier, blocks = 3)
        return
    }
    if (!streaming) { A2uiSurfaceView(surface, modifier.testTag(OPENUI_CARD_TAG), onBind = { k, v -> picks[k] = v }); return }
    // 0.2.6 polish: while the model is still writing, what has arrived is followed by a quiet placeholder for the rest
    // (not a card that looks finished with only a filter in it).
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Astryx.space2)) {
        A2uiSurfaceView(surface, Modifier.testTag(OPENUI_CARD_TAG), onBind = { k, v -> picks[k] = v })
        OpenUiPending(Modifier, blocks = 2)
    }
}

const val OPENUI_PENDING_TAG = "v026-openui-pending"

/** The parts of a dashboard not written yet: hairline blocks the size of a KPI row and a chart, and « en cours ». */
@Composable
private fun OpenUiPending(modifier: Modifier, blocks: Int) {
    val c = OutlawTheme.colors
    val building = stringResource(R.string.b44_ui_building)
    Column(
        modifier.fillMaxWidth().testTag(OPENUI_PENDING_TAG).semantics(mergeDescendants = true) { contentDescription = building },
        verticalArrangement = Arrangement.spacedBy(Astryx.space2),
    ) {
        val heights = listOf(64.dp, 140.dp, 64.dp).take(blocks)
        heights.forEach { h ->
            Box(
                Modifier.fillMaxWidth().height(h).clip(RoundedCornerShape(Astryx.radiusContainer))
                    .background(c.surfaceRaised).border(Astryx.hairline, c.border, RoundedCornerShape(Astryx.radiusContainer)),
            )
        }
        Text(building, style = IosType.footnote, color = c.textSecondary)
    }
}

private data class SeriesData(val name: String, val values: List<Double>)

private fun JSONObject.strings(key: String): List<String> = optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()

/** The chart palette: the accent first, then the theme's own signal colours (same in light and dark, read from the theme). */
@Composable
private fun palette(): List<Color> = OutlawTheme.colors.let { listOf(it.accent, it.info, it.success, it.warning, it.danger, it.textSecondary) }

@Composable
internal fun A2uiChart(props: JSONObject) {
    val c = OutlawTheme.colors
    val labels = props.strings("labels")
    val series = props.optJSONArray("series")?.let { a ->
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { s ->
            SeriesData(s.optString("name"), s.optJSONArray("values")?.let { v -> (0 until v.length()).map { v.optDouble(it, 0.0) } }.orEmpty())
        }
    }.orEmpty().filter { it.values.isNotEmpty() }
    if (series.isEmpty()) return
    val kind = props.optString("kind", "bar")
    val summary = series.joinToString(" ; ") { s -> (if (s.name.isNotBlank()) s.name + " : " else "") + s.values.indices.joinToString(", ") { i -> "${labels.getOrElse(i) { "" }} ${com.jarves.mh.outlaw.genui.OpenUi.numText(s.values[i])}" } }
    Column(Modifier.fillMaxWidth().testTag(A2UI_CHART_TAG).semantics { contentDescription = summary }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when {
            kind == "pie" || kind == "donut" -> {
                val values = series.first().values
                PieWithLegend(ChartSpec(ChartType.PIE, "", labels.take(values.size).let { l -> l + List(values.size - l.size) { "" } }, values), donut = if (kind == "donut") 112.dp else 112.dp)
            }
            series.size == 1 -> ChartPlot(
                ChartSpec(if (kind == "bar") ChartType.BAR else ChartType.LINE, "", labels.take(series[0].values.size).let { l -> l + List(series[0].values.size - l.size) { "" } }, series[0].values),
                Modifier.fillMaxWidth().height(156.dp), large = false,
            )
            else -> {
                SeriesPlot(kind, labels, series, props.optBoolean("stacked"), palette())
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    series.forEachIndexed { i, s ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(palette()[i % palette().size]))
                            Text(s.name, style = IosType.footnote.copy(textDirection = TextDirection.Content), color = c.textSecondary, modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                }
            }
        }
        props.optString("yLabel").takeIf { it.isNotBlank() }?.let { Text(it, style = IosType.footnote, color = c.textTertiary) }
    }
}

/** Several series: grouped or stacked bars, or lines (an area fills under its line), on hairline guides; labels under. */
@Composable
private fun SeriesPlot(kind: String, labels: List<String>, series: List<SeriesData>, stacked: Boolean, colors: List<Color>) {
    val c = OutlawTheme.colors
    val n = series.maxOf { it.values.size }
    val top = if (kind == "bar" && stacked) (0 until n).maxOf { i -> series.sumOf { it.values.getOrElse(i) { 0.0 }.coerceAtLeast(0.0) } } else series.maxOf { s -> s.values.max() }
    // Astryx ChartAxis: round tick values (1, 2, 2.5, 5 × 10ⁿ), so a guide reads « 10 · 20 · 30 », never « 14.666 ».
    val step = niceStep((if (top <= 0.0) 1.0 else top) / 3)
    val hi = step * 3
    val guide = c.border
    // Arabic: the first label sits on the right, so the first bar does too (the labels' Row already mirrors).
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val measurer = rememberTextMeasurer()
    val axisStyle = IosType.caption2.copy(color = c.textTertiary, fontFeatureSettings = "tnum")
    Column(Modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            val full = size.width; val h = size.height
            // Astryx ChartGrid: horizontal guides; ChartAxis: their values in a gutter of their own (never over a bar).
            val ticks = (1..3).map { k -> measurer.measure(com.jarves.mh.outlaw.genui.OpenUi.numText(step * k), axisStyle) }
            val gutter = ticks.maxOf { it.size.width } + 6.dp.toPx()
            val w = full - gutter
            val plot0 = if (rtl) 0f else gutter
            for (k in 0..3) {
                val y = h - h * k / 3f
                drawLine(guide, Offset(plot0, y), Offset(plot0 + w, y), strokeWidth = 1f)
                if (k > 0) {
                    val t = ticks[k - 1]
                    drawText(t, topLeft = Offset(if (rtl) full - t.size.width else 0f, (y - t.size.height / 2f).coerceAtLeast(0f)))
                }
            }
            val slot = w / n
            fun x0(i: Int) = plot0 + if (rtl) (n - 1 - i) * slot else i * slot
            val r = CornerRadius(Astryx.barRadius.toPx())
            fun bar(col: Color, left: Float, topY: Float, bw: Float, bh: Float, round: Boolean) {
                if (bh <= 0f) return
                val path = Path().apply {
                    addRoundRect(RoundRect(Rect(left, topY, left + bw, topY + bh), topLeft = if (round) r else CornerRadius.Zero, topRight = if (round) r else CornerRadius.Zero))
                }
                drawPath(path, col)
            }
            when (kind) {
                "bar" -> for (i in 0 until n) {
                    if (stacked) {
                        var base = h
                        val lastShown = series.indexOfLast { it.values.getOrElse(i) { 0.0 } > 0.0 }
                        series.forEachIndexed { si, s ->
                            val v = s.values.getOrElse(i) { 0.0 }.coerceAtLeast(0.0)
                            val bh = (v / hi * h).toFloat()
                            bar(colors[si % colors.size], x0(i) + slot * 0.2f, base - bh, slot * 0.6f, bh, round = si == lastShown)
                            base -= bh
                        }
                    } else {
                        val bw = slot * 0.7f / series.size
                        series.forEachIndexed { si, s ->
                            val v = s.values.getOrElse(i) { 0.0 }.coerceAtLeast(0.0)
                            val bh = (v / hi * h).toFloat()
                            val k = if (rtl) series.size - 1 - si else si
                            bar(colors[si % colors.size], x0(i) + slot * 0.15f + k * bw, h - bh, bw * 0.9f, bh, round = true)
                        }
                    }
                }
                else -> series.forEachIndexed { si, s ->
                    val col = colors[si % colors.size]
                    val pts = s.values.mapIndexed { i, v -> Offset(x0(i) + slot / 2, (h - v.coerceAtLeast(0.0) / hi * h).toFloat()) }
                    val line = Path().apply { pts.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
                    if (kind == "area" && pts.size > 1) {
                        val fill = Path().apply { addPath(line); lineTo(pts.last().x, h); lineTo(pts.first().x, h); close() }
                        drawPath(fill, col.copy(alpha = 0.18f))
                    }
                    drawPath(line, col, style = Stroke(width = 2.5.dp.toPx()))
                    pts.forEach { drawCircle(col, 3.dp.toPx(), it) }
                }
            }
        }
        val density = androidx.compose.ui.platform.LocalDensity.current
        val gutterDp = with(density) { ((1..3).maxOf { k -> measurer.measure(com.jarves.mh.outlaw.genui.OpenUi.numText(step * k), axisStyle).size.width }).toDp() } + 6.dp
        Row(Modifier.fillMaxWidth().padding(top = 4.dp).padding(start = gutterDp)) {
            for (i in 0 until n) Text(
                labels.getOrElse(i) { "" }, style = IosType.caption2, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
            )
        }
    }
}

/** The smallest of 1, 2, 2.5, 5 × 10ⁿ at or above [raw] (a tick step people read at a glance). */
internal fun niceStep(raw: Double): Double {
    if (raw <= 0.0 || raw.isNaN() || raw.isInfinite()) return 1.0
    val mag = Math.pow(10.0, Math.floor(Math.log10(raw)))
    return listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * mag >= raw - 1e-9 } * mag
}

/** Astryx Table, density « balanced », dividers « rows »: 36 dp rows (block 8, inline 12) with a hairline between them,
 *  a 60 dp floor per column, numbers end-aligned in tabular figures, a Tag cell drawn as a tag. */
@Composable
internal fun A2uiTable(props: JSONObject) {
    val c = OutlawTheme.colors
    val cols = props.optJSONArray("columns")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
    if (cols.isEmpty()) return
    val rows = cols.maxOf { it.optJSONArray("cells")?.length() ?: 0 }
    val shown = minOf(rows, TABLE_ROWS_SHOWN)
    val line = c.border
    val tnum = TextStyle(fontFeatureSettings = "tnum")
    Column(Modifier.fillMaxWidth().testTag(A2UI_TABLE_TAG)) {
        Row(
            Modifier.fillMaxWidth().drawBehind {
                val rh = Astryx.rowHeight.toPx()
                for (k in 1..shown) drawLine(line, Offset(0f, rh * k), Offset(size.width, rh * k), strokeWidth = 1f)
            }.horizontalScroll(rememberScrollState()),
        ) {
            cols.forEachIndexed { ci, col ->
                val numeric = col.optBoolean("numeric")
                val cells = col.optJSONArray("cells")
                Column(
                    Modifier.widthIn(min = Astryx.columnFloor)
                        .padding(start = if (ci == 0) 0.dp else Astryx.cellPadInline, end = if (ci < cols.lastIndex) Astryx.cellPadInline else 0.dp),
                    horizontalAlignment = if (numeric) Alignment.End else Alignment.Start,
                ) {
                    Box(Modifier.height(Astryx.rowHeight), contentAlignment = Alignment.CenterStart) {
                        Text(col.optString("label"), style = IosType.footnote.copy(fontWeight = FontWeight.SemiBold, textDirection = TextDirection.Content), color = c.textSecondary, maxLines = 1)
                    }
                    for (i in 0 until shown) Box(Modifier.height(Astryx.rowHeight), contentAlignment = Alignment.CenterStart) {
                        val cell = cells?.opt(i)
                        if (cell is JSONObject && cell.has("tag")) A2uiTag(JSONObject().put("text", cell.optString("tag")).put("variant", cell.optString("variant")))
                        else Text(
                            if (cell == null || cell == JSONObject.NULL) "" else cell.toString(),
                            style = IosType.callout.merge(if (numeric) tnum else TextStyle()).copy(textDirection = TextDirection.Content),
                            color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (rows > shown) Text(pluralStringResource(R.plurals.v026_table_more, rows - shown, rows - shown), style = IosType.footnote, color = c.textSecondary, modifier = Modifier.padding(top = Astryx.space2))
    }
}

/** Past this many choices a filter is a field with a menu (Astryx Selector); up to it, pills side by side (SegmentedControl). */
const val SELECT_PILLS_MAX = 5
const val A2UI_SELECT_FIELD_TAG = "v026-a2ui-select-field"

/**
 * A filter (Astryx Selector / SegmentedControl): a visible label, the picked option is the state the dashboard reads
 * ([onPick]). Pills: the picked one filled with the accent, the others a hairline outline; 36 dp visible, 48 dp target,
 * a focus ring. More than [SELECT_PILLS_MAX] choices: a field showing the choice (or the placeholder) and a menu.
 */
@Composable
internal fun A2uiSelect(props: JSONObject, picked: String?, enabled: Boolean, onPick: (String) -> Unit) {
    val c = OutlawTheme.colors
    val options = props.optJSONArray("options")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
    val label = props.optString("label")
    Column(verticalArrangement = Arrangement.spacedBy(Astryx.space1)) {
        if (label.isNotBlank()) Text(label, style = IosType.footnote.copy(textDirection = TextDirection.Content), color = c.textSecondary)
        if (options.size > SELECT_PILLS_MAX) {
            var open by remember { mutableStateOf(false) }
            val shown = options.firstOrNull { it.optString("value") == picked }?.let { it.optString("label", it.optString("value")) }
            Box {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = Astryx.target).astryxFocusRing(Astryx.radiusElement)
                        .clip(RoundedCornerShape(Astryx.radiusElement)).border(Astryx.hairline, c.borderStrong, RoundedCornerShape(Astryx.radiusElement))
                        .clickable(enabled = enabled, role = Role.Button) { open = true }
                        .padding(horizontal = Astryx.space3).testTag(A2UI_SELECT_FIELD_TAG),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        shown ?: props.optString("placeholder").ifBlank { label },
                        style = IosType.callout.copy(textDirection = TextDirection.Content), color = if (shown != null) c.textPrimary else c.textTertiary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.Rounded.KeyboardArrowDown, null, tint = c.textSecondary, modifier = Modifier.size(20.dp))
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    options.forEach { o ->
                        val v = o.optString("value")
                        DropdownMenuItem(
                            text = { Text(o.optString("label", v), style = IosType.callout.copy(fontWeight = if (v == picked) FontWeight.SemiBold else FontWeight.Normal)) },
                            onClick = { open = false; onPick(v) },
                            modifier = Modifier.testTag(A2UI_SELECT_TAG + v).semantics { selected = v == picked },
                        )
                    }
                }
            }
        } else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Astryx.space2)) {
            options.forEach { o ->
                val v = o.optString("value"); val on = v == picked
                val pill = RoundedCornerShape(50)
                Box(
                    Modifier.heightIn(min = Astryx.target).semantics { role = Role.Tab; selected = on }
                        .astryxFocusRing(Astryx.target / 2).clickable(enabled = enabled) { onPick(v) }.testTag(A2UI_SELECT_TAG + v),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.heightIn(min = Astryx.elementLg)
                            .clip(pill).background(if (on) c.accent else Color.Transparent)
                            .then(if (on) Modifier else Modifier.border(Astryx.hairline, c.borderStrong, pill))
                            .padding(horizontal = Astryx.space3),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            o.optString("label", v), style = IosType.subheadline.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, textDirection = TextDirection.Content),
                            color = when { !enabled -> c.textDisabled; on -> c.onAccent; else -> c.textPrimary },
                        )
                    }
                }
            }
        }
    }
}

const val A2UI_TAG_TAG = "v026-a2ui-tag"

/** Astryx Badge: 20 dp high, 8 dp inline, full radius, medium weight, one line; a muted wash of its status colour. */
@Composable
internal fun A2uiTag(props: JSONObject) {
    val c = OutlawTheme.colors
    val tint = statusTint(props.optString("variant"), neutral = c.textSecondary)
    Box(
        Modifier.heightIn(min = Astryx.badgeHeight).clip(RoundedCornerShape(50)).background(Astryx.muted(tint, c.isDark))
            .padding(horizontal = Astryx.badgePadInline).testTag(A2UI_TAG_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            props.optString("text"), style = IosType.footnote.copy(fontWeight = FontWeight.Medium, textDirection = TextDirection.Content),
            color = Astryx.onMuted(tint, c.isDark), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

const val A2UI_CALLOUT_GLYPH_TAG = "v026-a2ui-callout-glyph-"

/** Astryx Banner (card container): a muted status fill, radius 12, block 12 / inline 16, its status glyph, a short title. */
@Composable
internal fun A2uiCallout(props: JSONObject) {
    val c = OutlawTheme.colors
    val variant = props.optString("variant").let { if (it == "danger") "error" else it.ifBlank { "info" } }
    val tint = statusTint(variant, neutral = c.textSecondary)
    val glyph = when (variant) { "success" -> Icons.Rounded.CheckCircle; "warning" -> Icons.Rounded.Warning; "error" -> Icons.Rounded.Error; else -> Icons.Rounded.Info }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Astryx.radiusContainer)).background(Astryx.muted(tint, c.isDark))
            .padding(horizontal = Astryx.bannerPadInline, vertical = Astryx.bannerPadBlock),
        horizontalArrangement = Arrangement.spacedBy(Astryx.space2),
    ) {
        if (variant != "neutral") Icon(glyph, null, tint = Astryx.onMuted(tint, c.isDark), modifier = Modifier.size(20.dp).testTag(A2UI_CALLOUT_GLYPH_TAG + variant))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            props.optString("title").takeIf { it.isNotBlank() }?.let { Text(it, style = IosType.subheadline.copy(fontWeight = FontWeight.SemiBold, textDirection = TextDirection.Content), color = c.textPrimary) }
            props.optString("description").takeIf { it.isNotBlank() }?.let { Text(it, style = IosType.footnote.copy(textDirection = TextDirection.Content), color = c.textSecondary) }
        }
    }
}

@Composable
private fun statusTint(variant: String, neutral: Color): Color = OutlawTheme.colors.let { c ->
    when (variant) { "success" -> c.success; "warning" -> c.warning; "danger", "error" -> c.danger; "info" -> c.info; else -> neutral }
}

/**
 * Astryx Button variants on our capsule: « primary » the accent fill (one per dashboard), « secondary » a hairline
 * outline, « ghost » the accent text alone; 48 dp target, a focus ring; once one is sent it shows ✓ and the rest rest.
 */
@Composable
internal fun A2uiButton(label: String, variant: String, sent: Boolean, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    val shape = RoundedCornerShape(22.dp)
    val filled = variant == "primary" && enabled
    Box(
        modifier.heightIn(min = Astryx.target).astryxFocusRing(22.dp).clip(shape)
            .background(if (filled) c.accent else Color.Transparent)
            .then(if (variant == "secondary" || variant == "primary" && !enabled) Modifier.border(Astryx.hairline, c.borderStrong, shape) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Astryx.space3, vertical = Astryx.space2),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (sent) "$label ✓" else label,
            style = IosType.callout.copy(fontWeight = FontWeight.SemiBold, textDirection = TextDirection.Content),
            color = when { filled -> c.onAccent; !enabled && !sent -> c.textDisabled; variant == "ghost" -> c.accentText; else -> c.textPrimary },
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}
