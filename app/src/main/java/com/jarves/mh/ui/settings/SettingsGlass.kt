package com.jarves.mh.ui.settings

import com.jarves.mh.ui.design.ios.IosMetrics
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import com.jarves.mh.ui.glass.TopBarScrim
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jarves.mh.ui.design.DisplayTextStyle
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.SecondaryButton
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.design.TextButton
import com.jarves.mh.ui.glass.GlassKind
import com.jarves.mh.ui.glass.GlassSurface
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.motion.OutlawSprings
import com.jarves.mh.ui.motion.motionFadeIn
import com.jarves.mh.ui.motion.motionSpec
import com.jarves.mh.ui.theme.OutlawSizes
import com.jarves.mh.ui.theme.OutlawTheme
import kotlin.math.roundToInt

/*
 * S4c: Réglages on the Outlaw design system + Liquid Glass (C61, 1.0 MUST). Thin settings-scoped wrappers over
 * ui/glass and ui/motion (no new glass/motion primitives): an iOS « Réglages » large title that collapses into the
 * glass top bar, GlassSectionTitle headers, inset grouped lists on CONTROL glass, a spring switch, checkmark choices
 * and a glass alert card. Pure restyling: callers keep the exact same callbacks.
 */

/**
 * S4d (DR-S4 MUST-1/2): iOS grouped + switch colours. SAME names and values as dslead's `IosColors`
 * (ui/design/ios/IosTokens.kt, docs/DESIGN_SYSTEM.md « Colour tokens »). When dslead merges, swap each getter for
 * `IosColors.<same name>` — a one-line change per token.
 */
internal object SettingsIosColors {
    val groupedBackground: Color @Composable get() = if (OutlawTheme.colors.isDark) Color(0xFF000000) else Color(0xFFF2F2F7)
    val groupedCell: Color @Composable get() = if (OutlawTheme.colors.isDark) Color(0xFF1C1C1E) else Color(0xFFFFFFFF)
}

/** Large title (« Réglages ») that collapses on scroll into a centred inline title on the glass top bar. */
@Composable
internal fun SettingsLargeTitleBar(title: String, collapsed: Boolean) {
    val c = OutlawTheme.colors
    val reduced = LocalReducedMotion.current
    val p by animateFloatAsState(
        targetValue = if (collapsed) 1f else 0f,
        animationSpec = motionSpec(OutlawSprings.collapse, reduced),
        label = "settings-title-collapse",
    )
    // Same scrim as GlassTopBar, painted with the grouped page colour so the bar and the page are one surface (iOS).
    val bg = SettingsIosColors.groupedBackground
    val barAlpha by animateFloatAsState(if (collapsed) TopBarScrim.SCROLLED_ALPHA else 1f, motionSpec(OutlawSprings.fxFast, reduced), label = "settings-bar-alpha")
    val fade by animateFloatAsState(if (collapsed) 1f else 0f, motionSpec(OutlawSprings.fxFast, reduced), label = "settings-bar-fade")
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().background(bg.copy(alpha = barAlpha)).statusBarsPadding()) {
            Box(Modifier.fillMaxWidth().height(44.dp), contentAlignment = Alignment.Center) {
                if (p > 0.02f) Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = c.textPrimary,
                    maxLines = 1,
                    modifier = Modifier.graphicsLayer { alpha = p },
                )
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .clipToBounds()
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val h = (placeable.height * (1f - p)).roundToInt().coerceAtLeast(0)
                        layout(placeable.width, h) { placeable.place(0, 0) }
                    },
            ) {
                if (p < 0.98f) Text(
                    title,
                    style = DisplayTextStyle,
                    color = c.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(start = Space.screen, end = Space.screen, bottom = Space.s2)
                        .graphicsLayer { alpha = 1f - p }
                        .semantics { heading() },
                )
            }
        }
        Spacer(
            Modifier.fillMaxWidth().height(TopBarScrim.fadeHeight).graphicsLayer { alpha = fade }
                .background(Brush.verticalGradient(listOf(bg.copy(alpha = TopBarScrim.SCROLLED_ALPHA), bg.copy(alpha = 0f)))),
        )
    }
}

