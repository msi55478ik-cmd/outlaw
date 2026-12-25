package com.jarves.mh.ui.motion

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring

/**
 * The ChatGPT-iOS look's springs (ObsidianMotion: stiffness 380, damping 0.77 / no bounce) live here, in ui/motion,
 * like every other spring of the app (ADR 0006, MotionGrepTest).
 */
fun <T> obsidianSpringSpec(dampingRatio: Float, stiffness: Float): SpringSpec<T> = spring(dampingRatio = dampingRatio, stiffness = stiffness)
