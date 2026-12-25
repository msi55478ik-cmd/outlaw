@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.jarves.mh.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.ui.draw.shadow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.AppTextSize
import com.jarves.mh.ui.theme.AppThemeMode
import com.jarves.mh.ui.theme.OutlawTheme
import kotlin.math.roundToInt

/*
 * 2.0.0-beta2 (Guest 2026-10-25 08:21Z « refait celle des paramètres, elle ne fait pas pro »): Réglages › Apparence the
 * iOS way — three small phone previews for the theme, the text size as a slider between a small and a large « A », and
 * « Effets de verre » as one inline picker row (its rule said once, in the section footer).
 */

const val THEME_PICKER_TAG = "v2b2-theme-picker"
const val TEXT_SIZE_SLIDER_TAG = "v2b2-text-size"

/** Auto · Clair · Sombre as three phone previews, the chosen one ringed in the accent, a round check under each. */
@Composable
fun ThemePreviewPicker(selected: AppThemeMode, onSelect: (AppThemeMode) -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    // 0.1.1: the one action colour (emerald), amber only for warnings.
    val selBlue = c.accent
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp).testTag(THEME_PICKER_TAG),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        listOf(AppThemeMode.SYSTEM, AppThemeMode.LIGHT, AppThemeMode.DARK).forEach { mode ->
            val sel = mode == selected
            val label = stringResource(
                when (mode) {
                    AppThemeMode.SYSTEM -> R.string.theme_system // 0.1.1 final (Guest): « Auto · Clair · Sombre »
                    AppThemeMode.LIGHT -> R.string.theme_light
                    AppThemeMode.DARK -> R.string.theme_dark
                },
            )
            Column(
                Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.RadioButton) { onSelect(mode) }
                    .semantics { this.selected = sel; contentDescription = label }
                    .padding(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(width = 64.dp, height = 112.dp)
                        .border(if (sel) 2.5.dp else 1.dp, if (sel) selBlue else c.border, ContinuousCornerShape(14.dp))
                        .padding(4.dp)
                        .clip(ContinuousCornerShape(11.dp)),
                ) {
                    when (mode) {
                        AppThemeMode.LIGHT -> PhonePreview(dark = false, Modifier.fillMaxSize())
                        AppThemeMode.DARK -> PhonePreview(dark = true, Modifier.fillMaxSize())
                        AppThemeMode.SYSTEM -> Row(Modifier.fillMaxSize()) {
                            PhonePreview(dark = false, Modifier.weight(1f).fillMaxSize(), half = 0)
                            PhonePreview(dark = true, Modifier.weight(1f).fillMaxSize(), half = 1)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(label, style = IosType.footnote, color = c.textPrimary, maxLines = 1)
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(if (sel) selBlue else Color.Transparent)
                        .border(if (sel) 0.dp else 1.5.dp, if (sel) Color.Transparent else c.textTertiary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { if (sel) Icon(OutlawIcons.Check, null, tint = c.onAccent, modifier = Modifier.size(14.dp)) }
            }
        }
    }
}

/** A tiny phone screen: a status line, a title bar, two chat bubbles. [half] 0/1 draws only the left/right half's bubbles. */
@Composable
private fun PhonePreview(dark: Boolean, modifier: Modifier, half: Int = -1) {
    val bg = if (dark) Color(0xFF0A0A0C) else Color(0xFFFFFFFF)
    val ink = if (dark) Color(0xFFF2F2F2) else Color(0xFF111113)
    val bubble = if (dark) Color(0xFF26262B) else Color(0xFFECEAE4)
    Column(modifier.background(bg).padding(horizontal = 6.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth(if (half == 1) 0.4f else 0.55f).height(5.dp).clip(CircleShape).background(ink.copy(alpha = 0.85f)))
        Spacer(Modifier.height(4.dp))
        Box(Modifier.align(if (half == 0) Alignment.End else Alignment.End).fillMaxWidth(if (half >= 0) 0.9f else 0.6f).height(12.dp).clip(RoundedCornerShape(6.dp)).background(com.jarves.mh.ui.theme.Spatial.accent(dark).copy(alpha = if (dark) 0.85f else 0.75f)))
        Box(Modifier.fillMaxWidth(if (half >= 0) 0.95f else 0.75f).height(18.dp).clip(RoundedCornerShape(6.dp)).background(bubble))
        Box(Modifier.fillMaxWidth(if (half >= 0) 0.8f else 0.5f).height(12.dp).clip(RoundedCornerShape(6.dp)).background(bubble))
    }
}

/**
 * « Taille du texte »: a slider between a small and a large « A » (85 % … 130 %, five stops) that sizes Outlaw's text on
 * top of the phone's own setting, and the « Aperçu » sample bubble at that size.
 */
@Composable
fun TextSizeSliderRow(modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val context = LocalContext.current
    val title = stringResource(R.string.d6_st_text_size)
    val value = AppTextSize.scale
    val pct = "${(value * 100).roundToInt()} %"
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = OutlawTheme.type.body, color = c.textPrimary, modifier = Modifier.weight(1f))
            Text(pct, style = OutlawTheme.type.body, color = c.textTertiary)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("A", fontSize = 13.sp, color = c.textSecondary, modifier = Modifier.semantics { contentDescription = "" })
            val range = AppTextSize.MIN..AppTextSize.MAX
            // OUTLAW 0.2.2 B2 (A3-9): the one Material 3 slider in emerald.
            com.jarves.mh.ui.design.ios.IosSlider(
                value = value,
                onValueChange = { AppTextSize.set(context, it) },
                valueRange = range,
                steps = AppTextSize.STEPS,
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp).testTag(TEXT_SIZE_SLIDER_TAG).semantics { contentDescription = title; stateDescription = pct },
            )
            Text("A", fontSize = 22.sp, fontWeight = FontWeight.W500, color = c.textSecondary, modifier = Modifier.semantics { contentDescription = "" })
        }
    }
}


