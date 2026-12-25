package com.jarves.mh.ui.smartui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.outlaw.smartui.SmartUi
import com.jarves.mh.outlaw.smartui.SmartUiMore
import com.jarves.mh.ui.design.CodeTextStyle
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType

/**
 * OUTLAW 0.2.2 C: the smart-UI parts drawn after ChatGPT / Claude / Gemini mobile — shared tokens ([SmartUiTokens]),
 * the option list (full-width rows, one tap; multi-select with « Valider (N) »), code with « Copier », an image grid,
 * a link preview, a progress bar, and the segmented / date / time form controls. Light, dark and RTL by the theme;
 * every target ≥ 48 dp; emerald only on the one action.
 */
internal object SmartUiTokens {
    val rowShape = RoundedCornerShape(14.dp)
    val tileShape = RoundedCornerShape(12.dp)
    val rowHeight = 52.dp
    val gap = 8.dp
}

/** The option list: one tap answers (single), or ticks and « Valider (N) » (multi). */
@Composable
internal fun OptionListBody(b: SmartUi.Buttons, answer: String?, onAnswer: ((String) -> Boolean)?, sent: (String) -> Unit) {
    val c = OutlawTheme.colors
    var done by rememberSaveable(b.id) { mutableStateOf(answer) }
    val picked = remember(b.id) { mutableStateListOf<String>() }
    val live = done == null && onAnswer != null
    Column(
        Modifier.fillMaxWidth().clip(SmartUiTokens.rowShape).border(0.5.dp, c.border, SmartUiTokens.rowShape).selectableGroup(),
    ) {
        b.options.forEachIndexed { i, o ->
            if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp).background(c.border))
            val single = SmartUi.answer(b, o)
            val on = if (b.multi) o.id in picked || (done != null && done!!.contains(o.label)) else done == single
            val rowMod = if (b.multi) Modifier.toggleable(value = on, enabled = live, role = Role.Checkbox) { v -> if (v) picked += o.id else picked -= o.id }
            else Modifier.selectable(selected = on, enabled = live, role = Role.Button) { send(onAnswer, single) { done = it; sent(it) } }
            Row(
                Modifier.fillMaxWidth().heightIn(min = SmartUiTokens.rowHeight).then(rowMod)
                    .background(if (on) c.accent.copy(alpha = if (c.isDark) 0.16f else 0.08f) else androidx.compose.ui.graphics.Color.Transparent)
                    .padding(horizontal = 16.dp).testTag(SMART_UI_OPTION_TAG)
                    .semantics { selected = on; if (!live) disabled() },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    o.label, style = OutlawType.bodyMedium.copy(fontWeight = if (on) FontWeight.W600 else FontWeight.Normal),
                    color = if (!live && !on) c.textSecondary else c.textPrimary, modifier = Modifier.weight(1f).padding(vertical = 12.dp),
                )
                if (b.multi) CheckMark(on) else if (on) Icon(OutlawIcons.Check, null, Modifier.size(18.dp), tint = c.accentText)
                else if (live) Icon(OutlawIcons.ChevronRight, null, Modifier.size(18.dp), tint = c.textTertiary)
            }
        }
    }
    if (b.multi && done == null) {
        val n = picked.size
        Button(
            onClick = { send(onAnswer, SmartUiMore.answer(b, b.options.filter { it.id in picked })) { done = it; sent(it) } },
            enabled = live && n > 0,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(SMART_UI_SEND_TAG),
            shape = RoundedCornerShape(24.dp),
            colors = ButtonDefaults.buttonColors(containerColor = c.send, contentColor = c.onSend, disabledContainerColor = c.surfaceOverlay, disabledContentColor = c.textSecondary),
        ) { Text(if (n > 0) stringResource(R.string.v022b_ui_validate_n, n) else (b.submit ?: stringResource(R.string.v022b_ui_validate)), style = OutlawType.labelLarge.copy(fontWeight = FontWeight.SemiBold)) }
    }
    if (done != null) SmartUiSentLine()
}

@Composable
private fun CheckMark(on: Boolean) {
    val c = OutlawTheme.colors
    Box(
        Modifier.size(22.dp).clip(RoundedCornerShape(7.dp))
            .background(if (on) c.send else androidx.compose.ui.graphics.Color.Transparent)
            .border(1.5.dp, if (on) c.send else c.textTertiary, RoundedCornerShape(7.dp)),
        contentAlignment = Alignment.Center,
    ) { if (on) Icon(OutlawIcons.Check, null, Modifier.size(14.dp), tint = c.onSend) }
}

@Composable
internal fun SmartUiSentLine() {
    val c = OutlawTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(OutlawIcons.Check, null, Modifier.size(16.dp), tint = c.textSecondary)
        Text(stringResource(R.string.b44_ui_sent), style = OutlawType.labelMedium, color = c.textSecondary)
    }
}

