package com.jarves.mh.ui.design.ios


import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.min

/**
 * Apple-style continuous (« squircle ») corners: the curve starts [EXTENT] × radius from the corner and its control
 * points sit at [CONTROL] of that run, so curvature ramps in smoothly instead of the circular arc's hard tangent
 * break. The 45° midpoint matches a circular corner of the same [radius] (so tokens keep their meaning).
 */
data class ContinuousCornerShape(val radius: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        val a = min(with(density) { radius.toPx() } * EXTENT, min(w, h) / 2f)
        val c = a * CONTROL
        val p = Path().apply {
            moveTo(a, 0f)
            lineTo(w - a, 0f)
            cubicTo(w - c, 0f, w, c, w, a)
            lineTo(w, h - a)
            cubicTo(w, h - c, w - c, h, w - a, h)
            lineTo(a, h)
            cubicTo(c, h, 0f, h - c, 0f, h - a)
            lineTo(0f, a)
            cubicTo(0f, c, c, 0f, a, 0f)
            close()
        }
        return Outline.Generic(p)
    }

    companion object {
        const val EXTENT = 1.4f
        /** 0.375·k + 0.125 = (1 − 1/√2) / EXTENT → k ≈ 0.225: midpoint on the circular corner. */
        const val CONTROL = 0.225f
    }
}
