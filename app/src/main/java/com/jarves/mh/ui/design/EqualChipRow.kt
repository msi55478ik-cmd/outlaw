package com.jarves.mh.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp

/**
 * A set of choice chips (effort levels) laid out as an even grid: one row of equal-width chips when the widest
 * label fits its share of the width, else the fewest rows that fit, balanced (5 chips: 3 + 2, or 2 + 2 + 1 at
 * very large text), so the grid never reads as a row with one stray chip. Placement is relative, so RTL mirrors the grid.
 */
@Composable
fun EqualChipRow(spacing: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val n = measurables.size
        if (n == 0) return@Layout layout(constraints.minWidth, constraints.minHeight) {}
        val gap = spacing.roundToPx()
        val widest = measurables.maxOf { it.maxIntrinsicWidth(Constraints.Infinity) }
        val total = if (constraints.hasBoundedWidth) constraints.maxWidth else widest * n + gap * (n - 1)
        var perRow = n
        while (perRow > 1 && (total - gap * (perRow - 1)) / perRow < widest) perRow--
        val rowCount = (n + perRow - 1) / perRow
        perRow = (n + rowCount - 1) / rowCount // balance: 5 chips that fit 4 per row go 3 + 2, not 4 + 1
        val slot = ((total - gap * (perRow - 1)) / perRow).coerceAtLeast(0)
        val placeables = measurables.map { it.measure(Constraints(minWidth = slot, maxWidth = slot)) }
        val rows = placeables.chunked(perRow)
        val rowHeights = rows.map { r -> r.maxOf { it.height } }
        val height = (rowHeights.sum() + gap * (rows.size - 1)).coerceAtLeast(constraints.minHeight)
        layout(total, height) {
            var y = 0
            rows.forEachIndexed { i, r ->
                var x = 0
                r.forEach { p ->
                    p.placeRelative(x, y + (rowHeights[i] - p.height) / 2)
                    x += slot + gap
                }
                y += rowHeights[i] + gap
            }
        }
    }
}
