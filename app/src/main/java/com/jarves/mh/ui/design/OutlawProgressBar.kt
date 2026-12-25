package com.jarves.mh.ui.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.theme.OutlawTheme
import java.util.Locale
import kotlin.math.roundToInt

/**
 * DRFIX MUST 11 (DS-T E6): one determinate bar. A neutral rounded track and a state-tinted fill, with no end « stop »
 * dot and no gap (Material 3's LinearProgressIndicator drew an amber dot at the end of a brown track). Fills from the
 * start edge (right to left in Arabic). TalkBack reads it as a progress bar.
 */
@Composable
fun OutlawProgressBar(fraction: Float, fill: Color, modifier: Modifier = Modifier) {
    val track = OutlawTheme.colors.border
    val f = progressFill(fraction)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(
        modifier
            .fillMaxWidth()
            .height(PROGRESS_BAR_HEIGHT)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(f, 0f..1f) }
            .testTag(PROGRESS_BAR_TAG),
    ) {
        val r = CornerRadius(size.height / 2f)
        drawRoundRect(track, cornerRadius = r)
        if (f > 0f) {
            val w = size.width * f
            drawRoundRect(fill, topLeft = Offset(if (rtl) size.width - w else 0f, 0f), size = Size(w, size.height), cornerRadius = r)
        }
    }
}

val PROGRESS_BAR_HEIGHT = 4.dp

/**
 * DRFIX6 (DR-DRFIX N2): the ONE determinate progress block of the app — the Outlaw bar, then its caption on its own line
 * under it (« Installation · 42 % »). Engine install sheets, the engine page, updates and downloads all use it.
 */
@Composable
fun OutlawProgress(fraction: Float, caption: String, modifier: Modifier = Modifier, fill: Color = OutlawTheme.colors.accent) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(PROGRESS_CAPTION_GAP)) {
        OutlawProgressBar(fraction, fill = fill)
        Text(caption, style = MaterialTheme.typography.bodySmall, color = OutlawTheme.colors.textSecondary)
    }
}

val PROGRESS_CAPTION_GAP = 6.dp
const val PROGRESS_BAR_TAG = "outlaw_progress_bar"

/** The fill fraction actually drawn (NaN or out of range becomes 0..1). */
fun progressFill(fraction: Float): Float = if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)

/**
 * « 41 % · 88 Mo sur 212 Mo »: the percent in the locale's own format (French puts a narrow space before %), then the
 * bytes, joined by [separator] (DRFIX12: the localized R.string.ui_join_sep, see localizedProgressCaption; Arabic « — »).
 */
fun progressCaption(fraction: Float, bytes: String, separator: String, locale: Locale): String =
    localizedPercent((progressFill(fraction) * 100f).roundToInt(), locale) + separator + bytes
