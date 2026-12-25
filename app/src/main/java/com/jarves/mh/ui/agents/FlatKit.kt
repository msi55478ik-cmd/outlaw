package com.jarves.mh.ui.agents

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.AgentOutfit
import com.jarves.mh.outlaw.agents.FaceExpression
import kotlin.math.max
import kotlin.math.min

/*
 * 0.1.4 (Guest 2026-11-01 13:22 « Pourquoi tes mascottes brillent autant… Copie plutôt Grok Bot. Les mêmes. »): every
 * agent figure is drawn like Grok Bot's — ONE flat shape in ONE solid colour (no gradient, no sheen, no shadow, no
 * feet, no accessory) with two cream pill eyes, close together. What it does shows only in the eyes and the motion:
 * au repos des pilules (clignement, flottement lent), au travail les yeux penchés sur le côté (petit balancement), fini
 * deux arcs « ^^ » (petit saut), t’attend de grands yeux qui te regardent. The six mascots, the recoloured mascots and
 * shapes (ClayShapes.kt) and the shape-and-face avatars (FlatAvatar.kt) all go through [drawFlatFigure].
 * Drawn on the Canvas: no bitmap, no image asset; the outline is built once per size (drawWithCache in [Mascot]).
 */

/**
 * One distinct Grok-like shape per mascot (the agent is told apart by its shape first, then its colour), and none of them
 * is a shape the face editor offers (root 2026-11-01: Todd, a green cloud the person made, must never look like a
 * built-in), so an agent someone creates can never pass for Jules or Stitch.
 */
enum class MascotSilhouette { BLOB, HOUSE, STADIUM, FLOWER, DOME, HEXAGON }

fun AgentMascot.silhouette(): MascotSilhouette = when (this) {
    AgentMascot.JULES -> MascotSilhouette.BLOB
    AgentMascot.MARINER -> MascotSilhouette.HOUSE
    AgentMascot.ASTRA -> MascotSilhouette.STADIUM
    AgentMascot.OPAL -> MascotSilhouette.FLOWER
    AgentMascot.STITCH -> MascotSilhouette.DOME
    AgentMascot.WHISK -> MascotSilhouette.HEXAGON
}

/**
 * Grok's eyes: two upright ovals, the ovals glancing down aside, two « ^^ » arches (only when a job is done), round wide
 * ovals, half ovals, a wink, closed, short raised ovals (a smile without the arches).
 */
enum class MascotEyes { PILLS, LOOK_ASIDE, ARCHES, WIDE, HALF, WINK, CLOSED, SMILE }

/** The eyes each mood wears: at rest pills, at work looking aside, done « ^^ », waiting for you wide, on a problem half shut. */
fun MascotMood.eyes(): MascotEyes = when (this) {
    MascotMood.IDLE -> MascotEyes.PILLS
    MascotMood.THINKING -> MascotEyes.LOOK_ASIDE
    MascotMood.WORKING -> MascotEyes.LOOK_ASIDE
    MascotMood.DONE -> MascotEyes.ARCHES
    MascotMood.NEEDS_YOU -> MascotEyes.WIDE
    MascotMood.ERROR -> MascotEyes.HALF
}

/** Eyes of a shape-and-face avatar: each of the ten faces its own Grok eyes (kind, lean in degrees, where they sit). */
data class EyeLook(val eyes: MascotEyes, val tilt: Float = 0f, val dx: Float = 0f, val dy: Float = 0f)

fun eyeLookOf(e: FaceExpression): EyeLook = when (e) {
    FaceExpression.CALM -> EyeLook(MascotEyes.PILLS)
    FaceExpression.FOCUSED -> EyeLook(MascotEyes.LOOK_ASIDE)
    FaceExpression.SKEPTICAL -> EyeLook(MascotEyes.HALF, -12f, 0.05f, 0f)
    FaceExpression.DETERMINED -> EyeLook(MascotEyes.PILLS, 10f, 0f, 0.02f)
    FaceExpression.SURPRISED -> EyeLook(MascotEyes.WIDE)
    // « ^^ » means « fini » for the whole family (gauntlet R1): a happy resting face smiles with short raised ovals.
    FaceExpression.HAPPY -> EyeLook(MascotEyes.SMILE, 0f, 0f, -0.02f)
    FaceExpression.WINK -> EyeLook(MascotEyes.WINK)
    FaceExpression.GRUMPY -> EyeLook(MascotEyes.HALF, 12f, 0f, 0.04f)
    FaceExpression.SLEEPY -> EyeLook(MascotEyes.CLOSED, 0f, 0f, 0.04f)
    FaceExpression.ANGRY -> EyeLook(MascotEyes.PILLS, -12f, 0f, 0.03f)
}

