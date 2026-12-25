package com.jarves.mh.ui.design.ios

import androidx.compose.foundation.interaction.collectIsPressedAsState


import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.haptics.HapticEvent
import com.jarves.mh.ui.haptics.rememberViewHaptics
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.motion.OutlawSprings
import com.jarves.mh.ui.motion.motionSpec
import com.jarves.mh.ui.theme.OutlawTheme
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.jarves.mh.ui.theme.OutlawColors

/** iOS segmented control: a sliding raised thumb (segment spring), equal segments, one tick per change. */
@Composable
fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = OutlawTheme.colors
    val reduced = LocalReducedMotion.current
    val haptics = rememberViewHaptics()
    val shape = ContinuousCornerShape(IosMetrics.controlRadius)
    BoxWithConstraints(
        modifier.fillMaxWidth().height(36.dp).background(IosColors.segmentTrack(c), shape).padding(2.dp),
    ) {
        val n = options.size.coerceAtLeast(1)
        val segW = maxWidth / n
        val x by animateDpAsState(segW * selectedIndex.coerceIn(0, n - 1), motionSpec(OutlawSprings.segment, reduced), label = "segment-thumb")
        Box(
            Modifier.offset(x = x).width(segW).fillMaxHeight()
                .shadow(2.dp, ContinuousCornerShape(IosMetrics.controlRadius - 2.dp))
                .background(IosColors.segmentThumb(c), ContinuousCornerShape(IosMetrics.controlRadius - 2.dp)),
        )
        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
            options.forEachIndexed { i, label ->
                val selected = i == selectedIndex
                // 0.2.6 polish (root): each segment answers a 48 dp finger (the track keeps its 36 dp look; the target spills
                // evenly above and below it, as Material's minimum interactive size does).
                Box(
                    Modifier.weight(1f).requiredHeight(IosMetrics.minTouch).selectable(
                        selected = selected,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Tab,
                        onClick = {
                            if (!selected) {
                                haptics.perform(HapticEvent.Tick, explicitTap = true)
                                onSelect(i)
                            }
                        },
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = if (selected) IosType.footnote.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.W600) else IosType.footnote,
                        color = c.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }
            }
        }
    }
}

/**
 * UxA P2 (DA #37, #13, E10): THE switch of the app — every on/off control draws this one (Réglages, MCP, Hooks,
 * Autonomie, Auto-amélioration, moteurs, feuille modèle, lignes de liste). iOS shape 51 × 31 with a 27 dp white thumb
 * and its soft shadow; amber track when on (a state, so amber is allowed there); iOS grey when off, ringed 1 dp in
 * [OutlawSwitchColors.offRing] so the off control reads at ≥ 3:1 on every cell (the bare #39393D track was 1.48:1 on
 * #1C1C1E). With [onCheckedChange] it is its own Role.Switch target, 48 dp tall; with null it is drawn only and the
 * row around it carries the click and the role.
 */
@Composable
fun OutlawSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String? = null,
    /** Outlaw 0.1.1 final, item 16: ON but failing (an MCP server in « Erreur ») — a grey track, never the emerald. */
    neutral: Boolean = false,
) {
    val c = OutlawTheme.colors
    val reduced = LocalReducedMotion.current
    val haptics = rememberViewHaptics()
    // 2.0 (iOS 26 « Liquid Glass » switch): while pressed the thumb stretches into a capsule (+8 dp) and turns to glass,
    // anchored on the side it rests on; interruptible springs, a plain jump under reduced motion.
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val stretch by animateDpAsState(if (pressed && enabled && !reduced) 8.dp else 0.dp, motionSpec(OutlawSprings.press, reduced), label = "toggle-stretch")
    val travel = IosMetrics.toggleWidth - IosMetrics.toggleThumb - 4.dp
    val x by animateDpAsState(if (checked) travel else 0.dp, motionSpec(OutlawSprings.select, reduced), label = "toggle-thumb")
    val track by animateColorAsState(if (checked && neutral) c.textTertiary else if (checked) OutlawSwitchColors.on(c) else OutlawSwitchColors.off(c), motionSpec(OutlawSprings.select, reduced), label = "toggle-track")
    val alpha = if (enabled) 1f else 0.4f
    var outer = modifier
    if (onCheckedChange != null) {
        outer = outer
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = source,
                indication = null,
                onValueChange = {
                    haptics.perform(HapticEvent.Tick, explicitTap = true)
                    onCheckedChange(it)
                },
            )
            .padding(vertical = (OutlawSwitchColors.touchHeight - IosMetrics.toggleHeight) / 2)
    }
    if (contentDescription != null) outer = outer.semantics { this.contentDescription = contentDescription }
    Box(outer) {
        Box(
            Modifier
                .size(IosMetrics.toggleWidth, IosMetrics.toggleHeight)
                .then(if (checked) Modifier else Modifier.border(1.dp, OutlawSwitchColors.offRing(c).copy(alpha = alpha), CircleShape))
                .background(track.copy(alpha = alpha), CircleShape)
                .padding(2.dp),
        ) {
            Box(
                Modifier.offset(x = x - stretch * (x / travel)).size(IosMetrics.toggleThumb + stretch, IosMetrics.toggleThumb)
                    .shadow(3.dp, CircleShape)
                    .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 1f - 0.18f * (stretch / 8.dp)), CircleShape)
                    .border(0.5.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.9f * (stretch / 8.dp)), CircleShape),
            )
        }
    }
}

/** UxA P2: the one set of switch colours (on = brand amber, off = iOS grey + ring), and the 48 dp touch height. */
object OutlawSwitchColors {
    val touchHeight = 48.dp
    fun on(c: OutlawColors) = IosColors.switchOn(c)
    fun off(c: OutlawColors) = IosColors.switchOff(c)
    /** iOS systemGray #8E8E93: ≥ 3:1 against white, #F2F2F7 aside, #1C1C1E and #2C2C2E cells (#545458 was 2.2:1). */
    fun offRing(@Suppress("UNUSED_PARAMETER") c: OutlawColors) = androidx.compose.ui.graphics.Color(0xFF8E8E93)
}
