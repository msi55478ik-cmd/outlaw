package com.jarves.mh.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp

/**
 * A short row of actions (Run / Modify / Reject): side by side at their natural width when all of them fit,
 * otherwise stacked full-width, one per line. Never the FlowRow look where the last button wraps alone.
 * Placement is relative, so RTL mirrors the row. [stretchStacked] = false keeps stacked items at their
 * natural width, aligned to the start (quiet text actions: Détails / Copier le journal).
 */
@Composable
fun AdaptiveActionRow(spacing: Dp, modifier: Modifier = Modifier, stretchStacked: Boolean = true, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val gaps = gap * (measurables.size - 1).coerceAtLeast(0)
        val natural = measurables.sumOf { it.maxIntrinsicWidth(Constraints.Infinity) } + gaps
        if (!constraints.hasBoundedWidth || natural <= constraints.maxWidth) {
            val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
            val height = (placeables.maxOfOrNull { it.height } ?: 0).coerceIn(constraints.minHeight, constraints.maxHeight)
            val width = (placeables.sumOf { it.width } + gaps).coerceIn(constraints.minWidth, constraints.maxWidth)
            layout(width, height) {
                var x = 0
                placeables.forEach { p ->
                    p.placeRelative(x, (height - p.height) / 2)
                    x += p.width + gap
                }
            }
        } else {
            val w = constraints.maxWidth
            val placeables = measurables.map { it.measure(Constraints(minWidth = if (stretchStacked) w else 0, maxWidth = w)) }
            val height = (placeables.sumOf { it.height } + gaps).coerceAtLeast(constraints.minHeight)
            layout(w, height) {
                var y = 0
                placeables.forEach { p ->
                    p.placeRelative(0, y)
                    y += p.height + gap
                }
            }
        }
    }
}
