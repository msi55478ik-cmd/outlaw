package com.jarves.mh.ui.agents

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.obsidian.drawLogo
import com.jarves.mh.ui.motion.OutlawSprings
import com.jarves.mh.ui.motion.motionSpec
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.delay
import kotlin.math.abs

/*
 * 2.0.0-beta2 launch scenes (Guest 2026-10-25 08:11Z « Tu n'as pas changé ce écran de démarrage »): the Liquid Glass
 * backdrop, the glass app tile with the Outlaw mark, and the mascot parade. Gradients and translucent fills only (no
 * shader, no blur), so « Allégé » draws them as they are.
 */

/** Soft colour light behind glass: three blurred-looking blobs made of radial gradients on the theme background. */
@Composable
fun LiquidBackdrop(modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val a = if (c.isDark) 0.20f else 0.14f
    Canvas(modifier.fillMaxSize().background(c.background)) {
        val w = size.width; val h = size.height
        fun blob(color: Color, x: Float, y: Float, r: Float) = drawCircle(
            Brush.radialGradient(0f to color.copy(alpha = a), 1f to color.copy(alpha = 0f), center = Offset(x, y), radius = r),
            radius = r, center = Offset(x, y),
        )
        blob(AgentMascot.JULES.palette().base, w * 0.12f, h * 0.22f, w * 0.75f)
        blob(AgentMascot.OPAL.palette().base, w * 0.95f, h * 0.38f, w * 0.65f)
        blob(AgentMascot.ASTRA.palette().base, w * 0.30f, h * 0.86f, w * 0.70f)
        blob(AgentMascot.MARINER.palette().base, w * 0.92f, h * 0.95f, w * 0.45f)
    }
}

/** The Outlaw mark on a glass squircle (the app icon's shape), over a soft halo; [appear] 0..1 drives the entrance. */
@Composable
fun GlassAppTile(size: Dp, modifier: Modifier = Modifier, appear: Float = 1f) {
    val c = OutlawTheme.colors
    val shape = ContinuousCornerShape(size * 0.27f)
    Box(modifier.size(size * 1.9f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size * 1.9f).graphicsLayer { alpha = appear }) {
            drawCircle(
                Brush.radialGradient(
                    0f to (if (c.isDark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.95f)),
                    0.55f to (if (c.isDark) Color.White.copy(alpha = 0.03f) else Color.White.copy(alpha = 0.35f)),
                    1f to Color.Transparent,
                ),
            )
        }
        Box(
            Modifier
                .graphicsLayer {
                    val s = 0.78f + 0.22f * appear
                    scaleX = s; scaleY = s; alpha = appear.coerceIn(0f, 1f)
                }
                .size(size)
                .shadow(if (c.isDark) 0.dp else 18.dp, shape, ambientColor = Color.Black.copy(alpha = 0.10f), spotColor = Color.Black.copy(alpha = 0.16f))
                .clip(shape)
                .background(
                    Brush.verticalGradient(
                        if (c.isDark) listOf(Color(0xFF26262C), Color(0xFF141418)) else listOf(Color.White, Color(0xFFF1EFEA)),
                    ),
                )
                .border(
                    0.75.dp,
                    Brush.verticalGradient(
                        if (c.isDark) listOf(Color.White.copy(alpha = 0.26f), Color.White.copy(alpha = 0.04f)) else listOf(Color.White, Color.Black.copy(alpha = 0.06f)),
                    ),
                    shape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            // The A mark (the home's mark, still): the same art as the home, never pulsing here.
            val dark = c.isDark
            Canvas(Modifier.size(size * 0.62f)) { drawLogo(dark, glass = false, busyPhase = null, dotScale = 1f, dotAlpha = 1f, dotLift = 0f) }
        }
    }
}

/**
 * The six mascots in a gentle arc, each entering one after the other (a spring rise), then living their idle life.
 * Reduced motion: they are simply there, still.
 */
@Composable
fun MascotParade(size: Dp, modifier: Modifier = Modifier, gap: Dp = 6.dp, arc: Dp = 10.dp, startDelayMs: Long = 250L) {
    val reduced = LocalReducedMotion.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Bottom) {
        val n = AgentMascot.entries.size
        AgentMascot.entries.forEachIndexed { i, m ->
            var shown by remember { mutableStateOf(reduced) }
            LaunchedEffect(Unit) { if (!shown) { delay(startDelayMs + 90L * i); shown = true } }
            val p by animateFloatAsState(if (shown) 1f else 0f, motionSpec(OutlawSprings.enter, reduced), label = "parade-$i")
            // Highest in the middle: an arc, not a shelf.
            val mid = (n - 1) / 2f
            val lift = arc * (1f - (abs(i - mid) / mid).let { it * it })
            Mascot(
                m, size,
                Modifier
                    .offset(y = -lift)
                    .graphicsLayer {
                        alpha = p.coerceIn(0f, 1f)
                        translationY = (1f - p) * size.toPx() * 0.6f
                        val s = 0.6f + 0.4f * p
                        scaleX = s; scaleY = s
                    },
                seed = 7_919 * (i + 1) + (System.nanoTime() % 997).toInt(),
            )
        }
    }
}
