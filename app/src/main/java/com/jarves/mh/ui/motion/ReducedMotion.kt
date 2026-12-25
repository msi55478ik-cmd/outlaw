package com.jarves.mh.ui.motion

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Reduced motion (ADR 0006, DESIGN_DOC §8): the in-app « Réduire les animations » toggle OR a system animator
 * scale under 0.5 turns every spring into the 120 ms crossfade ([motionSpec]). A system scale of 0 already
 * snaps every Compose animation. Reduced motion never changes the glass tier (ADR 0005: reduced
 * *transparency* is « Verre : Teinté »).
 */
val LocalReducedMotion = compositionLocalOf { false }

object ReducedMotionPolicy {
    /** System animator duration scale under this value counts as reduced motion. */
    const val SYSTEM_SCALE_THRESHOLD: Float = 0.5f

    fun resolve(inAppToggle: Boolean, systemAnimatorScale: Float): Boolean =
        inAppToggle || systemAnimatorScale < SYSTEM_SCALE_THRESHOLD

    /** « Supprimer les animations » (scale 0): Compose snaps on its own. */
    fun systemAnimationsOff(systemAnimatorScale: Float): Boolean = systemAnimatorScale == 0f
}

/** Reads Settings.Global.ANIMATOR_DURATION_SCALE (1 when unreadable). */
fun systemAnimatorScale(context: android.content.Context): Float =
    runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }
        .getOrDefault(1f)

/** Provides [LocalReducedMotion] from the in-app toggle and the system animator scale (read once per toggle value). */
@Composable
fun ProvideReducedMotion(inAppToggle: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val scale = remember(context) { systemAnimatorScale(context) }
    CompositionLocalProvider(LocalReducedMotion provides ReducedMotionPolicy.resolve(inAppToggle, scale), content = content)
}
