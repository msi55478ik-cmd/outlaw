package com.jarves.mh.ui.motion

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.InfiniteRepeatableSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween

/** beta2 motion specs (Guest 2026-10-24). Every caller checks [LocalReducedMotion] first: reduced = no loop at all. */
object Beta2Motion {
    /** The « ● Autorisation » amber dot: alpha 0.4 → 1 over 900 ms, back and forth. */
    const val PULSE_MILLIS = 900
    const val PULSE_MIN_ALPHA = 0.4f
    fun pulse(): InfiniteRepeatableSpec<Float> = infiniteRepeatable(tween(PULSE_MILLIS), RepeatMode.Reverse)

    /** The running activity line's silver sweep (left → right, 1.6 s, then again). */
    const val SHIMMER_MILLIS = 1_600
    fun shimmer(): InfiniteRepeatableSpec<Float> = infiniteRepeatable(tween(SHIMMER_MILLIS, easing = LinearEasing), RepeatMode.Restart)

    /** The logo (Guest 2026-10-24): idle dot breathes over 2.4 s, busy sweep turns in 1.6 s, the dot bounces, 250 ms crossfade. */
    const val LOGO_BREATH_MILLIS = 2_400
    const val LOGO_TURN_MILLIS = 1_600
    const val LOGO_BOUNCE_MILLIS = 420
    const val LOGO_CROSSFADE_MILLIS = 250
    fun logoBreath(): InfiniteRepeatableSpec<Float> = infiniteRepeatable(tween(LOGO_BREATH_MILLIS / 2, easing = FastOutSlowInEasing), RepeatMode.Reverse)
    fun logoTurn(): InfiniteRepeatableSpec<Float> = infiniteRepeatable(tween(LOGO_TURN_MILLIS, easing = LinearEasing), RepeatMode.Restart)
    fun logoBounce(): InfiniteRepeatableSpec<Float> = infiniteRepeatable(tween(LOGO_BOUNCE_MILLIS, easing = FastOutSlowInEasing), RepeatMode.Reverse)
    fun logoCrossfade(): FiniteAnimationSpec<Float> = tween(LOGO_CROSSFADE_MILLIS)

    /** The chat's typing bubble (iMessage): three dots light up one after the other over 1.2 s, then again. */
    const val TYPING_MILLIS = 1_200
    fun typingDots(): InfiniteRepeatableSpec<Float> = infiniteRepeatable(tween(TYPING_MILLIS, easing = LinearEasing), RepeatMode.Restart)

    /** Dot [index] (0..2) at [phase] (0..1): 0.35 at rest, up to 1 when the wave passes over it. */
    fun typingDotAlpha(phase: Float, index: Int): Float {
        val delta = phase * 3f - index - 0.5f
        val d = kotlin.math.abs((((delta + 1.5f) % 3f) + 3f) % 3f - 1.5f) // 0 = wave centre over the dot … 1.5
        val lit = (1f - (d / 0.9f)).coerceIn(0f, 1f)
        return 0.35f + 0.65f * lit
    }
}
