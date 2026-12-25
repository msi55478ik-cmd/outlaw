package com.jarves.mh.ui.motion

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import com.jarves.mh.ui.theme.OutlawMotion
import com.jarves.mh.ui.theme.OutlawSpringToken
import com.jarves.mh.ui.theme.OutlawSpringTokens

/**
 * Lane M (ADR 0006): the ONLY place in the app that builds Compose `spring(...)` / `tween(...)` specs.
 * Values come from [OutlawSpringTokens], generated from design/tokens/tokens.json by lane T's script
 * (never hand-typed here). Screens ask for a token by name; [motionSpec] swaps every spring for the
 * 120 ms crossfade tween when [LocalReducedMotion] is on. `MotionGrepTest` fails the build when a raw
 * `spring(` / `tween(` appears outside `ui/motion`.
 */
object OutlawSprings {
    val press: OutlawSpringToken get() = OutlawSpringTokens.press
    val glassPress: OutlawSpringToken get() = OutlawSpringTokens.glassPress
    val select: OutlawSpringToken get() = OutlawSpringTokens.select
    val segment: OutlawSpringToken get() = OutlawSpringTokens.segment
    val pop: OutlawSpringToken get() = OutlawSpringTokens.pop
    val stamp: OutlawSpringToken get() = OutlawSpringTokens.stamp
    val enter: OutlawSpringToken get() = OutlawSpringTokens.enter
    val sheet: OutlawSpringToken get() = OutlawSpringTokens.sheet
    val dismiss: OutlawSpringToken get() = OutlawSpringTokens.dismiss
    val collapse: OutlawSpringToken get() = OutlawSpringTokens.collapse
    val bounds: OutlawSpringToken get() = OutlawSpringTokens.bounds
    val morph: OutlawSpringToken get() = OutlawSpringTokens.morph
    val lift: OutlawSpringToken get() = OutlawSpringTokens.lift
    val replace: OutlawSpringToken get() = OutlawSpringTokens.replace
    val width: OutlawSpringToken get() = OutlawSpringTokens.width
    val caretStretch: OutlawSpringToken get() = OutlawSpringTokens.caretStretch
    val caretCollapse: OutlawSpringToken get() = OutlawSpringTokens.caretCollapse
    val ticker: OutlawSpringToken get() = OutlawSpringTokens.ticker
    val wiggle: OutlawSpringToken get() = OutlawSpringTokens.wiggle
    val materialize: OutlawSpringToken get() = OutlawSpringTokens.materialize
    val fxFast: OutlawSpringToken get() = OutlawSpringTokens.fxFast
    val fxSlow: OutlawSpringToken get() = OutlawSpringTokens.fxSlow

    /** Every token in tokens.json order. */
    val all: List<OutlawSpringToken> get() = OutlawSpringTokens.all

    /** Reduced motion: every spring becomes a linear crossfade of this length (tokens.json motion.crossfadeReduced). */
    const val CROSSFADE_REDUCED_MS: Int = OutlawSpringTokens.CROSSFADE_REDUCED_MS

    fun byName(name: String): OutlawSpringToken? = all.firstOrNull { it.name == name }

    /** The Compose spring for [token] (mass 1). [OutlawSpringToken.initialVelocity] is the caller's (Animatable.animateTo). */
    fun <T> spec(token: OutlawSpringToken, visibilityThreshold: T? = null): SpringSpec<T> =
        spring(dampingRatio = token.dampingRatio, stiffness = token.stiffness, visibilityThreshold = visibilityThreshold)

    /** The reduced-motion crossfade (120 ms, linear). */
    fun <T> crossfadeReduced(): TweenSpec<T> = tween(durationMillis = CROSSFADE_REDUCED_MS, easing = LinearEasing)

    /**
     * UXV1: the skeleton loaders' breathing (alpha 1 → 0.5 → 1, 900 ms each way, standard easing). Callers keep the
     * bars static when [LocalReducedMotion] is on.
     */
    fun <T> skeletonPulse(): androidx.compose.animation.core.InfiniteRepeatableSpec<T> =
        androidx.compose.animation.core.infiniteRepeatable(
            tween(durationMillis = SKELETON_PULSE_MS, easing = OutlawMotion.Standard),
            androidx.compose.animation.core.RepeatMode.Reverse,
        )

    const val SKELETON_PULSE_MS: Int = 900

    /** Alpha / colour tween of tokens.json motion.duration (default `fast`, standard easing). */
    fun <T> fade(durationMillis: Int = OutlawMotion.FAST, delayMillis: Int = 0): TweenSpec<T> =
        tween(durationMillis = durationMillis, delayMillis = delayMillis, easing = OutlawMotion.Standard)
}

/** [token]'s spring, or the 120 ms crossfade when [reduced] (ADR 0006: one switch). */
fun <T> motionSpec(token: OutlawSpringToken, reduced: Boolean, visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
    if (reduced) OutlawSprings.crossfadeReduced() else OutlawSprings.spec(token, visibilityThreshold)

/** [motionSpec] against [LocalReducedMotion]. */
@Composable
@ReadOnlyComposable
fun <T> outlawSpring(token: OutlawSpringToken, visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
    motionSpec(token, LocalReducedMotion.current, visibilityThreshold)

/** Fade-in carried by [token]'s spring; under reduced motion a 120 ms crossfade. */
fun motionFadeIn(token: OutlawSpringToken, reduced: Boolean): EnterTransition = fadeIn(motionSpec(token, reduced))

/** Fade-out carried by [token]'s spring; under reduced motion a 120 ms crossfade. */
fun motionFadeOut(token: OutlawSpringToken, reduced: Boolean): ExitTransition = fadeOut(motionSpec(token, reduced))