private fun send(onAnswer: ((String) -> Boolean)?, text: String, sent: (String) -> Unit) {
    if (onAnswer != null && onAnswer(text)) sent(text)
}

/** Code, left to right, monospace, horizontally scrollable, with « Copier » (then « Copié »). */
@Composable
internal fun CodeBody(b: SmartUiMore.Code) {
    val c = OutlawTheme.colors
    val clip = LocalClipboardManager.current
    var copied by remember(b.code) { mutableStateOf(false) }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(Modifier.fillMaxWidth().clip(SmartUiTokens.tileShape).background(c.codeBackground)) {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(b.language ?: "", style = OutlawType.labelMedium, color = c.textSecondary, modifier = Modifier.weight(1f))
                TextButton(
                    onClick = { clip.setText(AnnotatedString(b.code)); copied = true },
                    modifier = Modifier.heightIn(min = 48.dp).testTag(SMART_UI_COPY_TAG),
                ) {
                    Icon(if (copied) OutlawIcons.Check else OutlawIcons.Copy, null, Modifier.size(16.dp), tint = c.textSecondary)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(if (copied) R.string.v022b_ui_copied else R.string.v022b_ui_copy), style = OutlawType.labelMedium, color = c.textPrimary)
                }
            }
            Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, bottom = 12.dp)) {
                Text(b.code, style = CodeTextStyle.copy(fontSize = 12.5.sp, lineHeight = 18.sp, textDirection = TextDirection.Ltr), color = c.textPrimary, softWrap = false)
            }
        }
    }
}

/**
 * A 2- or 3-column grid of square tiles, captions under them. Only the remote pictures (https, loaded by Coil 3) are drawn
 * here: a local file the agent names is the turn's media, planned by TurnMediaRegistry with the rest (never the person's
 * own picture, never one the turn already showed) and drawn by the planned strip under the answer (0.2.2 B3).
 */
