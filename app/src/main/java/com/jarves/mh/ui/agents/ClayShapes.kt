package com.jarves.mh.ui.agents

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.AgentShape
import com.jarves.mh.ui.theme.OutlawTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/**
 * 2.0.0-beta2 agents B: the creator's colour row and shape row. A mascot recoloured with an [AgentHue], or one of the
 * simple shapes (circle, rounded square, squircle), drawn in the same clay as Mascots.kt: lit top left, a darker side,
 * a soft highlight, a contact shadow and the same round dark eyes with their white catchlight. Static (no motion), so it
 * costs nothing in Allégé and under reduced motion.
 */
fun AgentHue.clayPalette(): MascotPalette = when (this) {
    AgentHue.INDIGO -> MascotPalette(Color(0xFFA9A6FF), Color(0xFF6E6AF0), Color(0xFF4440B8))
    AgentHue.BLUE -> MascotPalette(Color(0xFF93BCFF), Color(0xFF4C8DF6), Color(0xFF2A5FC4))
    AgentHue.TEAL -> MascotPalette(Color(0xFF8DE6F0), Color(0xFF2FB5C9), Color(0xFF1A7F90))
    AgentHue.EMERALD -> MascotPalette(Color(0xFF80D99D), Color(0xFF37A95E), Color(0xFF1F743D))
    AgentHue.AMBER -> MascotPalette(Color(0xFFFFE08A), Color(0xFFF8BD2C), Color(0xFFCB8A08))
    AgentHue.CORAL -> MascotPalette(Color(0xFFFF9A8C), Color(0xFFEA5444), Color(0xFFB3322A))
    AgentHue.PINK -> MascotPalette(Color(0xFFFFA8C4), Color(0xFFEC5C8E), Color(0xFFB22D5F))
    AgentHue.GRAPHITE -> MascotPalette(Color(0xFFB9B9C2), Color(0xFF7D7D88), Color(0xFF4C4C55))
    AgentHue.VIOLET -> MascotPalette(Color(0xFFC4B5FD), Color(0xFF8B5CF6), Color(0xFF5B21B6))
    AgentHue.SKY -> MascotPalette(Color(0xFF7DD3FC), Color(0xFF0EA5E9), Color(0xFF075985))
}

/** The outline of a simple shape in a square of side [s] centred on ([cx], [cy]). */
/**
 * 0.2.0 audit A2: Rétro-ingénierie's own Grok-flat shape — a soft diamond (a square on its point, corners well rounded),
 * a silhouette no mascot and no editor shape uses. Same filled area as the family (±7 %).
 */
fun retroDiamondPath(s: Float, cx: Float, cy: Float): Path =
    roundedCornersPath(listOf(Offset(cx, cy - s * 0.45f), Offset(cx + s * 0.45f, cy), Offset(cx, cy + s * 0.45f), Offset(cx - s * 0.45f, cy)), s * 0.14f)

/** Where Rétro's eyes sit on its diamond: centred, a little smaller and closer (the diamond narrows away from the middle). */
internal val RETRO_FACE = FaceSpot(0f, 0.01f, eyeW = 0.95f, eyeH = 1.05f, gapK = 0.82f)

fun clayShapePath(shape: AgentShape, s: Float, cx: Float, cy: Float): Path = when (shape) {
    AgentShape.CIRCLE -> Path().apply { addOval(Rect(Offset(cx, cy), s * 0.40f)) }
    AgentShape.ROUNDED -> Path().apply {
        val h = s * 0.39f
        addRoundRect(RoundRect(Rect(cx - h, cy - h, cx + h, cy + h), CornerRadius(s * 0.16f, s * 0.16f)))
    }
    AgentShape.SQUIRCLE -> Path().apply {
        // A superellipse (n = 4): flatter sides than the circle, rounder corners than the square.
        val r = s * 0.41f
        val n = 4.0
        for (i in 0..160) {
            val t = i / 160.0 * 2.0 * PI
            val c = cos(t); val sn = sin(t)
            val x = cx + r * (abs(c).pow(2.0 / n) * sign(c)).toFloat()
            val y = cy + r * (abs(sn).pow(2.0 / n) * sign(sn)).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
}

/**
 * A clay figure: [mascot]'s body in [palette], or [shape] in [palette] (one of the two is set). Same eyes as the
 * mascots, open and looking ahead.
 */
@Composable
fun ClayFigure(
    palette: MascotPalette,
    size: Dp,
    modifier: Modifier = Modifier,
    mascot: AgentMascot? = null,
    shape: AgentShape? = null,
    contentDescription: String? = null,
    outfit: com.jarves.mh.outlaw.agents.AgentOutfit = com.jarves.mh.outlaw.agents.AgentOutfit(),
    /** 0.2.0 audit A2: the Rétro-ingénierie agent's soft diamond. */
    retro: Boolean = false,
) {
    val dark = OutlawTheme.colors.isDark
    val a11y = if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier.clearAndSetSemantics { }
    Canvas(modifier.size(size).then(a11y)) {
        // 2.2: a hat or an antenna rises above the head: the dressed figure is drawn smaller about its feet.
        val k = outfitScale(outfit)
        val box = this.size
        val side = kotlin.math.min(box.width, box.height)
        scale(k, k, pivot = Offset(box.width / 2f, (box.height - side) / 2f + side * 0.905f)) {
            drawClayFigure(palette, dark, mascot, shape ?: AgentShape.CIRCLE, retro = retro)
            val ox = (box.width - side) / 2f
            val oy = (box.height - side) / 2f
            drawOutfit(outfit, mascot, if (mascot == null) shape ?: AgentShape.CIRCLE else null, side, ox + side / 2f, oy + side * 0.48f)
        }
    }
}

fun DrawScope.drawClayFigure(pal: MascotPalette, dark: Boolean, mascot: AgentMascot?, shape: AgentShape, signature: Boolean = true, retro: Boolean = false) {
    // 0.1.4 (Guest « copie Grok Bot »): the shape in one flat colour (the hue's base) with two cream pill eyes, like the
    // mascots ([drawFlatFigure]). [signature] is kept for callers; flat figures wear no accessory of their own.
    val s = min(size.width, size.height)
    val ox = (size.width - s) / 2f
    val oy = (size.height - s) / 2f
    val cx = ox + s / 2f
    val cy = oy + s * 0.48f
    val outline = when {
        retro -> retroDiamondPath(s, cx, cy)
        mascot != null -> mascotBodyPath(mascot, s, cx, cy)
        else -> clayShapePath(shape, s, cx, cy)
    }
    val spot = when {
        retro -> RETRO_FACE
        mascot != null -> faceSpot(mascot)
        else -> FaceSpot(0f, 0.02f)
    }
    val color = if (dark) lerp(pal.base, Color.White, 0.08f) else pal.base
    drawFlatFigure(FlatFigure(outline, color, s, cx, cy, Offset(cx + spot.x * s, cy + spot.y * s), spot.eyeW, spot.eyeH, spot.gapK), MascotEyes.PILLS)
}
