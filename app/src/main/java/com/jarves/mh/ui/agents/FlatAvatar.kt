package com.jarves.mh.ui.agents

import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import com.jarves.mh.outlaw.agents.AgentFace
import com.jarves.mh.outlaw.agents.AgentOutfit
import com.jarves.mh.outlaw.agents.FaceExpression
import com.jarves.mh.outlaw.agents.FaceShape
import com.jarves.mh.ui.theme.OutlawTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 2.2 « Changer l’avatar » (Guest 2026-10-26 09:56Z / 09:57Z): an agent's shape-and-face avatar; since 0.1.4 flat like
 * the mascots (Grok Bot): the chosen shape in one colour with the family's eyes for the chosen expression ([eyeLookOf])
 * and, on top, the outfit (hat, glasses, accessory). Static: costs nothing under reduced motion. Content colours.
 */
@Composable
fun FlatAvatar(face: AgentFace, size: Dp, modifier: Modifier = Modifier, outfit: AgentOutfit = AgentOutfit(), contentDescription: String? = null) {
    val dark = OutlawTheme.colors.isDark
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val a11y = if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier.clearAndSetSemantics { }
    Canvas(modifier.size(size).then(a11y)) {
        val k = outfitScale(outfit)
        val side = min(this.size.width, this.size.height)
        scale(k, k, pivot = Offset(this.size.width / 2f, (this.size.height - side) / 2f + side * 0.92f)) { drawFlatAvatar(face, dark, outfit, rtl = rtl) }
    }
}

/**
 * 2.2 B1 animations (Guest 11:11Z): the flat avatar alive — it blinks every 4 to 6 s and its face follows what the agent
 * does (réfléchit / travaille / t’attend / fini / erreur, [AgentMotion.expressionFor]) with a short crossfade. Still under
 * reduced motion: no blink, the expression simply changes.
 */
@Composable
fun AnimatedFlatAvatar(
    face: AgentFace,
    size: Dp,
    state: AgentMotion.State,
    modifier: Modifier = Modifier,
    outfit: AgentOutfit = AgentOutfit(),
    contentDescription: String? = null,
    /** Code critic B1 R2 S4: blink only where one avatar is the focus (the chat header); list rows pass false and stay idle. */
    blinks: Boolean = true,
) {
    val reduced = com.jarves.mh.ui.motion.LocalReducedMotion.current
    val shown = face.copy(expression = AgentMotion.expressionFor(state, face.expression))
    var blink by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    if (blinks && AgentMotion.blinks(reduced)) {
        androidx.compose.runtime.LaunchedEffect(face, lifecycle) {
            // Frame-clock driven (an « infinite animation » to the test clock and to idling), no delay loop; and only while
            // the screen is shown (RESUMED): off screen or in the background the frame clock is left alone.
            lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            val random = kotlin.random.Random(face.hashCode())
            var next = -1L
            var start = -1L
            while (true) {
                androidx.compose.animation.core.withInfiniteAnimationFrameMillis { now ->
                    if (next < 0L) next = now + AgentMotion.blinkGapMs(random)
                    if (now >= next) { start = now; next = now + AgentMotion.blinkGapMs(random) }
                    val b = if (start >= 0L) AgentMotion.blinkClosed(now - start) else 0f
                    if (b != blink) blink = b
                }
            }
            }
        }
    }
    // Review 0.1.4: one node says who it is and what it is doing (« au travail »…), outside the fade, so TalkBack never
    // reads two labels while the faces cross.
    val moodLabel = androidx.compose.ui.res.stringResource(moodLabelRes(AgentMotion.moodFor(state)))
    val a11y = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription; stateDescription = moodLabel }
    } else Modifier.clearAndSetSemantics { }
    androidx.compose.animation.Crossfade(
        // The face and the family's eyes for the state change together (gauntlet R1: done is « ^^ » for everyone).
        targetState = shown to AgentMotion.moodFor(state),
        animationSpec = com.jarves.mh.ui.motion.AgentSpecs.fade(AgentMotion.expressionMs(reduced)),
        label = "flat-face",
        modifier = modifier.then(a11y),
    ) { (f, mood) ->
        val dark = OutlawTheme.colors.isDark
        val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
        Canvas(Modifier.size(size).clearAndSetSemantics { }) {
            val k = outfitScale(outfit)
            val side = min(this.size.width, this.size.height)
            scale(k, k, pivot = Offset(this.size.width / 2f, (this.size.height - side) / 2f + side * 0.92f)) { drawFlatAvatar(f, dark, outfit, blink, rtl = rtl, mood = mood) }
        }
    }
}

