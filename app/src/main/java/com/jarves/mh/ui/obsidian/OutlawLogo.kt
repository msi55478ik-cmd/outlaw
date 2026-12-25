package com.jarves.mh.ui.obsidian

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import com.jarves.mh.ui.motion.Beta2Motion
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * beta2 logo (Guest 2026-10-24, option A): an open ring and its satellite dot, drawn from the SVG's own geometry
 * (1024 box: ring centre 512,512, radius 318, stroke 170, round caps, from −15.3° clockwise over 274.6°; dot at
 * 684.22,236.38, radius 90). Plain Canvas drawing (a sweep-gradient brush at most), never a RuntimeShader.
 */
@Immutable
object OutlawLogoGeometry {
    const val BOX = 1024f
    const val CX = 512f
    const val CY = 512f
    const val RADIUS = 318f
    const val STROKE = 170f
    const val START_DEG = -15.2997f
    const val SWEEP_DEG = 274.6f
    const val DOT_X = 684.22f
    const val DOT_Y = 236.38f
    const val DOT_R = 90f

    /** The arc's end angle (degrees, clockwise from 3 o'clock): it lands on the SVG's end point (452.96, 199.53). */
    val END_DEG: Float get() = START_DEG + SWEEP_DEG

    /** Light: ring #111113 + dot #059669; Dark: white ring + dot #10B981 (lockup A). */
    fun ring(dark: Boolean): Color = if (dark) Color.White else Color(0xFF111113)
    // 0.2.5 (Guest Nov 6 « enlève l'émeraude comme le point »): the dot is the spatial accent (light: its disc tone).
    fun dot(dark: Boolean): Color = if (dark) com.jarves.mh.ui.theme.Spatial.accent(true) else com.jarves.mh.ui.theme.Spatial.disc(false)
    /** Busy sweep: the spatial dot → amber (#D97706 on light). */
    fun busyFrom(dark: Boolean): Color = dot(dark)
    fun busyTo(dark: Boolean): Color = if (dark) Color(0xFFF59E0B) else Color(0xFFD97706)
    /** Smoked glass (B) ring alpha, top → bottom: white .40 → .18 on dark, #111113 .55 → .30 on Warm Paper. */
    fun glassAlphas(dark: Boolean): Pair<Float, Float> = if (dark) 0.40f to 0.18f else 0.55f to 0.30f
}

const val LOGO_TAG = "outlaw-logo"

/** The smoked-glass specular runs from 190° over 60° (to 250°), inside the ring's own span (−15.3° … 259.3°). */
internal const val SPECULAR_FROM_DEG = 190f
internal const val SPECULAR_SWEEP_DEG = 60f

enum class LogoState { IDLE, BUSY }

/**
 * The home's mark. Idle: style A (smoked-glass B when [glass]), the dot breathes (alpha / scale 1 → 0.6 → 1, 2.4 s;
 * it starts full, so a still frame is the A mark).
 * Busy (an agent thinking, editing or building): the ring carries an emerald → amber sweep that turns along the arc
 * (1.6 s a turn, linear) and the dot bounces. Idle ↔ busy crossfade in 250 ms. Reduced motion: style A, still.
 */
@Composable
fun OutlawLogoMark(size: Dp, busy: Boolean, modifier: Modifier = Modifier, glass: Boolean = false, label: String? = null) {
    val dark = OutlawTheme.colors.isDark
    val reduced = LocalReducedMotion.current
    val state = if (busy) LogoState.BUSY else LogoState.IDLE
    Box(
        modifier
            .size(size)
            .testTag(LOGO_TAG)
            .semantics {
                stateDescription = state.name
                if (label != null) contentDescription = label
            },
    ) {
        Crossfade(state, animationSpec = Beta2Motion.logoCrossfade(), label = "logo-state") { s ->
            if (reduced) {
                Canvas(Modifier.size(size)) { drawLogo(dark, glass = false, busyPhase = null, dotScale = 1f, dotAlpha = 1f, dotLift = 0f) }
            } else if (s == LogoState.BUSY) {
                val t = rememberInfiniteTransition(label = "logo-busy")
                val turn = t.animateFloat(0f, 360f, Beta2Motion.logoTurn(), label = "logo-turn").value
                val bounce = t.animateFloat(0f, 1f, Beta2Motion.logoBounce(), label = "logo-bounce").value
                Canvas(Modifier.size(size)) { drawLogo(dark, glass, busyPhase = turn, dotScale = 1f, dotAlpha = 1f, dotLift = bounce) }
            } else {
                val breath = rememberInfiniteTransition(label = "logo-idle").animateFloat(1f, 0.6f, Beta2Motion.logoBreath(), label = "logo-breath").value
                Canvas(Modifier.size(size)) { drawLogo(dark, glass, busyPhase = null, dotScale = breath, dotAlpha = breath, dotLift = 0f) }
            }
        }
    }
}

