package com.jarves.mh.ui.motion

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween

/**
 * 2.2 B1 agent animations (Guest 11:11Z): the tweens the agent UI uses, kept here with the other motion specs so every
 * timing comes from one place ([com.jarves.mh.ui.agents.AgentMotion] holds the durations and the reduced-motion rules).
 */
object AgentSpecs {
    /** A plain fade / crossfade of [ms] (0 under reduced motion = instant). */
    fun <T> fade(ms: Int): TweenSpec<T> = tween(ms)

    /** Something arriving or rising: fast out, slow in. */
    fun <T> enter(ms: Int): TweenSpec<T> = tween(ms, easing = FastOutSlowInEasing)

    /** Something settling back (the hop's way down). */
    fun <T> settle(ms: Int): TweenSpec<T> = tween(ms, easing = LinearOutSlowInEasing)
}