fun DrawScope.drawFlatAvatar(face: AgentFace, dark: Boolean, outfit: AgentOutfit = AgentOutfit(), blink: Float = 0f, rtl: Boolean = false, mood: MascotMood? = null) {
    // 0.1.4 (Guest « copie Grok Bot »): the chosen shape in one flat colour with Grok's cream pill eyes; each of the ten
    // faces is its own pair of eyes ([eyeLookOf]): pills, leaning, « ^^ », wide, half shut, a wink, closed.
    val s = min(size.width, size.height)
    val ox = (size.width - s) / 2f
    val oy = (size.height - s) / 2f
    val cx = ox + s / 2f
    val cy = oy + s * 0.48f
    val pal = face.color.clayPalette()
    val color = if (dark) androidx.compose.ui.graphics.lerp(pal.base, Color.White, 0.08f) else pal.base
    val outline = faceShapePath(face.shape, s, cx, cy)
    val fig = FlatFigure(outline, color, s, cx, cy, Offset(cx, cy + s * faceOffset(face.shape)))
    val pose = MascotPose(eyeOpen = 1f - blink.coerceIn(0f, 0.88f))
    // At work, done and waiting for you, the same eyes as the mascots; otherwise the face the person chose.
    if (mood == MascotMood.WORKING || mood == MascotMood.DONE || mood == MascotMood.NEEDS_YOU) {
        drawFlatFigure(fig, mood.eyes(), pose, rtl)
    } else {
        val look = eyeLookOf(face.expression)
        drawFlatFigure(fig, look.eyes, pose, rtl, look)
    }
    if (face.shape == FaceShape.BELL) drawCircle(pal.deep, s * 0.055f, Offset(cx, cy + s * 0.37f))
    drawOutfit(outfit, null, com.jarves.mh.outlaw.agents.AgentShape.CIRCLE, s, cx, cy)
}

/** Where the eyes sit relative to the body centre (a triangle's and a drop's weight is low, a bubble's high). */
private fun faceOffset(shape: FaceShape): Float = when (shape) {
    FaceShape.TRIANGLE -> 0.10f
    FaceShape.CLOUD -> 0.06f
    FaceShape.GHOST -> -0.04f
    FaceShape.DROP -> 0.08f
    FaceShape.BELL -> 0.02f
    FaceShape.BUBBLE -> -0.04f
    FaceShape.HEART -> -0.02f
    FaceShape.STAR -> 0.03f
    else -> 0f
}