/** Dot's 30 fps cap: at 60, 90 or 120 Hz the mascot's pose is computed (and drawn) about 30 times a second. */
object MascotFrames {
    const val FRAME_MS = 33L
    private const val SLACK_MS = 4L

    fun due(last: Long, now: Long): Boolean = last < 0L || now - last >= FRAME_MS - SLACK_MS
}

object FlatKit {
    /** Grok's eye colour: a warm cream, never pure white. */
    val EyeCream = Color(0xFFFBF8F2)

    /** Eyes a little bigger in small rows (≤ 32 dp), so the face survives at 24 dp. */
    fun eyeBoost(sizeDp: Float): Float = if (sizeDp <= 32f) 1.2f else 1f

    /** The outfit the person chose is drawn over the flat figure (hat, glasses, accessory); nothing else is added. */
    fun drawsOutfit(outfit: AgentOutfit): Boolean = !outfit.isEmpty
}

/**
 * A flat figure that depends only on its shape, colour and size: the outline in its square (side [s], centre
 * ([cx], [cy])), its colour, where its face sits ([face], in pixels) and how its eyes are sized.
 */
class FlatFigure(
    val outline: Path,
    val color: Color,
    val s: Float,
    val cx: Float,
    val cy: Float,
    val face: Offset,
    /** Eyes sized to the shape (Grok: wider on the house and the square, taller on the pill). */
    val eyeW: Float = 1f,
    val eyeH: Float = 1f,
    /** How far apart the eyes sit, relative to the family's spacing. */
    val gapK: Float = 1f,
) {
    /** Grok's whites lean towards the body: white with 7 % of the body's colour. */
    val eyeColor: Color = androidx.compose.ui.graphics.lerp(Color.White, color, 0.07f)

    /** The outline as a region, built on first use (only the glancing eyes ask), to keep the eyes inside the body. */
    internal val region: android.graphics.Region by lazy {
        val b = outline.getBounds()
        android.graphics.Region().apply {
            setPath(outline.asAndroidPath(), android.graphics.Region(b.left.toInt() - 1, b.top.toInt() - 1, b.right.toInt() + 1, b.bottom.toInt() + 1))
        }
    }
}

/**
 * Draws [fig] with [eyes]: [pose] moves the eyes (look, blink, size); [rtl] mirrors where they look and lean, so an
 * agent looks towards the text in Arabic too.
 */
