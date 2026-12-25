package com.jarves.mh.ui.v021.viewer

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

enum class ChartType { BAR, LINE, PIE }

/** n°24: one small chart the agent wrote as an ```outlaw-chart``` block (already checked by [OutlawCharts.parse]). */
data class ChartSpec(
    val type: ChartType,
    val title: String,
    val labels: List<String>,
    val values: List<Double>,
    val unit: String = "",
)

/**
 * n°24: small charts in replies, drawn natively (Compose Canvas: no network, no script). The agent writes
 * ```outlaw-chart {"type":"bar","title":"…","labels":[…],"values":[…],"unit":"€"}```; a block that does not parse stays
 * a code box, as before.
 */
object OutlawCharts {
    const val LANG = "outlaw-chart"
    const val MAX_POINTS = 24
    const val MAX_SLICES = 8
    private const val MAX_LABEL = 24
    private const val MAX_TITLE = 80
    private const val MAX_UNIT = 8

    /** The three lines the parent puts in the Antigravity prompt (English, like the rest of the prompt). */
    const val AGENT_PROMPT: String =
        "When numbers read better as a small chart, write a fenced block with the language outlaw-chart holding one JSON object: " +
            "{\"type\":\"bar\"|\"line\"|\"pie\",\"title\":\"...\",\"labels\":[\"...\"],\"values\":[1.5,2],\"unit\":\"...\"} (unit optional).\n" +
            "Same number of labels and values, numbers only in values, at most 24 points (8 slices for a pie, no negative slice); Outlaw draws it in the reply.\n" +
            "Use it only when it makes the answer clearer, and still give the key figure in a sentence."

    fun parse(code: String): ChartSpec? = runCatching {
        val o = org.json.JSONObject(code.trim())
        val type = when (o.optString("type").trim().lowercase()) {
            "bar", "bars", "column" -> ChartType.BAR
            "line" -> ChartType.LINE
            "pie", "donut" -> ChartType.PIE
            else -> return null
        }
        val labels = o.optJSONArray("labels") ?: return null
        val values = o.optJSONArray("values") ?: return null
        val n = labels.length()
        if (n == 0 || n != values.length()) return null
        if (n > (if (type == ChartType.PIE) MAX_SLICES else MAX_POINTS)) return null
        val ls = (0 until n).map { i -> if (labels.isNull(i)) "" else labels.get(i).toString().trim().take(MAX_LABEL) }
        val vs = (0 until n).map { i -> (values.get(i) as? Number)?.toDouble() ?: return null }
        if (vs.any { !it.isFinite() }) return null
        if (type == ChartType.PIE && (vs.any { it < 0.0 } || vs.sum() <= 0.0)) return null
        fun text(key: String, cap: Int) = if (o.isNull(key)) "" else o.optString(key).trim().take(cap)
        ChartSpec(type, text("title", MAX_TITLE), ls, vs, text("unit", MAX_UNIT))
    }.getOrNull()

    /** A value as people read it in [locale] (at most two decimals), with the unit after a non-breaking space. */
    fun format(value: Double, unit: String, locale: Locale): String {
        val nf = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = if (abs(value) >= 100) 0 else 2 }
        val n = nf.format(value)
        return if (unit.isEmpty()) n else "$n\u00A0$unit"
    }

    /** « Lun 12 €, Mar 18 € » — what TalkBack reads after the title. */
    fun valuesSentence(spec: ChartSpec, locale: Locale): String =
        spec.labels.zip(spec.values).joinToString(", ") { (l, v) -> (if (l.isEmpty()) "" else "$l ") + format(v, spec.unit, locale) }

    /** « 62 % » in French, « ٦٢٪ » in Arabic. */
    fun percent(p: Int, locale: Locale): String = NumberFormat.getPercentInstance(locale).format(p / 100.0)

    fun percents(values: List<Double>): List<Int> {
        val total = values.sum().takeIf { it > 0 } ?: return values.map { 0 }
        return values.map { Math.round(it / total * 100).toInt() }
    }
}

/** The person's language as the app shows it (numbers in the chart follow it). */
@Composable
internal fun chartLocale(): Locale = androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()

@Composable
internal fun chartTypeLabel(type: ChartType): String = stringResource(
    when (type) {
        ChartType.BAR -> R.string.v021v_chart_bar
        ChartType.LINE -> R.string.v021v_chart_line
        ChartType.PIE -> R.string.v021v_chart_pie
    },
)

