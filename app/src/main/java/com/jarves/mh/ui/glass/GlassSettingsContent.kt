package com.jarves.mh.ui.glass

import com.jarves.mh.ui.theme.composerDisc
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.OutlawRow
import com.jarves.mh.ui.design.RowTrailing
import com.jarves.mh.ui.haptics.HapticEvent
import com.jarves.mh.ui.haptics.LocalHaptics
import com.jarves.mh.ui.motion.OutlawSprings
import com.jarves.mh.ui.motion.outlawSpring
import com.jarves.mh.ui.theme.GlassTier
import com.jarves.mh.ui.theme.OutlawGlass.Verre
import com.jarves.mh.ui.theme.OutlawTheme

/*
 * Réglages content composables owned by lane M (WORK_BREAKDOWN §1 row M): Apparence « Verre » with live preview,
 * Accessibilité (motion / transparency), Avancé « Qualité du verre ». The Réglages screen (another lane) places them.
 */

@Composable
fun tierLabel(tier: GlassTier): String = stringResource(
    when (tier) {
        GlassTier.A_LENS -> R.string.m_tier_a
        GlassTier.B_BLUR -> R.string.m_tier_b
        GlassTier.C_LOOK -> R.string.m_tier_c
        GlassTier.TEINTE_SOLID -> R.string.m_tier_teinte
    },
)

@Composable
fun verreLabel(v: Verre): String = stringResource(
    when (v) {
        Verre.CLAIR -> R.string.m_verre_clair
        Verre.EQUILIBRE -> R.string.m_verre_equilibre
        Verre.TEINTE -> R.string.m_verre_teinte
    },
)

/** Réglages → Apparence → « Verre » : Clair / Équilibré / Teinté + live preview over a busy diff. */
@Composable
fun VerreSettingsContent(state: VerreSettingsState, onVerre: (Verre) -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val haptics = LocalHaptics.current
    val shown = if (state.forcedByHighContrast) Verre.TEINTE else state.verre
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassSectionTitle(stringResource(R.string.m_verre_title))
        VerreSegmented(
            selected = shown,
            enabled = !state.forcedByHighContrast,
            onSelect = { v -> if (v != state.verre) { haptics.perform(HapticEvent.Tick); onVerre(v) } },
        )
        when {
            state.forcedByHighContrast -> Text(stringResource(R.string.m_verre_forced), style = OutlawTheme.type.bodySmall, color = c.textSecondary)
        }
        Text(stringResource(R.string.m_verre_preview), style = OutlawTheme.type.labelMedium, color = c.textSecondary, modifier = Modifier.padding(top = 8.dp))
        val previewTier = if (shown == Verre.TEINTE) GlassTier.TEINTE_SOLID else state.tier
        GlassPreview(GlassUiState(tier = previewTier, verre = shown))
    }
}

/** Three-notch segmented control (radio group semantics, 48 dp targets, `segment` spring). */
@Composable
private fun VerreSegmented(selected: Verre, enabled: Boolean, onSelect: (Verre) -> Unit) {
    val c = OutlawTheme.colors
    val m = OutlawTheme.glass
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OutlawTheme.radius.lg))
            .background(m.segTrack)
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Verre.entries.forEach { v ->
            val isSel = v == selected
            val bg by animateColorAsState(if (isSel) c.surfaceRaised else Color.Transparent, outlawSpring(OutlawSprings.segment), label = "seg-bg")
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(OutlawTheme.radius.md))
                    .background(bg)
                    .then(if (isSel) Modifier.border(1.dp, m.thumbRing, RoundedCornerShape(OutlawTheme.radius.md)) else Modifier)
                    .selectable(selected = isSel, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(v) })
                    .testTag("verre-${v.name}"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    verreLabel(v),
                    style = OutlawTheme.type.labelLarge,
                    // Forced (high-contrast text): still legible; the disabled state is in semantics + the note below.
                    color = if (isSel) c.textPrimary else c.textSecondary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                )
            }
        }
    }
}

/** Live preview: a busy diff with the composer floating over it, drawn in [state]'s tier and detent. */
@Composable
fun GlassPreview(state: GlassUiState, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val backdrop = rememberGlassBackdrop(state.tier)
    CompositionLocalProvider(LocalGlass provides state, LocalGlassBackdrop provides backdrop) {
        Box(
            modifier
                .fillMaxWidth()
                .height(176.dp)
                .clip(RoundedCornerShape(OutlawTheme.radius.lg))
                .border(1.dp, c.border, RoundedCornerShape(OutlawTheme.radius.lg))
                .testTag("glass-preview"),
        ) {
            BusyDiff(Modifier.glassSource(backdrop, state.tier))
            PreviewComposer(Modifier.align(Alignment.BottomCenter).padding(12.dp))
        }
    }
}

