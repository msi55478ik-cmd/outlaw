package com.jarves.mh.ui.agents

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.AgentOutfit
import com.jarves.mh.outlaw.agents.AgentShape
import com.jarves.mh.outlaw.agents.OutfitAccessory
import com.jarves.mh.outlaw.agents.OutfitGlasses
import com.jarves.mh.outlaw.agents.OutfitHat

/**
 * 2.2 « Nouvel agent » (Guest 2026-10-26 09:50Z: the creator's Chapeau / Lunettes / Accessoires apply to our 3D mascots):
 * the outfit drawn on a clay mascot, in the same square as [drawMascot] / [drawClayFigure] (side [s], body centre
 * ([cx], [cy])). Drawn inside the mascot's pose transforms, so a hat bobs with the body. Content colours (the agent's own
 * clothes), never chrome. Our own simple shapes, nothing copied.
 */
object MascotOutfitGeometry {
    /** Distance from the body centre to the top of the head, as a share of the square's side. */
    fun headTop(mascot: AgentMascot?, shape: AgentShape?): Float = when (mascot) {
        // 0.1.4: the plush silhouettes' own measures (Mascots.kt mascotShares), one table for both.
        null -> when (shape ?: AgentShape.CIRCLE) {
            AgentShape.CIRCLE -> 0.40f
            AgentShape.ROUNDED -> 0.39f
            AgentShape.SQUIRCLE -> 0.41f
        }
        else -> mascotShares(mascot).second
    }

    /** Where the body ends below its centre (the scarf and the bow tie sit just above it). */
    fun bodyBottom(mascot: AgentMascot?): Float = mascot?.let { mascotShares(it).third } ?: 0.38f
}

private val Ink = Color(0xFF1C1C21)

fun DrawScope.drawOutfit(outfit: AgentOutfit, mascot: AgentMascot?, shape: AgentShape?, s: Float, cx: Float, cy: Float) {
    if (outfit.isEmpty) return
    val top = cy - s * MascotOutfitGeometry.headTop(mascot, shape)
    val neck = cy + s * (MascotOutfitGeometry.bodyBottom(mascot) - 0.11f)
    // Back to front: accessory (an antenna sits under a hat), glasses, hat.
    drawAccessory(outfit.accessory, s, cx, cy, top, neck)
    drawGlasses(outfit.glasses, s, cx, cy + s * 0.01f)
    drawHat(outfit.hat, s, cx, top)
}

private fun DrawScope.drawHat(h: OutfitHat, s: Float, cx: Float, top: Float) {
    val base = top + s * 0.07f
    when (h) {
        OutfitHat.NONE -> Unit
        OutfitHat.CAP -> {
            val main = Color(0xFF2F3A5F)
            val dome = Path().apply {
                moveTo(cx - s * 0.21f, base)
                cubicTo(cx - s * 0.21f, base - s * 0.22f, cx + s * 0.21f, base - s * 0.22f, cx + s * 0.21f, base)
                close()
            }
            drawPath(dome, main)
            drawRoundRect(main, Offset(cx + s * 0.02f, base - s * 0.03f), Size(s * 0.32f, s * 0.055f), CornerRadius(s * 0.03f))
            drawCircle(Color(0xFFF2F4FA), s * 0.022f, Offset(cx, base - s * 0.165f))
        }
        OutfitHat.BEANIE -> {
            val dome = Path().apply {
                moveTo(cx - s * 0.22f, base)
                cubicTo(cx - s * 0.22f, base - s * 0.25f, cx + s * 0.22f, base - s * 0.25f, cx + s * 0.22f, base)
                close()
            }
            drawPath(dome, Color(0xFFE4572E))
            drawRoundRect(Color(0xFFB23A1C), Offset(cx - s * 0.235f, base - s * 0.05f), Size(s * 0.47f, s * 0.075f), CornerRadius(s * 0.035f))
            drawCircle(Color(0xFFFFF3E0), s * 0.05f, Offset(cx, base - s * 0.2f))
        }
        OutfitHat.TOP_HAT -> {
            drawOval(Color(0xFF1E1E24), Offset(cx - s * 0.25f, base - s * 0.05f), Size(s * 0.5f, s * 0.08f))
            drawRoundRect(Color(0xFF2A2A31), Offset(cx - s * 0.15f, base - s * 0.32f), Size(s * 0.30f, s * 0.29f), CornerRadius(s * 0.02f))
            drawRect(Color(0xFFC0392B), Offset(cx - s * 0.15f, base - s * 0.1f), Size(s * 0.30f, s * 0.05f))
        }
        OutfitHat.CROWN -> {
            val w = s * 0.36f; val hgt = s * 0.19f; val x0 = cx - w / 2f; val y0 = base - s * 0.01f
            val crown = Path().apply {
                moveTo(x0, y0)
                lineTo(x0, y0 - hgt * 0.75f)
                lineTo(x0 + w * 0.25f, y0 - hgt * 0.35f)
                lineTo(cx, y0 - hgt)
                lineTo(x0 + w * 0.75f, y0 - hgt * 0.35f)
                lineTo(x0 + w, y0 - hgt * 0.75f)
                lineTo(x0 + w, y0)
                close()
            }
            drawPath(crown, Color(0xFFE0A91E))
            drawPath(crown, Color(0xFFB8860B), style = Stroke(width = s * 0.012f))
            drawCircle(Color(0xFFE63946), s * 0.024f, Offset(cx, y0 - hgt * 0.32f))
        }
        OutfitHat.PARTY -> {
            val tip = Offset(cx + s * 0.03f, base - s * 0.34f)
            val cone = Path().apply { moveTo(cx - s * 0.13f, base); lineTo(tip.x, tip.y); lineTo(cx + s * 0.15f, base); close() }
            drawPath(cone, Color(0xFF8E5CF7))
            for (k in 1..2) {
                val t = k / 3f
                val y = base - (base - tip.y) * t
                val half = s * 0.14f * (1f - t)
                drawLine(Color(0xFFFFD166), Offset(tip.x - half, y), Offset(tip.x + half, y), strokeWidth = s * 0.03f, cap = StrokeCap.Round)
            }
            drawCircle(Color.White, s * 0.04f, tip)
        }
    }
}