/** TalkBack: « Graphique en barres : Ventes de la semaine. Lun 12 €, Mar 18 € ». */
@Composable
fun chartDescription(spec: ChartSpec): String {
    val type = chartTypeLabel(spec.type)
    val values = OutlawCharts.valuesSentence(spec, chartLocale())
    return stringResource(R.string.v021v_chart_a11y, type, spec.title.ifEmpty { type }, values)
}

/** The neutral slices after the emerald ones (a pie of more than three parts). */
@Composable
private fun slicePalette(): List<Color> {
    val c = OutlawTheme.colors
    return listOf(c.accent, c.accent.copy(alpha = 0.62f), c.accent.copy(alpha = 0.34f), c.textSecondary, c.textTertiary, c.borderStrong, c.textDisabled, c.border)
}

const val V021V_CHART_CARD_TAG = "v021v_chart_card"

/** The chart in the reply: a quiet card (title, the drawing; a pie lists its parts). Tap opens it full screen. */
@Composable
fun ChartCard(spec: ChartSpec, onOpen: (() -> Unit)?, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val description = chartDescription(spec)
    val openLabel = stringResource(R.string.v021v_chart_open)
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.border, shape)
            .then(if (onOpen != null) Modifier.clickable(onClickLabel = openLabel, role = Role.Button, onClick = onOpen) else Modifier)
            .testTag(V021V_CHART_CARD_TAG)
            .clearAndSetSemantics {
                contentDescription = description
                if (onOpen != null) { role = Role.Button; onClick(openLabel) { onOpen(); true } }
            }
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                spec.title.ifEmpty { chartTypeLabel(spec.type) },
                style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.W600),
                color = c.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (onOpen != null) Icon(OutlawIcons.ChevronRight, null, Modifier.size(18.dp), tint = c.textTertiary)
        }
        Spacer(Modifier.height(10.dp))
        if (spec.type == ChartType.PIE) PieWithLegend(spec, donut = 112.dp) else ChartPlot(spec, Modifier.fillMaxWidth().height(156.dp), large = false)
    }
}

/** Full screen (n°24 « tap → plein écran »): the drawing bigger, then every value on its own line. */
@Composable
fun ChartViewerBody(spec: ChartSpec, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val locale = chartLocale()
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Text(
            chartTypeLabel(spec.type),
            style = TextStyle(fontSize = 13.sp, lineHeight = 17.sp),
            color = c.textSecondary,
        )
        Spacer(Modifier.height(16.dp))
        if (spec.type == ChartType.PIE) {
            PieWithLegend(spec, donut = 200.dp)
        } else {
            ChartPlot(spec, Modifier.fillMaxWidth().height(260.dp), large = true)
            Spacer(Modifier.height(20.dp))
            spec.labels.zip(spec.values).forEachIndexed { i, (l, v) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(l, style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp), color = c.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(OutlawCharts.format(v, spec.unit, locale), style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.W600), color = c.textPrimary)
                }
                if (i < spec.values.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(c.border))
            }
        }
    }
}

