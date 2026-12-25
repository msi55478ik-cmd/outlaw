package com.jarves.mh.ui.genui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * 0.2.6 item 2: the structure and states of the dashboard components, taken from Astryx (github.com/meta/astryx, MIT,
 * NOTICE) — its spec, not its web code: packages/core/src/theme/tokens.stylex.ts (spacing scale, element sizes, radii,
 * border and focus outline), Card / Table / TableCell / Badge / Banner / Button / Selector and the charts package
 * (bar mark radius, ChartGrid/ChartLegend rules), and docs/design (control-rhythm DR4: a control may look compact while
 * its target stays operable — here 48 dp, Android's rule). Our palette stays ours (NASA blue, white/grey surfaces,
 * hairlines): Astryx gives sizes, spacing, states and accessibility, never colours.
 */
object Astryx {
    // Spacing scale (--spacing-N = N × 0.25 rem; 1 rem = 16 px → dp).
    val space1 = 4.dp
    val space2 = 8.dp
    val space3 = 12.dp
    val space4 = 16.dp
    val space5 = 20.dp

    // --size-element-sm/md/lg: the visible silhouette of a control; the touch target stays [target].
    val elementSm = 28.dp
    val elementMd = 32.dp
    val elementLg = 36.dp
    val target = 48.dp

    // Radii: --radius-inner, --radius-element, --radius-container.
    val radiusInner = 4.dp
    val radiusElement = 8.dp
    val radiusContainer = 12.dp

    // Card: padding = spacing step 4 with the border drawn inside it (our hairline).
    val cardPadding = space4
    val hairline = 0.5.dp

    // Table, density "balanced" (TableCell / TableHeaderCell): block 8, inline 12; 60 px readability floor per column.
    val cellPadBlock = space2
    val cellPadInline = space3
    val rowHeight = 36.dp
    val columnFloor = 60.dp

    // Badge: height --spacing-5, inline padding --spacing-2, gap --spacing-1, radius full, supporting size, medium weight.
    val badgeHeight = space5
    val badgePadInline = space2

    // Banner (our Callout): header block --spacing-3, inline --spacing-4, radius --radius-container, a status glyph.
    val bannerPadBlock = space3
    val bannerPadInline = space4

    // Charts: bar mark radius 4 on the value end; horizontal guides only; a legend swatch beside every series name.
    val barRadius = 4.dp
    val swatch = 8.dp

    // Focus: --focus-outline-width 2px, --focus-outline-offset 3px, colour = the accent.
    val focusWidth = 2.dp
    val focusOffset = 3.dp

    /** Badge / Banner muted pair: a light wash of the status colour and a text that keeps contrast on it. */
    fun muted(tint: Color, dark: Boolean): Color = tint.copy(alpha = if (dark) 0.22f else 0.14f)
    fun onMuted(tint: Color, dark: Boolean): Color = if (dark) lerp(tint, Color.White, 0.35f) else lerp(tint, Color.Black, 0.45f)
}

/**
 * Astryx's focus outline for a keyboard or D-pad focus: a 2 dp ring in the accent, 3 dp outside the control, with the
 * control's own corner radius. Put it before the clickable so it reads the clickable's focus.
 */
@Composable
fun Modifier.astryxFocusRing(radius: Dp): Modifier {
    var focused by remember { mutableStateOf(false) }
    val ring = OutlawTheme.colors.accent
    return this
        .drawBehind {
            if (focused) {
                val o = Astryx.focusOffset.toPx()
                val w = Astryx.focusWidth.toPx()
                drawRoundRect(
                    ring, topLeft = Offset(-o, -o), size = Size(size.width + 2 * o, size.height + 2 * o),
                    cornerRadius = CornerRadius(radius.toPx() + o), style = Stroke(w),
                )
            }
        }
        .onFocusChanged { focused = it.isFocused || it.hasFocus }
}