/**
 * OUTLAW 0.2.2 (Hark video 2 « Apparence »): a small preview of the thread on top of the page — the agent's soft grey
 * bubble and the person's emerald one — so the theme and the text size are seen as they will read.
 */
@Composable
fun AppearanceBubblesPreview(grouped: Boolean = true) {
    if (grouped) SettingsGlassGroup(Modifier.padding(top = 8.dp)) { AppearanceBubbles() } else AppearanceBubbles()
}

@Composable
private fun AppearanceBubbles() {
    val ink = com.jarves.mh.ui.obsidian.ObsidianFinesse.personBubbleInk()
    val c = OutlawTheme.colors
    run {
        Column(
            Modifier.fillMaxWidth().padding(16.dp).testTag("v022f-appearance-preview"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            androidx.compose.material3.Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(com.jarves.mh.ui.obsidian.ObsidianFinesse.agentChatBubbleRadius),
                color = com.jarves.mh.ui.obsidian.ObsidianFinesse.agentBubbleFill(),
                modifier = Modifier.widthIn(max = 260.dp),
            ) { Text(stringResource(R.string.v022f_preview_agent), style = com.jarves.mh.ui.design.chatBodyStyle(), color = c.textPrimary, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                androidx.compose.material3.Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(com.jarves.mh.ui.obsidian.ObsidianFinesse.agentChatBubbleRadius),
                    color = ink.fill,
                    modifier = Modifier.widthIn(max = 260.dp),
                ) { Text(stringResource(R.string.v022f_preview_person), style = com.jarves.mh.ui.design.chatBodyStyle(), color = ink.text, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
            }
        }
    }
}

const val ACCENT_PICKER_TAG = "v025-accent-picker"
const val ACCENT_SWATCH_TAG = "v025-accent-swatch-"

/** 0.2.5 item 6: the three accents as round swatches — Bleu NASA (default), Indigo, Violet; the picked one is ringed. */
@Composable
fun AccentPickerRow(modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val context = LocalContext.current
    val current = com.jarves.mh.ui.theme.Spatial.current
    val names = mapOf(
        "C" to stringResource(R.string.v025_accent_nasa), "A" to stringResource(R.string.v025_accent_indigo), "B" to stringResource(R.string.v025_accent_violet),
    )
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).testTag(ACCENT_PICKER_TAG), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.v025_accent_title), style = OutlawTheme.type.body, color = c.textPrimary, modifier = Modifier.weight(1f))
            Text(names[current.key].orEmpty(), style = OutlawTheme.type.body, color = c.textTertiary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            listOf(com.jarves.mh.ui.theme.SpatialAccents.C, com.jarves.mh.ui.theme.SpatialAccents.A, com.jarves.mh.ui.theme.SpatialAccents.B).forEach { a ->
                val picked = a.key == current.key
                val tone = if (c.isDark) a.darkAction else a.lightAction
                Box(
                    Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape)
                        .then(if (picked) Modifier.border(2.dp, c.textPrimary, androidx.compose.foundation.shape.CircleShape) else Modifier)
                        .clickable { com.jarves.mh.ui.theme.AccentPick.set(context, a) }
                        .semantics { contentDescription = names[a.key].orEmpty(); selected = picked }
                        .testTag(ACCENT_SWATCH_TAG + a.key),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(34.dp).clip(androidx.compose.foundation.shape.CircleShape).background(tone))
                }
            }
        }
    }
}