fun DrawScope.drawFlatFigure(fig: FlatFigure, eyes: MascotEyes, pose: MascotPose = MascotPose.REST, rtl: Boolean = false, look: EyeLook? = null) {
    drawPath(fig.outline, fig.color)
    val s = fig.s
    val mirror = if (rtl) -1f else 1f
    val boost = FlatKit.eyeBoost(s / density)
    val small = boost > 1f
    // Gauntlet R1: ovals (width ≈ 0.55 × height) spaced like Grok's, never two pause bars.
    val w = s * 0.11f * pose.eyeScale * boost * fig.eyeW
    val h = s * 0.20f * pose.eyeScale * boost * fig.eyeH
    val gap = s * 0.205f * boost * fig.gapK
    val base = Offset(
        fig.face.x + mirror * (pose.eyeX * s * 0.05f + (look?.dx ?: 0f) * s),
        fig.face.y + pose.eyeY * s * 0.04f + (look?.dy ?: 0f) * s,
    )
    val open = max(0.12f, pose.eyeOpen)
    val c = fig.eyeColor
    // [tilt] is the pair's lean (mirrored in RTL with the gaze); [own] is one eye's lean against the other, symmetric
    // already, so it is never mirrored (review 0.1.4: half-shut eyes kept their expression in Arabic).
    fun oval(center: Offset, pw: Float, ph: Float, tilt: Float, own: Float = 0f) {
        val hh = max(pw * 0.5f, ph * open)
        rotate(mirror * tilt + own, pivot = center) {
            drawRoundRect(c, Offset(center.x - pw / 2f, center.y - hh / 2f), Size(pw, hh), CornerRadius(pw / 2f, pw / 2f))
        }
    }
    // Grok's « ^^ »: a fat half-ring with round ends, the stroke ≈ 0.38 of its width and a narrow open middle, about 0.6
    // as tall as wide (gauntlet R3, R4).
    fun arch(center: Offset) {
        val aw = s * 0.21f * boost; val th = max(2f * density, aw * 0.38f); val ah = aw * 0.6f
        drawArc(
            c, startAngle = 180f, sweepAngle = 180f, useCenter = false,
            topLeft = Offset(center.x - aw / 2f + th / 2f, center.y - ah / 2f + th / 2f), size = Size(aw - th, (ah - th / 2f) * 2f),
            style = Stroke(width = th, cap = StrokeCap.Round),
        )
    }
    val tilt = (look?.tilt ?: 0f)
    when (eyes) {
        MascotEyes.PILLS -> for (side in SIDES) oval(Offset(base.x + side * gap / 2f, base.y), w, h, tilt)
        // Upright ovals glancing to the lower corner (the reading side's start), a little shorter; never « „ ».
        // Small figures glance less far, and the pair never leaves the middle of the body, so the eyes stay well inside
        // the shape even when the face sits off-centre (gauntlet R3).
        MascotEyes.LOOK_ASIDE -> {
            val g = lookAsideCenter(fig, base, mirror, small, gap, w, h * (if (small) 0.82f else 0.92f))
            for (side in SIDES) oval(Offset(g.x + side * gap / 2f, g.y), w, h * (if (small) 0.82f else 0.92f), 8f)
        }
        // The « ^^ » pair steps back inside the body too when the face sits off-centre (Jules at 110 dp).
        MascotEyes.ARCHES -> {
            val aw = s * 0.21f * boost
            val g = nudgeInside(fig, base.x, base.y + s * 0.01f, gap * 1.24f, aw, aw * 0.6f)
            for (side in SIDES) arch(Offset(g.x + side * gap * 0.62f, g.y))
        }
        MascotEyes.WIDE -> {
            val ww = w * (if (small) 1.3f else 1.45f)
            // At least 0.4 of an eye's width between the two (gauntlet R4).
            val half = max(gap * 0.64f, ww * 0.7f)
            for (side in SIDES) oval(Offset(base.x + side * half, base.y - s * 0.01f), ww, h * 1.1f, 0f)
        }
        MascotEyes.HALF -> for (side in SIDES) oval(Offset(base.x + side * gap / 2f, base.y + h * 0.18f), w, h * 0.55f, tilt, side * -8f)
        // The closed eye is a shallow « ‿ » at the open eye's middle height, as thick as the « ^^ » (gauntlet R3, R4).
        MascotEyes.WINK -> {
            oval(Offset(base.x - mirror * gap / 2f, base.y), w, h, 0f)
            val cw = w * 1.5f; val th = max(1.5f * density, s * 0.21f * boost * 0.3f); val ch = cw * 0.35f
            val cc = Offset(base.x + mirror * gap / 2f, base.y)
            drawArc(
                c, startAngle = 0f, sweepAngle = 180f, useCenter = false,
                topLeft = Offset(cc.x - cw / 2f + th / 2f, cc.y - ch), size = Size(cw - th, ch * 2f),
                style = Stroke(width = th, cap = StrokeCap.Round),
            )
        }
        MascotEyes.CLOSED -> for (side in SIDES) {
            val cc = Offset(base.x + side * gap * 0.6f, base.y)
            drawRoundRect(c, Offset(cc.x - s * 0.07f, cc.y - w * 0.4f), Size(s * 0.14f, w * 0.8f), CornerRadius(w * 0.4f, w * 0.4f))
        }
        // A happy resting face: the family's ovals and a small cream smile under them (no « ^^ », which means done).
        MascotEyes.SMILE -> {
            for (side in SIDES) oval(Offset(base.x + side * gap / 2f, base.y), w * 1.05f, h * 0.82f, 0f)
            val sw = gap * 0.5f; val th = max(1.5f * density, w * 0.32f)
            drawArc(
                c, startAngle = 20f, sweepAngle = 140f, useCenter = false,
                topLeft = Offset(base.x - sw / 2f, base.y + h * 0.42f - sw * 0.25f), size = Size(sw, sw * 0.5f),
                style = Stroke(width = th, cap = StrokeCap.Round),
            )
        }
    }
}