/** Draws the mark in this scope's square (1024 box scaled to it). */
internal fun DrawScope.drawLogo(dark: Boolean, glass: Boolean, busyPhase: Float?, dotScale: Float, dotAlpha: Float, dotLift: Float) {
    val k = size.minDimension / OutlawLogoGeometry.BOX
    val c = Offset(OutlawLogoGeometry.CX * k, OutlawLogoGeometry.CY * k)
    val r = OutlawLogoGeometry.RADIUS * k
    val stroke = Stroke(width = OutlawLogoGeometry.STROKE * k, cap = StrokeCap.Round)
    val topLeft = Offset(c.x - r, c.y - r)
    val arcSize = Size(2 * r, 2 * r)
    if (busyPhase != null) {
        // The gradient turns, the arc stays: rotate the canvas by the phase and draw the arc that much earlier.
        rotate(busyPhase, c) {
            drawArc(
                Brush.sweepGradient(
                    0f to OutlawLogoGeometry.busyFrom(dark),
                    0.5f to OutlawLogoGeometry.busyTo(dark),
                    1f to OutlawLogoGeometry.busyFrom(dark),
                    center = c,
                ),
                OutlawLogoGeometry.START_DEG - busyPhase, OutlawLogoGeometry.SWEEP_DEG, false, topLeft, arcSize, style = stroke,
            )
        }
    } else {
        val ring = OutlawLogoGeometry.ring(dark)
        if (glass) {
            // Smoked glass (B): a translucent ring, lighter at the top than at the bottom, like light through glass.
            val (top, bottom) = OutlawLogoGeometry.glassAlphas(dark)
            drawArc(
                Brush.verticalGradient(0f to ring.copy(alpha = top), 1f to ring.copy(alpha = bottom), startY = c.y - r, endY = c.y + r),
                OutlawLogoGeometry.START_DEG, OutlawLogoGeometry.SWEEP_DEG, false, topLeft, arcSize, style = stroke,
            )
        } else {
            drawArc(ring, OutlawLogoGeometry.START_DEG, OutlawLogoGeometry.SWEEP_DEG, false, topLeft, arcSize, style = stroke)
        }
        if (glass) {
            // Smoked glass (B): a 1 dp specular line along the ring's outer top-left edge — it stays on the ring and
            // stops before the opening (the arc ends at 259.3°), so it never draws across the gap by the dot.
            val rr = r + OutlawLogoGeometry.STROKE * k * 0.36f
            drawArc(
                GlassSpecular.of(dark).copy(alpha = if (dark) 0.9f else 0.95f),
                SPECULAR_FROM_DEG, SPECULAR_SWEEP_DEG, false, Offset(c.x - rr, c.y - rr), Size(2 * rr, 2 * rr),
                style = Stroke(width = 1f * density, cap = StrokeCap.Round),
            )
        }
    }
    val dot = Offset(OutlawLogoGeometry.DOT_X * k, OutlawLogoGeometry.DOT_Y * k - dotLift * 36f * k)
    drawCircle(OutlawLogoGeometry.dot(dark).copy(alpha = dotAlpha.coerceIn(0f, 1f)), OutlawLogoGeometry.DOT_R * k * dotScale, dot)
}