/** Section header of an inset group (GlassSectionTitle), aligned with the group's text column. */
@Composable
internal fun SettingsGlassTitle(text: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    // 2.1 finesse: while Réglages is searched, the section titles step aside (the matching rows stand alone).
    if (com.jarves.mh.ui.design.LocalSettingsFilter.current?.active == true) return
    Row(
        modifier.fillMaxWidth().padding(start = IosMetrics.layoutMargin + Space.s4, end = IosMetrics.layoutMargin + Space.s4, top = Space.s5),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 2.1 finesse (Guest 2026-10-25 15:51Z, ChatGPT's settings as the reference): a small grey title in sentence
        // case, Regular 13/17 sp, no tracking (2.0.0-beta2's tracked capitals read heavy beside ChatGPT). Still a heading.
        Text(
            text,
            style = TextStyle(fontFamily = OutlawTheme.type.titleSmall.fontFamily, fontWeight = androidx.compose.ui.text.font.FontWeight.W400, fontSize = 13.sp, lineHeight = 17.sp, letterSpacing = 0.sp),
            color = OutlawTheme.colors.textSecondary,
            modifier = Modifier.weight(1f).semantics { heading() }.padding(vertical = 6.dp),
        )
        trailing?.invoke()
    }
}

/** An inset grouped list (Réglages-style): groupedCell on the groupedBackground page (dslead tokens). */
@Composable
internal fun SettingsGlassGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    // DR-DSPOLISH MUST-1: inset by the layout margin like InsetGroupedSection (never edge to edge, corners visible).
    // DR-S4 MUST-1: opaque grouped cell on the grouped page, no drop shadow (iOS inset-grouped).
    Column(modifier.padding(horizontal = IosMetrics.layoutMargin).fillMaxWidth().clip(RoundedCornerShape(Radius.l)).background(SettingsIosColors.groupedCell), content = content)
}

/** One choice of a single-choice group, iOS-style: the row is the target, a checkmark marks the selection. */
@Composable
internal fun SettingsChoiceRow(title: String, subtitle: String?, selected: Boolean, onSelect: () -> Unit) {
    val c = OutlawTheme.colors
    val haptic = LocalHapticFeedback.current
    val reduced = LocalReducedMotion.current
    val mark by animateFloatAsState(
        targetValue = if (selected) 1f else 0f, animationSpec = motionSpec(OutlawSprings.pop, reduced), label = "settings-check",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSelect()
            }
            .padding(horizontal = Space.s4, vertical = Space.s2),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = c.textPrimary, fontWeight = FontWeight.Normal) // DR-S4 SHOULD-9
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
        Icon(
            Icons.Outlined.Check,
            contentDescription = null,
            tint = c.textPrimary, // DR-S4 SHOULD-9: accent-tinted check
            modifier = Modifier.size(20.dp).graphicsLayer { alpha = mark; scaleX = 0.6f + 0.4f * mark; scaleY = 0.6f + 0.4f * mark },
        )
    }
}

/**
 * The glass alert card (replaces Material AlertDialog in Réglages): a SHEET-glass card over the dimmed screen that
 * pops in on the motion tokens (fade only under reduced motion). It lives in its own window, so it takes the honest
 * opaque glass look (no backdrop to blur there). [confirm] null = an information card with one « Fermer ».
 */
@Composable
internal fun SettingsGlassDialog(
    title: String,
    onDismiss: () -> Unit,
    dismissLabel: String,
    body: String? = null,
    confirm: String? = null,
    destructive: Boolean = false,
    onConfirm: () -> Unit = {},
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val c = OutlawTheme.colors
    val reduced = LocalReducedMotion.current
    val appear = remember { MutableTransitionState(false).apply { targetState = true } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        AnimatedVisibility(
            visibleState = appear,
            enter = motionFadeIn(OutlawSprings.pop, reduced) +
                (if (reduced) EnterTransition.None else scaleIn(motionSpec(OutlawSprings.pop, false), initialScale = 0.92f)),
        ) {
            GlassSurface(
                kind = GlassKind.SHEET,
                modifier = Modifier.padding(horizontal = Space.s5).widthIn(max = 420.dp).fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                backdrop = null,
                busyBackdrop = false,
            ) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(Space.s5),
                    verticalArrangement = Arrangement.spacedBy(Space.s3),
                ) {
                    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = c.textPrimary, modifier = Modifier.semantics { heading() })
                    if (body != null) Text(body, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                    content?.invoke(this)
                    Spacer(Modifier.height(Space.s1))
                    if (confirm == null) {
                        SecondaryButton(dismissLabel, onDismiss, Modifier.fillMaxWidth())
                    } else {
                        if (destructive) {
                            TextButton(onClick = onConfirm, modifier = Modifier.fillMaxWidth().heightIn(min = OutlawSizes.touchMin)) {
                                Text(confirm, color = c.danger, fontWeight = FontWeight.SemiBold)
                            }
                        } else {
                            PrimaryButton(confirm, onConfirm, Modifier.fillMaxWidth())
                        }
                        SecondaryButton(dismissLabel, onDismiss, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}
