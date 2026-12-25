package com.jarves.mh.ui.glass

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy

/**
 * Tier A (ADR 0005, 0005b): Kyant Backdrop 1.0.6 blur + lens. Device-only: Backdrop ships Java 21 bytecode and
 * the JVM tests run on JDK 17, so this file is only ever touched through [KyantLensBackend] when the policy granted A
 * (API ≥ 33). Kept in its own file (class TierALensKt) so no other glass code loads Backdrop's classes.
 */
@Composable
internal fun kyantRememberLayer(): Any = rememberLayerBackdrop()

internal fun Modifier.kyantSource(layer: Any): Modifier =
    (layer as? LayerBackdrop)?.let { this.layerBackdrop(it) } ?: this

internal fun Modifier.kyantDrawBackdrop(layer: Any, shape: Shape, effects: GlassLensEffects.() -> Unit, surface: DrawScope.() -> Unit): Modifier {
    val l = layer as? LayerBackdrop ?: return this
    return this.drawBackdrop(
        backdrop = l,
        shape = { shape },
        effects = { KyantEffects(this).effects() },
        onDrawSurface = surface,
    )
}

/** Backdrop's effect scope behind [GlassLensEffects] (beta « Complet »: refraction with a light chromatic edge, RuntimeShader). */
private class KyantEffects(private val scope: BackdropEffectScope) : GlassLensEffects, Density by scope {
    override fun vibrancy() = scope.vibrancy()
    override fun blur(radiusPx: Float) = scope.blur(radiusPx)
    override fun lens(refractionHeightPx: Float, refractionAmountPx: Float, chromaticAberration: Boolean) =
        scope.lens(refractionHeight = refractionHeightPx, refractionAmount = refractionAmountPx, depthEffect = false, chromaticAberration = chromaticAberration)
}
