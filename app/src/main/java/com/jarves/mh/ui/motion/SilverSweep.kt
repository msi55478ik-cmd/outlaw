package com.jarves.mh.ui.motion

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer

/**
 * beta2: the running activity line (« Réflexion… », « Modification de page.tsx… ») gets a silver band sweeping left →
 * right over its letters (a plain gradient drawn on the text, no shader). Off when not running or under reduced motion.
 */
object SilverSweep {
    /** Where the band's centre is at [phase] (0..1), as a fraction of the width; it starts and ends off the text. */
    fun bandCentre(phase: Float): Float = -0.3f + 1.6f * phase.coerceIn(0f, 1f)

    fun modifier(active: Boolean): Modifier = if (!active) Modifier else Modifier.composed {
        if (LocalReducedMotion.current) return@composed Modifier
        val phase = rememberInfiniteTransition(label = "silver-sweep").animateFloat(0f, 1f, Beta2Motion.shimmer(), label = "sweep").value
        Modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val c = bandCentre(phase) * size.width
                val half = size.width * 0.18f
                drawRect(
                    Brush.linearGradient(
                        0f to Color.Transparent,
                        0.5f to Color.White.copy(alpha = 0.75f),
                        1f to Color.Transparent,
                        start = Offset(c - half, 0f),
                        end = Offset(c + half, 0f),
                    ),
                    blendMode = BlendMode.SrcAtop,
                )
            }
    }
}
