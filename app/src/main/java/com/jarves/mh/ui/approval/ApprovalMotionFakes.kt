package com.jarves.mh.ui.approval

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.motion.OutlawSprings

/*
 * Minimal local fakes of the MI-a primitives this card needs (MI-10 Lift, MI-11 collapse, MI-12 Wiggle), because
 * MI-a has not landed when lane A starts. Values follow MICRO_INTERACTIONS.md rows MI-10…12 and tokens.json springs.
 * Integration 1 replaces them with ui/motion/interactions/{Lift, Wiggle} (listed in lane A NOTES.md).
 * INT1: lane M has no ui/motion/interactions yet, so these stay; their raw spring()/tween() now go through
 * OutlawSprings (same lift spring; Standard-eased fades) so lane M's MotionGrepTest passes on the merge.
 */

/** MI-10: lift −4 dp, scale 1.012 while the card waits; none under reduced motion. */
internal fun Modifier.approvalLift(lifted: Boolean, reduceMotion: Boolean): Modifier = composed {
    val target = if (lifted && !reduceMotion) 1f else 0f
    val t by animateFloatAsState(
        target,
        OutlawSprings.spec(OutlawSprings.lift),
        label = "approvalLift",
    )
    val px = with(LocalDensity.current) { 4.dp.toPx() }
    graphicsLayer {
        translationY = -px * t
        val s = 1f + 0.012f * t
        scaleX = s
        scaleY = s
    }
}

/** MI-12: ±4 dp, 3 decaying cycles ≈ 320 ms each time [trigger] changes (not on first composition). */
internal fun Modifier.approvalWiggle(trigger: Int, reduceMotion: Boolean): Modifier = composed {
    val x = remember { Animatable(0f) }
    val px = with(LocalDensity.current) { 4.dp.toPx() }
    LaunchedEffect(trigger) {
        if (trigger == 0 || reduceMotion) return@LaunchedEffect
        for (a in listOf(1f, -1f, 0.6f, -0.6f, 0.3f, -0.3f, 0f)) x.animateTo(a * px, OutlawSprings.fade(45))
    }
    graphicsLayer { translationX = x.value }
}

/** MI-10 rail: amber 3 dp on the start edge, draws top → bottom in 240 ms; appears at once under reduced motion. */
internal fun Modifier.approvalRail(visible: Boolean, reduceMotion: Boolean, color: Color): Modifier = composed {
    val f by animateFloatAsState(
        if (visible) 1f else 0f,
        if (reduceMotion) snap() else OutlawSprings.fade(240),
        label = "approvalRail",
    )
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    drawWithContent {
        drawContent()
        if (f > 0f) {
            val w = 3.dp.toPx()
            drawRect(color, topLeft = Offset(if (rtl) size.width - w else 0f, 0f), size = Size(w, size.height * f))
        }
    }
}
