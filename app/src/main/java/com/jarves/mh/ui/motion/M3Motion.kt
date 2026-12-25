package com.jarves.mh.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/**
 * OUTLAW 0.2.2 (builder #6): Material 3 motion — the easing and duration tokens of m3.material.io/styles/motion, the same
 * ones the Material 3 catalog and Now in Android use (Apache-2.0). Every spec here SNAPS under reduced motion
 * ([LocalReducedMotion]: the in-app toggle or a system animator scale under 0.5). Sheets keep their spring
 * ([OutlawSprings.sheet] in OutlawSheetHost, a crossfade when reduced; Material's ModalBottomSheet springs on its own).
 */
object M3Motion {
    /** md.sys.motion.easing.standard: most on-screen changes (a tab's colour, a row's state). */
    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val StandardDecelerate = CubicBezierEasing(0f, 0f, 0f, 1f)
    val StandardAccelerate = CubicBezierEasing(0.3f, 0f, 1f, 1f)
    /** md.sys.motion.easing.emphasized.decelerate: what enters the screen (a list item fading in). */
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    const val SHORT4 = 200
    const val MEDIUM2 = 300
    const val MEDIUM4 = 400

    /** Standard easing over [ms]; snaps under reduced motion. */
    fun <T> standard(reduced: Boolean, ms: Int = MEDIUM2): AnimationSpec<T> = if (reduced) snap() else tween(ms, easing = Standard)

    /** A colour change (short 4, standard easing); snaps under reduced motion. */
    fun colour(reduced: Boolean): AnimationSpec<Color> = standard(reduced, SHORT4)

    /** A sheet or panel settling: a slightly damped spring; snaps under reduced motion. */
    fun <T> sheet(reduced: Boolean): AnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 0.86f, stiffness = 420f)

    /** How far a list item rises while it fades in. */
    val ITEM_RISE = 8.dp
}

/**
 * A list item fades in, rising [M3Motion.ITEM_RISE], once per [key] (medium 2, emphasized decelerate). Under reduced motion
 * it is simply there.
 */
@Composable
fun Modifier.fadeInItem(key: Any?): Modifier {
    if (LocalReducedMotion.current) return this
    val rise = with(LocalDensity.current) { M3Motion.ITEM_RISE.toPx() }
    val shown = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { shown.animateTo(1f, tween(M3Motion.MEDIUM2, easing = M3Motion.EmphasizedDecelerate)) }
    return this.graphicsLayer {
        alpha = shown.value
        translationY = (1f - shown.value) * rise
    }
}