private fun DrawScope.drawGlasses(g: OutfitGlasses, s: Float, cx: Float, ey: Float) {
    val gap = s * 0.092f
    val stroke = Stroke(width = s * 0.024f)
    when (g) {
        OutfitGlasses.NONE -> Unit
        OutfitGlasses.ROUND -> {
            for (side in listOf(-1f, 1f)) drawCircle(Ink, s * 0.088f, Offset(cx + side * gap, ey), style = stroke)
            drawLine(Ink, Offset(cx - gap + s * 0.088f, ey - s * 0.01f), Offset(cx + gap - s * 0.088f, ey - s * 0.01f), strokeWidth = s * 0.02f)
        }
        OutfitGlasses.SQUARE -> {
            for (side in listOf(-1f, 1f)) drawRoundRect(Ink, Offset(cx + side * gap - s * 0.085f, ey - s * 0.08f), Size(s * 0.17f, s * 0.16f), CornerRadius(s * 0.03f), style = stroke)
            drawLine(Ink, Offset(cx - gap + s * 0.085f, ey - s * 0.02f), Offset(cx + gap - s * 0.085f, ey - s * 0.02f), strokeWidth = s * 0.02f)
        }
        OutfitGlasses.SHADES -> {
            for (side in listOf(-1f, 1f)) {
                val lens = Path().apply {
                    val l = cx + side * gap - s * 0.09f; val r = cx + side * gap + s * 0.09f
                    moveTo(l, ey - s * 0.06f); lineTo(r, ey - s * 0.06f); quadraticTo(r, ey + s * 0.09f, cx + side * gap, ey + s * 0.085f); quadraticTo(l, ey + s * 0.09f, l, ey - s * 0.06f); close()
                }
                drawPath(lens, Ink)
                drawLine(Color.White.copy(alpha = 0.55f), Offset(cx + side * gap - s * 0.05f, ey - s * 0.03f), Offset(cx + side * gap - s * 0.015f, ey - s * 0.03f), strokeWidth = s * 0.016f, cap = StrokeCap.Round)
            }
            drawLine(Ink, Offset(cx - gap, ey - s * 0.055f), Offset(cx + gap, ey - s * 0.055f), strokeWidth = s * 0.022f)
        }
        OutfitGlasses.MONOCLE -> {
            val c = Offset(cx + gap, ey)
            drawCircle(Color.White.copy(alpha = 0.18f), s * 0.09f, c)
            drawCircle(Color(0xFFD4A017), s * 0.09f, c, style = Stroke(width = s * 0.022f))
            drawLine(Color(0xFFD4A017), Offset(c.x + s * 0.06f, c.y + s * 0.07f), Offset(c.x + s * 0.12f, c.y + s * 0.22f), strokeWidth = s * 0.012f, cap = StrokeCap.Round)
        }
    }
}

