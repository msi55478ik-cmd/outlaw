// Shape, spacing and sizes (dp). Values = design/tokens/tokens.json (variants.*.radius, spacing, components).
package com.jarves.mh.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
data class OutlawRadius(
    val xs: Dp, val sm: Dp, val md: Dp, val lg: Dp, val xl: Dp,
    /** Buttons; Dp.Infinity-like pill is expressed as 999.dp. */
    val button: Dp,
    val bubble: Dp,
    val composer: Dp,
) {
    companion object {
        val Graphite = OutlawRadius(4.dp, 8.dp, 12.dp, 16.dp, 24.dp, button = 999.dp, bubble = 20.dp, composer = 26.dp)
        val Chaud = OutlawRadius(4.dp, 8.dp, 12.dp, 16.dp, 22.dp, button = 12.dp, bubble = 18.dp, composer = 24.dp)
        val Terminal = OutlawRadius(2.dp, 4.dp, 6.dp, 8.dp, 10.dp, button = 6.dp, bubble = 6.dp, composer = 8.dp)
        fun of(p: OutlawPalette) = when (p) {
            OutlawPalette.GRAPHITE -> Graphite
            OutlawPalette.CHAUD -> Chaud
            OutlawPalette.TERMINAL -> Terminal
        }
    }
}

/** 4 dp grid (tokens.json spacing). Rows and buttons are 48 dp (spacing.rowHeight), not the drawings' 44/36. */
object OutlawSpacing {
    // Atelier level 1: the grid follows the runtime density (AtelierTheme); row heights, buttons, touch targets and the
    // hairline never scale (48 dp targets stay 48 dp).
    val x0_5: Dp get() = AtelierTheme.space(2.dp)
    val x1: Dp get() = AtelierTheme.space(4.dp)
    val x2: Dp get() = AtelierTheme.space(8.dp)
    val x3: Dp get() = AtelierTheme.space(12.dp)
    val x4: Dp get() = AtelierTheme.space(16.dp)
    val x5: Dp get() = AtelierTheme.space(20.dp)
    val x6: Dp get() = AtelierTheme.space(24.dp)
    val x8: Dp get() = AtelierTheme.space(32.dp)
    val x10: Dp get() = AtelierTheme.space(40.dp)
    val x12: Dp get() = AtelierTheme.space(48.dp)
    val screenGutter: Dp get() = AtelierTheme.space(16.dp)
    val cardPadding: Dp get() = AtelierTheme.space(12.dp)
    val rowHeight = 48.dp
    val rowHeightDense = 40.dp
    val buttonHeight = 48.dp
    val buttonHeightSmall = 32.dp
    val touchTarget = 48.dp
    val hairline = 1.dp
}

/** Sizes the drawings use (dp). Touch targets are always 48 dp (minimumInteractiveComponentSize). */
object OutlawSizes {
    val touchMin = 48.dp
    val button = 48.dp
    val composerButton = 40.dp
    val chip = 36.dp
    val segment = 40.dp
    /** Composer card radius (ADR 0005a glass; the person's earlier composer layout, DESIGN_DOC §3.1). */
    val composerRadius = 26.dp
    /** Concentric: composer 26 → 40 dp round buttons at an 8 dp inset → 2 dp focus ring at 28. */
    val composerInset = 8.dp
    val focusRing = 2.dp
    val topBarButton = 44.dp
    val switchWidth = 52.dp
    val switchHeight = 32.dp
    val switchKnob = 26.dp
    val needsYouDot = 8.dp
    val approvalIcon = 20.dp
    val busyCursorWidth = 7.dp
    val busyCursorHeight = 13.dp
    val busyCursorRadius = 1.dp
    val topBarIcon = 22.dp
    /** Stop (ADR 0006 / motion spec v3): 36 dp circle, 12 dp square, 48 dp hit, 120 ms crossfade, press 0.92. */
    val stopCircle = 36.dp
    val stopSquare = 12.dp
    val iconSmall = 16.dp
    /** v21: the glyph size of card titles and button icons (18 dp, as every card already drew it). */
    val iconCard = 18.dp
    /** v21: the radius of the floating chat cards (interruption, stop, review) — the 18 dp squircle they all used. */
    val cardRadius = 18.dp
    val iconMedium = 20.dp
    val iconLarge = 24.dp
    /** Icons: constant optical stroke 1.5 dp → strokeWidth = 1.5 × 24 / size in a 24-unit viewBox. */
    fun iconStroke(sizeDp: Int) = 1.5f * 24f / sizeDp
}

/**
 * Durations and easings for alpha/colour tweens (tokens.json motion.duration / easing). Springs are
 * [OutlawSpringTokens] (generated); lane M wraps both in ui/motion (OutlawSprings, LocalReducedMotion).
 */
object OutlawMotion {
    const val INSTANT = 90
    const val FAST = 150
    const val BASE = 220
    const val SLOW = 320
    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val Enter = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val Exit = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
}
