package com.jarves.mh.ui.design

import androidx.compose.foundation.shape.RoundedCornerShape
import com.jarves.mh.ui.theme.OutlawMotion
import com.jarves.mh.ui.theme.OutlawRadius
import com.jarves.mh.ui.theme.OutlawSpacing

// 0.5 (lane T, ADR 0001): the 0.4 token names stay as aliases onto the 0.5 tokens so screens owned by other
// lanes follow without edits. New code reads OutlawSpacing / OutlawTheme.radius / OutlawMotion.

/** 4 dp grid (same values as 0.4). */
object Space {
    val s1 get() = OutlawSpacing.x1
    val s2 get() = OutlawSpacing.x2
    val s3 get() = OutlawSpacing.x3
    val s4 get() = OutlawSpacing.x4
    val s5 get() = OutlawSpacing.x6
    val s6 get() = OutlawSpacing.x8
    val s7 get() = OutlawSpacing.x12
    val screen get() = OutlawSpacing.screenGutter
    val touchTarget get() = OutlawSpacing.touchTarget
}

/** 0.4 radii onto Graphite: s = sm 8 (chips, rows), m = md 12 (cards, groups), l = xl 24 (sheets, large cards). */
object Radius {
    // Atelier level 1: the radius scale of the runtime theme applies (read live).
    private val r get() = com.jarves.mh.ui.theme.AtelierThemeApply.radius(OutlawRadius.Graphite, com.jarves.mh.ui.theme.AtelierTheme.active.radiusScale)
    val s get() = r.sm
    val m get() = r.md
    val l get() = r.xl
    val shapeS get() = RoundedCornerShape(s)
    val shapeM get() = RoundedCornerShape(m)
    val shapeL get() = RoundedCornerShape(l)
}

/** 0.4 durations onto tokens.json motion.duration (lane M replaces call sites with ui/motion primitives). */
object Motion {
    const val micro = OutlawMotion.INSTANT
    const val short = OutlawMotion.FAST
    const val medium = OutlawMotion.BASE
    const val long = OutlawMotion.SLOW
    const val exit = OutlawMotion.FAST
}