private fun DrawScope.drawAccessory(a: OutfitAccessory, s: Float, cx: Float, cy: Float, top: Float, neck: Float) {
    when (a) {
        OutfitAccessory.NONE -> Unit
        OutfitAccessory.SCARF -> {
            val red = Color(0xFFE63946)
            drawRoundRect(red, Offset(cx - s * 0.27f, neck - s * 0.045f), Size(s * 0.54f, s * 0.09f), CornerRadius(s * 0.045f))
            drawRoundRect(Color(0xFFC1121F), Offset(cx + s * 0.08f, neck), Size(s * 0.075f, s * 0.15f), CornerRadius(s * 0.03f))
            for (k in 0..2) drawLine(Color(0xFFF1FAEE).copy(alpha = 0.85f), Offset(cx - s * 0.2f + k * s * 0.13f, neck - s * 0.04f), Offset(cx - s * 0.17f + k * s * 0.13f, neck + s * 0.04f), strokeWidth = s * 0.016f)
        }
        OutfitAccessory.BOWTIE -> {
            val red = Color(0xFFE63946)
            val y = neck
            drawPath(Path().apply { moveTo(cx, y); lineTo(cx - s * 0.11f, y - s * 0.06f); lineTo(cx - s * 0.11f, y + s * 0.06f); close() }, red)
            drawPath(Path().apply { moveTo(cx, y); lineTo(cx + s * 0.11f, y - s * 0.06f); lineTo(cx + s * 0.11f, y + s * 0.06f); close() }, red)
            drawRoundRect(Color(0xFFA4161A), Offset(cx - s * 0.025f, y - s * 0.03f), Size(s * 0.05f, s * 0.06f), CornerRadius(s * 0.012f))
        }
        OutfitAccessory.HEADPHONES -> {
            val band = Color(0xFF2B2D42)
            val span = s * 0.37f
            val arc = Path().apply { moveTo(cx - span, cy - s * 0.02f); cubicTo(cx - span, top - s * 0.12f, cx + span, top - s * 0.12f, cx + span, cy - s * 0.02f) }
            drawPath(arc, band, style = Stroke(width = s * 0.04f, cap = StrokeCap.Round))
            for (side in listOf(-1f, 1f)) drawRoundRect(Color(0xFFEF476F), Offset(cx + side * span - s * 0.055f, cy - s * 0.09f), Size(s * 0.11f, s * 0.17f), CornerRadius(s * 0.05f))
        }
        OutfitAccessory.FLOWER -> {
            val c = Offset(cx + s * 0.2f, top + s * 0.08f)
            for (k in 0 until 5) {
                val ang = k * 2f * Math.PI.toFloat() / 5f - Math.PI.toFloat() / 2f
                drawCircle(Color.White, s * 0.042f, Offset(c.x + kotlin.math.cos(ang) * s * 0.045f, c.y + kotlin.math.sin(ang) * s * 0.045f))
            }
            drawCircle(Color(0xFFFFB703), s * 0.03f, c)
        }
        OutfitAccessory.ANTENNA -> {
            val from = Offset(cx + s * 0.02f, top + s * 0.03f)
            val to = Offset(cx + s * 0.09f, top - s * 0.15f)
            drawLine(Color(0xFF2B2D42), from, to, strokeWidth = s * 0.022f, cap = StrokeCap.Round)
            drawCircle(Color(0xFFFF6B6B), s * 0.045f, to)
            drawCircle(Color.White.copy(alpha = 0.6f), s * 0.014f, Offset(to.x - s * 0.014f, to.y - s * 0.014f))
        }
    }
}

/** A hat or an antenna rises above the head: the whole figure is drawn this much smaller so it stays inside its square. */
fun outfitScale(outfit: AgentOutfit): Float =
    if (outfit.hat != OutfitHat.NONE || outfit.accessory == OutfitAccessory.ANTENNA || outfit.accessory == OutfitAccessory.HEADPHONES) 0.8f else 1f