/** The body outline of [shape] in a square of side [s] centred on ([cx], [cy]). */
fun faceShapePath(shape: FaceShape, s: Float, cx: Float, cy: Float): Path = when (shape) {
    FaceShape.SQUARE -> Path().apply { val h = s * 0.38f; addRoundRect(RoundRect(Rect(cx - h, cy - h, cx + h, cy + h), CornerRadius(s * 0.17f))) }
    FaceShape.GHOST -> Path().apply {
        // A dome, straight sides, three soft scallops at the hem.
        val l = cx - s * 0.36f; val r = cx + s * 0.36f; val top = cy - s * 0.40f; val hem = cy + s * 0.30f
        moveTo(l, hem)
        lineTo(l, cy - s * 0.04f)
        cubicTo(l, top, r, top, r, cy - s * 0.04f)
        lineTo(r, hem)
        val w = (r - l) / 3f
        for (k in 0 until 3) {
            val x0 = r - k * w
            quadraticTo(x0 - w / 2f, hem + s * 0.14f, x0 - w, hem)
        }
        close()
    }
    FaceShape.BUBBLE -> {
        val box = Path().apply { addRoundRect(RoundRect(Rect(cx - s * 0.4f, cy - s * 0.34f, cx + s * 0.4f, cy + s * 0.26f), CornerRadius(s * 0.22f))) }
        val tail = Path().apply { moveTo(cx - s * 0.22f, cy + s * 0.18f); lineTo(cx - s * 0.3f, cy + s * 0.42f); lineTo(cx - s * 0.02f, cy + s * 0.22f); close() }
        Path.combine(PathOperation.Union, box, tail)
    }
    FaceShape.HEART -> Path().apply {
        // Gauntlet R3: 6 % larger, so its filled area matches the family's.
        val k = 1.06f
        val t = cy - s * 0.24f * k
        moveTo(cx, cy + s * 0.38f * k)
        cubicTo(cx - s * 0.52f * k, cy + s * 0.02f * k, cx - s * 0.42f * k, t - s * 0.2f * k, cx, t)
        cubicTo(cx + s * 0.42f * k, t - s * 0.2f * k, cx + s * 0.52f * k, cy + s * 0.02f * k, cx, cy + s * 0.38f * k)
        close()
    }
    FaceShape.STAR -> roundedStar(cx, cy + s * 0.03f, s * 0.46f, s * 0.26f, 5)
    FaceShape.CLOUD -> {
        var p = Path().apply { addRoundRect(RoundRect(Rect(cx - s * 0.42f, cy - s * 0.02f, cx + s * 0.42f, cy + s * 0.30f), CornerRadius(s * 0.16f))) }
        listOf(Triple(-0.20f, -0.02f, 0.19f), Triple(0.05f, -0.14f, 0.24f), Triple(0.26f, 0.02f, 0.16f)).forEach { (dx, dy, r) ->
            p = Path.combine(PathOperation.Union, p, Path().apply { addOval(Rect(Offset(cx + s * dx, cy + s * dy), s * r)) })
        }
        p
    }
    FaceShape.TRIANGLE -> roundedPolygonPath(listOf(Offset(cx, cy - s * 0.38f), Offset(cx + s * 0.44f, cy + s * 0.36f), Offset(cx - s * 0.44f, cy + s * 0.36f)), 0.45f)
    FaceShape.DROP -> Path().apply {
        val r = s * 0.31f; val c = Offset(cx, cy + s * 0.08f)
        moveTo(cx, cy - s * 0.42f)
        cubicTo(cx + s * 0.08f, cy - s * 0.3f, c.x + r, c.y - r * 0.6f, c.x + r, c.y)
        cubicTo(c.x + r, c.y + r * 0.56f, c.x + r * 0.56f, c.y + r, c.x, c.y + r)
        cubicTo(c.x - r * 0.56f, c.y + r, c.x - r, c.y + r * 0.56f, c.x - r, c.y)
        cubicTo(c.x - r, c.y - r * 0.6f, cx - s * 0.08f, cy - s * 0.3f, cx, cy - s * 0.42f)
        close()
    }
    FaceShape.GEAR -> {
        var p = Path().apply { addOval(Rect(Offset(cx, cy), s * 0.33f)) }
        for (i in 0 until 8) {
            val a = i * PI.toFloat() / 4f
            val tx = cx + cos(a) * s * 0.36f; val ty = cy + sin(a) * s * 0.36f
            val tooth = Path().apply { addOval(Rect(Offset(tx, ty), s * 0.085f)) }
            p = Path.combine(PathOperation.Union, p, tooth)
        }
        p
    }
    FaceShape.BELL -> Path().apply {
        moveTo(cx - s * 0.42f, cy + s * 0.3f)
        quadraticTo(cx - s * 0.32f, cy + s * 0.22f, cx - s * 0.3f, cy + s * 0.02f)
        cubicTo(cx - s * 0.3f, cy - s * 0.42f, cx + s * 0.3f, cy - s * 0.42f, cx + s * 0.3f, cy + s * 0.02f)
        quadraticTo(cx + s * 0.32f, cy + s * 0.22f, cx + s * 0.42f, cy + s * 0.3f)
        quadraticTo(cx + s * 0.44f, cy + s * 0.35f, cx + s * 0.38f, cy + s * 0.35f)
        lineTo(cx - s * 0.38f, cy + s * 0.35f)
        quadraticTo(cx - s * 0.44f, cy + s * 0.35f, cx - s * 0.42f, cy + s * 0.3f)
        close()
    }
}

private fun roundedStar(cx: Float, cy: Float, outer: Float, inner: Float, n: Int): Path {
    val pts = List(2 * n) { i ->
        val a = -PI.toFloat() / 2f + i * PI.toFloat() / n
        val r = if (i % 2 == 0) outer else inner
        Offset(cx + cos(a) * r, cy + sin(a) * r)
    }
    return roundedPolygonPath(pts, 0.35f)
}

/** A polygon through [pts] whose corners are rounded over [round] of each half-edge. */
private fun roundedPolygonPath(pts: List<Offset>, round: Float): Path = Path().apply {
    val n = pts.size
    for (i in 0 until n) {
        val p = pts[i]; val prev = pts[(i + n - 1) % n]; val next = pts[(i + 1) % n]
        val a = p + (prev - p) * (round * 0.5f)
        val b = p + (next - p) * (round * 0.5f)
        if (i == 0) moveTo(a.x, a.y) else lineTo(a.x, a.y)
        quadraticTo(p.x, p.y, b.x, b.y)
    }
    close()
}
