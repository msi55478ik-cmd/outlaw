package com.jarves.mh.ui.design.ios


import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.border
import androidx.compose.ui.platform.testTag
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.motion.OutlawSprings
import com.jarves.mh.ui.motion.motionSpec
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * Settings-style inset-grouped section: optional header, rows on one continuous-corner card.
 *
 * 2.2 copy cut (Guest 2026-10-26: « Enlève les petites phrases sur tous les layouts »): there is no footer slot. A group
 * never carries a paragraph under it. The one exception is [consequence], a single sentence saying what a setting
 * will do that cannot be undone or that grants a permission; every key passed to it is on CopyRulesTest's reviewed list.
 */
@Composable
fun InsetGroupedSection(
    modifier: Modifier = Modifier,
    header: String? = null,
    consequence: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = OutlawTheme.colors
    Column(modifier.fillMaxWidth().padding(horizontal = IosMetrics.layoutMargin, vertical = 10.dp)) {
        if (header != null) {
            Text(
                header,
                style = IosType.footnote,
                color = c.textSecondary,
                modifier = Modifier.padding(start = 16.dp, bottom = 6.dp).semantics { heading() },
            )
        }
        Column(
            Modifier.fillMaxWidth().clip(ContinuousCornerShape(IosMetrics.groupedRadius)).background(
                when {
                    LocalIosElevated.current -> IosColors.groupedCellElevated(c)
                    LocalIosGroupedPage.current == false -> IosColors.groupedSheetBackground(c) // P20 S2: not white on white
                    else -> IosColors.groupedCell(c)
                },
            )
                // Design loop r7 (judge r6: white cards on #F5F5F6 read 1.04:1 — the groups barely part; Hermes adds a
                // hairline): one 1 dp edge in the border grey on the grouped page, light theme only.
                .then(if (!c.isDark && !LocalIosElevated.current && LocalIosGroupedPage.current != false) Modifier.border(1.dp, c.border, ContinuousCornerShape(IosMetrics.groupedRadius)).testTag(GROUPED_CARD_EDGE_TAG) else Modifier),
            content = content,
        )
        if (consequence != null) {
            Text(consequence, style = IosType.footnote, color = c.textSecondary, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp))
        }
    }
}

/** The longest [InsetGroupedRow] value drawn at the row end (« Connecté », « 3 actifs », « Système »); longer goes under the title. */
const val INSET_ROW_END_VALUE_MAX_CHARS = 14

/**
 * One inset-grouped row: 44 dp minimum, optional leading icon tile, a short [value], trailing accessory (toggle) and
 * chevron; [below] is content stacked under the title (a status moved off the trailing edge at large text); pressed state is an iOS highlight (no ripple). [divider] draws the inset hairline under the row.
 */
@Composable
fun InsetGroupedRow(
    title: String,
    modifier: Modifier = Modifier,
    /**
     * A short state, never a description (2.2 copy cut): « Connecté », « v2.20 », « 3 actifs ». At most 4 words and no
     * final period — CopyRulesTest fails the build otherwise. Drawn at the row's end in the secondary colour, one line,
     * like an iOS value cell; at large text or beside a trailing control it goes under the title.
     */
    value: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    below: (@Composable () -> Unit)? = null,
    chevron: Boolean = false,
    divider: Boolean = true,
    onClick: (() -> Unit)? = null,
    stackTrailingAtLargeText: Boolean = false,
    /** 2.0: a destructive row (« Supprimer l’agent ») draws its title in the danger red, iOS style. */
    destructive: Boolean = false,
) {
    val c = OutlawTheme.colors
    // DRFIX6 (DR-UXA MUST 8): at large text (≥ 130 %) a status accessory goes under the title, so the title keeps the row's
    // whole width (« Claude / Code » split at 150 % beside « Actif »).
    val large = com.jarves.mh.ui.design.isLargeText()
    val stacked = stackTrailingAtLargeText && trailing != null && large
    // The value sits at the row end unless a control already holds that edge, the text is large, or the value is long:
    // then under the title. A long value at the end squeezed the title until it broke mid-word (« boutiq / ue-a… »,
    // Projets, v4 2026-10-26) — the title always keeps its width, as in iOS.
    val valueBelow = value != null && (trailing != null || large || value.length > INSET_ROW_END_VALUE_MAX_CHARS)
    val reduced = LocalReducedMotion.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val bg by animateColorAsState(if (pressed && onClick != null) c.surfaceOverlay else Color.Transparent, motionSpec(OutlawSprings.press, reduced), label = "row-press")
    Column(
        modifier
            .fillMaxWidth()
            .background(bg)
            .then(if (onClick != null) Modifier.clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick) else Modifier),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = IosMetrics.rowMinHeight).padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (leading != null) leading()
            Column(Modifier.weight(1f)) {
                Text(title, style = IosType.body, color = if (destructive) c.danger else c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (value != null && valueBelow) Text(value, style = IosType.footnote, color = c.textSecondary, maxLines = if (large) 2 else 1, overflow = TextOverflow.Ellipsis)
                if (stacked) Box(Modifier.padding(top = 2.dp)) { trailing() }
                if (below != null) below()
            }
            if (value != null && !valueBelow) {
                Text(
                    value,
                    style = IosType.body,
                    color = c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 180.dp),
                )
            }
            if (trailing != null && !stacked) trailing()
            if (chevron) Icon(OutlawIcons.ChevronRight, contentDescription = null, tint = c.textTertiary, modifier = Modifier.size(16.dp))
        }
        if (divider) {
            Row(Modifier.fillMaxWidth()) {
                Box(Modifier.width(if (leading != null) 60.dp else 16.dp))
                Box(Modifier.weight(1f).height(0.5.dp).background(c.border))
            }
        }
    }
}

/** The 29 dp rounded icon tile Settings puts before a row title. */
@Composable
fun RowIconTile(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, background: Color) {
    Box(Modifier.size(29.dp).background(background, ContinuousCornerShape(7.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
    }
}

/** Design loop r7: a grouped card's light-theme hairline. */
const val GROUPED_CARD_EDGE_TAG = "v027-grouped-edge"
