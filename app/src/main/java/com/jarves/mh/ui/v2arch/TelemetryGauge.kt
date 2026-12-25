package com.jarves.mh.ui.v2arch

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.joinSeparator
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.motion.OutlawSprings
import com.jarves.mh.ui.motion.motionSpec
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.v2arch.telemetry.TelemetryPill
import com.jarves.mh.v2arch.telemetry.TelemetrySnapshot
import java.util.Locale

const val TELEMETRY_GAUGE_TAG = "v2_telemetry_gauge"

/**
 * 2.0 item 2: the context-window ring + tok/s capsule for the chat header / model pill. Token-based colours only, so the
 * shared design restyle (Liquid Glass) re-skins it. The ring turns amber at 80 % (Outlaw compacts there) and coral at 95 %.
 * [showTokens] adds « 12,3 k entrée · 840 sortie » for the expanded pill.
 *
 * Guest 2026-10-26: only reported numbers ([TelemetryPill]). No report → no ring and no %; no measured rate → no tok/s;
 * nothing real → nothing drawn. Estimated token counts are never shown. Numbers stay an LTR island in every locale.
 * [onClick] (Antigravity: agy's own /usage sheet) makes the capsule a button labelled [onClickLabel].
 */
@Composable
fun TelemetryGauge(
    snapshot: TelemetrySnapshot?,
    modifier: Modifier = Modifier,
    showTokens: Boolean = false,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
) {
    val pill = TelemetryPill.of(snapshot)
    val c = OutlawTheme.colors
    val shape = ContinuousCornerShape(14.dp)
    if (!pill.visible || snapshot == null) {
        // Nothing real to show: no pill, except where a tap has somewhere real to go (agy's /usage) — a gauge glyph, no number.
        if (onClick != null) {
            val label = onClickLabel.orEmpty()
            Row(
                modifier
                    .testTag(TELEMETRY_GAUGE_TAG)
                    .minimumInteractiveComponentSize()
                    .clip(shape)
                    .clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
                    .clearAndSetSemantics { contentDescription = label; role = Role.Button }
                    .height(28.dp)
                    .background(c.surfaceRaised, shape)
                    .border(0.5.dp, c.border, shape)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(OutlawIcons.Gauge, null, Modifier.size(16.dp), tint = c.textSecondary)
            }
        }
        return
    }
    val fraction = pill.fraction ?: 0f
    val shown by animateFloatAsState(fraction, animationSpec = motionSpec(OutlawSprings.width, LocalReducedMotion.current), label = "ctx")
    val locale = LocalConfiguration.current.locales[0]
    val ringColor = when {
        fraction >= 0.95f -> c.danger
        fraction >= 0.80f -> c.warning
        else -> c.accent
    }
    val percentText = pill.percent?.let { p ->
        if (pill.belowOne) stringResource(R.string.v2_ctx_below_one) else stringResource(R.string.v2_ctx_percent, p)
    }
    val rateText = pill.tokensPerSecond?.let { TelemetryFormat.rate(it, locale) }
    // B4.4 gap #5: the session's cost where the engine or the price table gave one (never for a subscription).
    val costText = snapshot.costMicros?.takeIf { showTokens && !snapshot.estimated }?.let { TelemetryFormat.usd(it, locale) }
    val cd = listOfNotNull(
        percentText?.let { stringResource(R.string.v2_gauge_cd_ctx, it) },
        rateText?.let { stringResource(R.string.v2_gauge_cd_rate, it) },
        costText?.let { stringResource(R.string.b44_gauge_cd_cost, it) },
    ).joinToString(", ")
    val tap = if (onClick != null) {
        Modifier.minimumInteractiveComponentSize().clip(shape).clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
    } else Modifier
    Row(
        modifier
            .testTag(TELEMETRY_GAUGE_TAG)
            .then(tap)
            .clearAndSetSemantics { contentDescription = cd; if (onClick != null) role = Role.Button }
            .height(28.dp)
            .background(c.surfaceRaised, shape)
            .border(0.5.dp, c.border, shape)
            .padding(start = if (percentText != null) 5.dp else 10.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (percentText != null) {
            ContextRing(shown, ringColor, c.border)
            Text(ltrIsland(percentText), style = IosType.caption2, color = c.textPrimary, maxLines = 1)
        }
        // Design review SHOULD 18: with the cost in the pill, the speed gives way (TalkBack still reads it), so the pill
        // fits a 360 dp screen.
        if (rateText != null && costText == null) {
            if (percentText != null) Text(joinSeparator().trim(), style = IosType.caption1, color = c.textTertiary)
            Text(ltrIsland(stringResource(R.string.v2_tok_s, rateText)), style = IosType.caption1, color = c.textSecondary, maxLines = 1)
        }
        if (showTokens && !snapshot.estimated) {
            Text(joinSeparator().trim(), style = IosType.caption1, color = c.textTertiary)
            Text(
                ltrIsland(stringResource(R.string.v2_tokens_in_out, TelemetryFormat.tokens(snapshot.inputTokens, locale), TelemetryFormat.tokens(snapshot.outputTokens, locale))),
                style = IosType.caption1,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (costText != null) {
            Text(joinSeparator().trim(), style = IosType.caption1, color = c.textTertiary)
            Text(ltrIsland(costText), style = IosType.caption1, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A left-to-right island (LRI … PDI): « <1 % » and « 78 tok/s » read the same way in Arabic. */
internal fun ltrIsland(text: String): String = "\u2066$text\u2069"

@Composable
private fun ContextRing(fraction: Float, color: Color, track: Color) {
    Canvas(Modifier.size(18.dp)) {
        val w = 2.5.dp.toPx()
        val inset = w / 2
        val arcSize = Size(size.width - w, size.height - w)
        drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(w))
        // A real report under 1 % still draws a sliver (the label says « <1 % »); no report never reaches here.
        if (fraction > 0f) {
            drawArc(color, -90f, 360f * fraction.coerceIn(0.02f, 1f), false, Offset(inset, inset), arcSize, style = Stroke(w, cap = StrokeCap.Round))
        }
    }
}

/** Number formats of the gauge (locale decimal separator, compact thousands). */
object TelemetryFormat {
    fun rate(tps: Double, locale: Locale): String = when {
        tps <= 0.0 -> "0"
        tps < 10.0 -> String.format(locale, "%.1f", tps)
        else -> String.format(locale, "%d", tps.toLong())
    }

    /** B4.4 gap #5: micro-dollars as US dollars in [locale]'s format (2 decimals; 4 below one cent so a cheap turn is not « 0 »). */
    fun usd(micros: Long, locale: Locale): String {
        val f = java.text.NumberFormat.getCurrencyInstance(locale)
        f.currency = java.util.Currency.getInstance("USD")
        f.minimumFractionDigits = 2
        f.maximumFractionDigits = if (micros in 1 until 10_000) 4 else 2
        return f.format(micros / 1_000_000.0)
    }

    fun tokens(n: Long, locale: Locale): String = when {
        n < 1_000 -> n.toString()
        n < 1_000_000 -> String.format(locale, "%.1f", n / 1_000.0).removeSuffix("0").removeSuffix(".").removeSuffix(",") + "k"
        else -> String.format(locale, "%.2f", n / 1_000_000.0) + "M"
    }
}