private val DIFF_LINES = listOf(
    "  12  fun handle(event: Webhook) {" to 0,
    "  13 -    val sig = req.header(\"X-Sig\")" to -1,
    "  13 +    val sig = req.header(\"X-Wave-Signature\")" to 1,
    "  14 +    require(verify(sig, body)) { \"bad signature\" }" to 1,
    "  15      when (event.type) {" to 0,
    "  16 -        \"paid\" -> markPaid(event.id)" to -1,
    "  16 +        \"checkout.session.completed\" -> markPaid(event)" to 1,
    "  17      }" to 0,
    "  18  }" to 0,
)

/** The busy content of the contrast probe (a diff), used by the preview and the goldens. */
@Composable
fun BusyDiff(modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Column(modifier.fillMaxWidth().background(c.codeBackground).padding(vertical = 8.dp)) {
        DIFF_LINES.forEach { (line, kind) ->
            val bg = when (kind) { 1 -> c.diffAddBackground; -1 -> c.diffDelBackground; else -> Color.Transparent }
            val fg = when (kind) { 1 -> c.diffAddText; -1 -> c.diffDelText; else -> c.textPrimary }
            Text(line, style = OutlawTheme.type.codeSmall, color = fg, maxLines = 1, modifier = Modifier.fillMaxWidth().background(bg).padding(horizontal = 8.dp))
        }
    }
}

/** The kept Graphite composer (DESIGN_DOC §3.1) as a preview: field row + `+` and trailing button. */
@Composable
fun PreviewComposer(modifier: Modifier = Modifier, busy: Boolean = true) {
    val c = OutlawTheme.colors
    val m = OutlawTheme.glass
    GlassSurface(GlassKind.COMPOSER, modifier.fillMaxWidth(), busyBackdrop = busy) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
            Text(stringResource(R.string.m_verre_preview_hint), style = OutlawTheme.type.body, color = m.placeholder)
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(m.innerFill).border(1.dp, m.innerRing, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(OutlawIcons.Plus, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(20.dp))
                }
                Box(Modifier.weight(1f))
                Box(Modifier.size(40.dp).clip(CircleShape).background(c.composerDisc()), contentAlignment = Alignment.Center) {
                    Icon(OutlawIcons.ArrowUp, contentDescription = null, tint = c.onSend, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/** Réglages → Avancé → « Qualité du verre » : Auto / Complet / Allégé (support override). */
@Composable
fun GlassQualityContent(state: GlassQualityState, onQuality: (GlassQuality) -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp).selectableGroup()) {
        GlassSectionTitle(stringResource(R.string.m_quality_title))
        GlassQuality.entries.forEach { q ->
            val label = stringResource(
                when (q) { GlassQuality.AUTO -> R.string.m_quality_auto; GlassQuality.COMPLET -> R.string.m_quality_complet; GlassQuality.ALLEGE -> R.string.m_quality_allege },
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(selected = q == state.quality, role = Role.RadioButton, onClick = { onQuality(q) })
                    .testTag("quality-${q.name}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = q == state.quality, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = c.textPrimary, unselectedColor = c.textSecondary))
                Text(label, style = OutlawTheme.type.body, color = c.textPrimary, modifier = Modifier.padding(start = 12.dp))
            }
        }
        if (state.completWarning) {
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(OutlawIcons.AlertTriangle, contentDescription = null, tint = c.textPrimary, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.m_quality_warning), style = OutlawTheme.type.bodySmall, color = c.textPrimary, modifier = Modifier.padding(start = 8.dp))
            }
        }
        Text(
            stringResource(R.string.m_quality_current, tierLabel(state.tier)),
            style = OutlawTheme.type.bodySmall,
            color = c.textSecondary,
            modifier = Modifier.padding(vertical = 8.dp),
        )
    }
}

/** Réglages → Accessibilité, motion / transparency part. */
@Composable
fun MotionAccessibilityContent(state: MotionAccessibilityState, onReduceMotion: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Column(modifier.fillMaxWidth()) {
        GlassSectionTitle(stringResource(R.string.m_section_motion), Modifier.padding(horizontal = 16.dp))
        OutlawRow(
            title = stringResource(R.string.m_reduce_motion),
            trailing = RowTrailing.Toggle(state.reduceMotion, onReduceMotion),
            modifier = Modifier.testTag("reduce-motion"),
        )
        if (state.systemAnimationsOff) {
            Text(stringResource(R.string.m_system_anim_off), style = OutlawTheme.type.bodySmall, color = c.textSecondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        if (state.highContrastText) {
            Text(stringResource(R.string.m_high_contrast_note), style = OutlawTheme.type.bodySmall, color = c.textSecondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
    }
}