/** Bars or a line on hairline guides; values above the points when they fit, labels under (one in N when crowded). */
@Composable
fun ChartPlot(spec: ChartSpec, modifier: Modifier, large: Boolean) {
    val c = OutlawTheme.colors
    val measurer = rememberTextMeasurer()
    val locale = chartLocale()
    val labelStyle = TextStyle(fontSize = if (large) 12.sp else 11.sp, lineHeight = 14.sp, color = c.textSecondary)
    val valueStyle = labelStyle.copy(color = c.textPrimary, fontWeight = FontWeight.W600)
    val accent = c.accent
    val guide = c.border
    val background = c.surface
    val formatted = remember(spec, locale) { spec.values.map { OutlawCharts.format(it, "", locale) } }
    // The drawing is data: left to right in every language (numbers and time read that way in the charts people know).
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Canvas(modifier) {
            val n = spec.values.size
            val lo = min(0.0, spec.values.min())
            val hiRaw = max(0.0, spec.values.max())
            val hi = if (hiRaw == lo) lo + 1.0 else hiRaw
            val lineH = measurer.measure("0", labelStyle).size.height.toFloat()
            val top = lineH + 6.dp.toPx()
            val bottom = size.height - lineH - 8.dp.toPx()
            val plotH = (bottom - top).coerceAtLeast(1f)
            fun y(v: Double): Float = bottom - ((v - lo) / (hi - lo) * plotH).toFloat()
            val hair = 1.dp.toPx()
            for (g in listOf(lo, (lo + hi) / 2, hi)) drawLine(guide, Offset(0f, y(g)), Offset(size.width, y(g)), strokeWidth = hair)
            val slot = size.width / n
            val widest = spec.labels.maxOfOrNull { measurer.measure(it, labelStyle, maxLines = 1).size.width } ?: 0
            val stride = max(1, ceil((widest + 6.dp.toPx()) / slot).toInt())
            val showValues = formatted.maxOf { measurer.measure(it, valueStyle).size.width } + 4.dp.toPx() <= slot
            fun cx(i: Int) = slot * (i + 0.5f)
            when (spec.type) {
                ChartType.BAR -> {
                    val barW = min(slot * 0.62f, 36.dp.toPx())
                    val radius = CornerRadius(min(5.dp.toPx(), barW / 3), min(5.dp.toPx(), barW / 3))
                    spec.values.forEachIndexed { i, v ->
                        val yTop = min(y(v), y(0.0))
                        val h = max(abs(y(v) - y(0.0)), hair)
                        drawRoundRect(accent, Offset(cx(i) - barW / 2, yTop), Size(barW, h), radius)
                    }
                }
                ChartType.LINE -> {
                    val path = Path()
                    val area = Path()
                    spec.values.forEachIndexed { i, v ->
                        if (i == 0) { path.moveTo(cx(i), y(v)); area.moveTo(cx(i), y(0.0)); area.lineTo(cx(i), y(v)) } else { path.lineTo(cx(i), y(v)); area.lineTo(cx(i), y(v)) }
                    }
                    area.lineTo(cx(n - 1), y(0.0)); area.close()
                    drawPath(area, accent.copy(alpha = 0.10f))
                    drawPath(path, accent, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    spec.values.forEachIndexed { i, v ->
                        drawCircle(accent, 4.dp.toPx(), Offset(cx(i), y(v)))
                        drawCircle(background, 2.dp.toPx(), Offset(cx(i), y(v)))
                    }
                }
                ChartType.PIE -> Unit
            }
            if (showValues) spec.values.forEachIndexed { i, v ->
                val t = measurer.measure(formatted[i], valueStyle, maxLines = 1)
                val yy = if (v >= 0) y(v) - t.size.height - 3.dp.toPx() else y(v) + 3.dp.toPx()
                drawText(t, topLeft = Offset(cx(i) - t.size.width / 2f, yy.coerceIn(0f, size.height - t.size.height)))
            }
            for (i in 0 until n step stride) {
                val t = measurer.measure(spec.labels[i], labelStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = max(1, (slot * stride - 4.dp.toPx()).toInt())))
                val x = (cx(i) - t.size.width / 2f).coerceIn(0f, size.width - t.size.width)
                drawText(t, topLeft = Offset(x, size.height - t.size.height))
            }
        }
    }
}

/** A ring (emerald first, then quieter shades and greys) and its parts listed with their share. */
@Composable
internal fun PieWithLegend(spec: ChartSpec, donut: androidx.compose.ui.unit.Dp) {
    val c = OutlawTheme.colors
    val palette = slicePalette()
    val gap = c.surface
    val locale = chartLocale()
    val percents = OutlawCharts.percents(spec.values)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(donut)) {
            val total = spec.values.sum()
            val stroke = size.minDimension * 0.22f
            val inset = stroke / 2
            var start = -90f
            spec.values.forEachIndexed { i, v ->
                val sweep = (v / total * 360.0).toFloat()
                drawArc(palette[i % palette.size], start, sweep, false, Offset(inset, inset), Size(size.width - stroke, size.height - stroke), style = Stroke(stroke))
                start += sweep
            }
            if (spec.values.count { it > 0 } > 1) {
                start = -90f
                spec.values.forEach { v ->
                    val sweep = (v / total * 360.0).toFloat()
                    drawArc(gap, start - 0.8f, 1.6f, false, Offset(inset, inset), Size(size.width - stroke, size.height - stroke), style = Stroke(stroke + 2f))
                    start += sweep
                }
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            spec.labels.forEachIndexed { i, l ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(palette[i % palette.size]))
                    Spacer(Modifier.width(8.dp))
                    Text(l, style = TextStyle(fontSize = 13.sp, lineHeight = 17.sp), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        OutlawCharts.format(spec.values[i], spec.unit, locale) + "  " + OutlawCharts.percent(percents[i], locale),
                        style = TextStyle(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.W600),
                        color = c.textSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
