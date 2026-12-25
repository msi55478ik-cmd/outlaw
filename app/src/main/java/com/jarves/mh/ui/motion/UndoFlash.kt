package com.jarves.mh.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * beta2 (Guest 2026-10-24): when a file is undone (« Défaire » / « Tout défaire ») its struck-through row slides a little
 * to the right and settles on a spring, under a soft amber flash; put back (« Rétablir ») it slides left under a soft
 * emerald flash. Only on a change of decision, never on first show; nothing at all with reduced motion. Plain drawing.
 */
object UndoFlash {
    const val FLASH_MILLIS = 620
    val SLIDE = 6.dp
    const val FLASH_ALPHA = 0.16f

    /** Amber when undone, emerald when put back (the exact accent values; the alpha keeps it soft). */
    fun colour(reverted: Boolean, dark: Boolean): Color = if (reverted) {
        if (dark) Color(0xFFF59E0B) else Color(0xFFD97706)
    } else {
        com.jarves.mh.ui.obsidian.OutlawLogoGeometry.dot(dark)
    }

    /** Where the row starts its slide back to 0 (px): right when undone, left when put back. */
    fun slideFrom(reverted: Boolean, slidePx: Float): Float = if (reverted) slidePx else -slidePx

    fun modifier(reverted: Boolean, dark: Boolean): Modifier = Modifier.composed {
        val reduced = LocalReducedMotion.current
        val slidePx = with(LocalDensity.current) { SLIDE.toPx() }
        val flash = remember { Animatable(0f) }
        val slide = remember { Animatable(0f) }
        val shown = remember { booleanArrayOf(reverted) }
        LaunchedEffect(reverted) {
            if (shown[0] == reverted) return@LaunchedEffect
            shown[0] = reverted
            if (reduced) return@LaunchedEffect
            coroutineScope {
                launch { flash.snapTo(1f); flash.animateTo(0f, tween(FLASH_MILLIS)) }
                launch { slide.snapTo(slideFrom(reverted, slidePx)); slide.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = 420f)) }
            }
        }
        val tint = colour(reverted, dark)
        graphicsLayer { translationX = slide.value }
            .drawBehind { if (flash.value > 0f) drawRect(tint.copy(alpha = FLASH_ALPHA * flash.value)) }
    }
}