@Composable
internal fun ImagesBody(b: SmartUiMore.Images) {
    val c = OutlawTheme.colors
    val remote = b.images.filter { SmartUiMore.isRemote(it.src) }
    if (remote.isEmpty()) return
    val cols = if (remote.size <= 4) 2 else 3
    Column(verticalArrangement = Arrangement.spacedBy(SmartUiTokens.gap)) {
        remote.chunked(cols).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(SmartUiTokens.gap)) {
                row.forEach { img ->
                    Column(Modifier.weight(1f)) {
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(1f).clip(SmartUiTokens.tileShape).background(c.surfaceOverlay)
                                .semantics { contentDescription = img.caption ?: (SmartUiMore.hostOf(img.src) ?: "image") },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(androidx.compose.material.icons.Icons.Outlined.Image, null, Modifier.size(22.dp), tint = c.textTertiary)
                            coil3.compose.AsyncImage(model = img.src, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        }
                        img.caption?.let { Text(it, style = OutlawType.labelMedium, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp)) }
                    }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** A link preview: the site's letter, the title, the site and a line of description; a tap opens it. */
@Composable
internal fun LinkBody(b: SmartUiMore.Link) {
    val c = OutlawTheme.colors
    val uri = LocalUriHandler.current
    Row(
        Modifier.fillMaxWidth().clip(SmartUiTokens.tileShape).border(0.5.dp, c.border, SmartUiTokens.tileShape)
            .clickable(role = Role.Button) { runCatching { uri.openUri(b.url) } }.heightIn(min = 64.dp).padding(12.dp)
            .testTag(SMART_UI_LINK_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(c.surfaceOverlay), contentAlignment = Alignment.Center) {
            Text(b.site.take(1).uppercase(), style = OutlawType.titleSmall.copy(fontWeight = FontWeight.W700), color = c.textPrimary)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(b.title ?: b.site, style = OutlawType.bodyMedium.copy(fontWeight = FontWeight.W600), color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            b.description?.let { Text(it, style = OutlawType.bodySmall, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            Text(b.site, style = OutlawType.labelMedium.copy(textDirection = TextDirection.ContentOrLtr), color = c.textTertiary, maxLines = 1)
        }
        Icon(OutlawIcons.ChevronRight, null, Modifier.size(18.dp), tint = c.textTertiary)
    }
}

/** A thin emerald bar with its label and percent (static: nothing moves, reduce-motion or not). */
@Composable
internal fun ProgressBody(b: SmartUiMore.Progress) {
    val c = OutlawTheme.colors
    val pct = Math.round(b.value * 100).toInt()
    Column(Modifier.semantics(mergeDescendants = true) { progressBarRangeInfo = ProgressBarRangeInfo(b.value.toFloat(), 0f..1f) }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(b.label ?: "", style = OutlawType.bodySmall, color = c.textPrimary, modifier = Modifier.weight(1f))
            Text(listOfNotNull(b.detail, "$pct %").joinToString(com.jarves.mh.ui.design.joinSeparator()), style = OutlawType.labelMedium.copy(textDirection = TextDirection.Ltr), color = c.textSecondary)
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(c.surfaceOverlay)) {
            Box(Modifier.fillMaxWidth(b.value.toFloat()).height(6.dp).clip(RoundedCornerShape(3.dp)).background(c.accent))
        }
    }
}

/** A segmented control (2–4 short options): one rounded track, the picked one raised. */
@Composable
internal fun SegmentedField(label: String, options: List<String>, value: String, enabled: Boolean, onPick: (String) -> Unit) {
    val c = OutlawTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = OutlawType.labelMedium, color = c.textSecondary)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.surfaceOverlay).padding(3.dp).selectableGroup()) {
            options.forEach { o ->
                val on = o == value
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (on) c.surfaceRaised else androidx.compose.ui.graphics.Color.Transparent)
                        .selectable(selected = on, enabled = enabled, role = Role.RadioButton) { onPick(o) }.testTag(SMART_UI_SEGMENT_TAG),
                    contentAlignment = Alignment.Center,
                ) { Text(o, style = OutlawType.labelLarge.copy(fontWeight = if (on) FontWeight.W600 else FontWeight.Normal), color = if (on) c.textPrimary else c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

/** A date (YYYY-MM-DD) or time (HH:MM) field: a row that opens the system picker; the value shows in the person's locale. */
@Composable
internal fun DateTimeField(label: String, style: String, value: String, enabled: Boolean, onPick: (String) -> Unit) {
    val c = OutlawTheme.colors
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val shown = SmartUiDates.display(style, value, androidx.compose.ui.platform.LocalConfiguration.current.locales[0])
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(12.dp)).background(c.surfaceOverlay)
            .clickable(enabled = enabled, role = Role.Button) {
                val now = java.util.Calendar.getInstance()
                if (style == "date") {
                    val (y, m, d) = SmartUiDates.ymd(value) ?: Triple(now.get(java.util.Calendar.YEAR), now.get(java.util.Calendar.MONTH) + 1, now.get(java.util.Calendar.DAY_OF_MONTH))
                    android.app.DatePickerDialog(ctx, { _, yy, mm, dd -> onPick(String.format(java.util.Locale.ROOT, "%04d-%02d-%02d", yy, mm + 1, dd)) }, y, m - 1, d).show()
                } else {
                    val (h, mi) = SmartUiDates.hm(value) ?: (now.get(java.util.Calendar.HOUR_OF_DAY) to now.get(java.util.Calendar.MINUTE))
                    android.app.TimePickerDialog(ctx, { _, hh, mm -> onPick(String.format(java.util.Locale.ROOT, "%02d:%02d", hh, mm)) }, h, mi, android.text.format.DateFormat.is24HourFormat(ctx)).show()
                }
            }
            .padding(horizontal = 14.dp).testTag(SMART_UI_FIELD_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = OutlawType.labelMedium, color = c.textSecondary)
            Text(shown ?: stringResource(if (style == "date") R.string.v022b_ui_pick_date else R.string.v022b_ui_pick_time), style = OutlawType.bodyMedium, color = if (shown == null) c.textTertiary else c.textPrimary)
        }
        Icon(if (style == "date") androidx.compose.material.icons.Icons.Outlined.CalendarMonth else OutlawIcons.Clock, null, Modifier.size(18.dp), tint = c.textSecondary)
    }
}

/** Pure date / time helpers for the form (unit-tested). */
object SmartUiDates {
    fun ymd(v: String): Triple<Int, Int, Int>? = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$").find(v.trim())?.destructured?.let { (y, m, d) ->
        Triple(y.toInt(), m.toInt(), d.toInt()).takeIf { it.second in 1..12 && it.third in 1..31 }
    }
    fun hm(v: String): Pair<Int, Int>? = Regex("^(\\d{1,2}):(\\d{2})$").find(v.trim())?.destructured?.let { (h, m) ->
        (h.toInt() to m.toInt()).takeIf { it.first in 0..23 && it.second in 0..59 }
    }
    fun display(style: String, v: String, locale: java.util.Locale?): String? = when (style) {
        "date" -> ymd(v)?.let { (y, m, d) ->
            java.time.LocalDate.of(y, m, d).format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(locale ?: java.util.Locale.ROOT))
        }
        "time" -> hm(v)?.let { (h, m) -> String.format(java.util.Locale.ROOT, "%02d:%02d", h, m) }
        else -> null
    }
}

internal const val SMART_UI_COPY_TAG = "smart_ui_copy"
internal const val SMART_UI_LINK_TAG = "smart_ui_link"
internal const val SMART_UI_SEGMENT_TAG = "smart_ui_segment"