private val SIDES = floatArrayOf(-1f, 1f)

/**
 * Where the glancing pair sits: towards the lower reading corner, but both eyes — [gap] apart, [w] × [h] each — always
 * stay inside the body's outline (0.2.0, root steer: Jules's left eye poked past the blob's edge in the working pose at
 * 110 dp, where the blob tapers). The bounds give a first clamp; then the pair steps back towards the face's middle until
 * every edge and corner of both eyes is inside the outline (read from a region built once per figure).
 */
internal fun lookAsideCenter(fig: FlatFigure, base: Offset, mirror: Float, small: Boolean, gap: Float, w: Float, h: Float): Offset {
    val s = fig.s
    val gx = if (small) 0.085f else 0.10f; val gy = if (small) 0.05f else 0.07f
    val b = fig.outline.getBounds()
    val halfSpan = gap / 2f + w * 0.75f
    val inset = s * 0.04f
    val lo = maxOf(fig.cx - s * 0.13f, b.left + inset + halfSpan)
    val hi = minOf(fig.cx + s * 0.13f, b.right - inset - halfSpan)
    var px = if (lo <= hi) (base.x - mirror * s * gx).coerceIn(lo, hi) else (b.left + b.right) / 2f
    var py = min(base.y + s * gy, fig.cy + s * 0.12f)
    val home = Offset(fig.face.x.coerceIn(lo.coerceAtMost(hi), hi.coerceAtLeast(lo)), fig.face.y)
    return nudgeInside(fig, px, py, gap, w, h, home)
}

/** Steps the pair at ([px], [py]) back towards [home] (the body's middle by default) until both eyes are inside. */
internal fun nudgeInside(fig: FlatFigure, px0: Float, py0: Float, gap: Float, w: Float, h: Float, home: Offset = Offset(fig.cx, fig.face.y)): Offset {
    var px = px0; var py = py0
    repeat(12) {
        if (eyesInside(fig, px, py, gap, w, h)) return Offset(px, py)
        px += (home.x - px) * 0.25f; py += (home.y - py) * 0.25f
    }
    return Offset(px, py)
}

/** True when both eyes (edges and rounded corners, a hair of margin) lie inside [fig]'s outline. */
internal fun eyesInside(fig: FlatFigure, px: Float, py: Float, gap: Float, w: Float, h: Float): Boolean {
    val r = fig.region
    val m = fig.s * 0.015f
    for (side in SIDES) {
        val x = px + side * gap / 2f
        val ex = w / 2f + m; val ey = h / 2f + m
        val pts = floatArrayOf(x - ex, py, x + ex, py, x, py - ey, x, py + ey, x - ex * 0.8f, py + ey * 0.8f, x + ex * 0.8f, py + ey * 0.8f, x - ex * 0.8f, py - ey * 0.8f, x + ex * 0.8f, py - ey * 0.8f)
        var i = 0
        while (i < pts.size) { if (!r.contains(pts[i].toInt(), pts[i + 1].toInt())) return false; i += 2 }
    }
    return true
}


/** Builds the outline [Path] of a regular polygon with rounded corners (Grok's hexagon), or of [pts] given in order. */
internal fun roundedCornersPath(pts: List<Offset>, radius: Float): Path = Path().apply {
    val n = pts.size
    for (i in 0 until n) {
        val p = pts[i]; val prev = pts[(i + n - 1) % n]; val next = pts[(i + 1) % n]
        val toPrev = (prev - p).let { it / it.getDistance() } * radius
        val toNext = (next - p).let { it / it.getDistance() } * radius
        val a = p + toPrev; val b = p + toNext
        if (i == 0) moveTo(a.x, a.y) else lineTo(a.x, a.y)
        quadraticTo(p.x, p.y, b.x, b.y)
    }
    close()
}

/** The union of circles [c] (x, y, r in pixels): Grok's flower. */
internal fun circlesPath(c: List<Triple<Float, Float, Float>>): Path {
    var out = Path()
    c.forEachIndexed { i, (x, y, r) ->
        val o = Path().apply { addOval(Rect(Offset(x, y), r)) }
        out = if (i == 0) o else Path.combine(androidx.compose.ui.graphics.PathOperation.Union, out, o)
    }
    return out
}
