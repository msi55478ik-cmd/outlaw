package com.jarves.mh.ui.glass

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.design.ios.ContinuousCornerShape

/**
 * beta2.1 (Guest 15:33Z « effet de verre en complet … paramètres et agent ça crash »): the seam between the glass code and
 * the tier-A lens library. On device the backend is [KyantLensBackend] (Backdrop 1.0.6, device-only: its classes are Java 21
 * bytecode and load only through TierALensKt); the JVM tests install a fake that follows the same rules, so every screen can
 * be rendered with « Complet » on at API 33/34 without the library.
 */
interface GlassLensBackend {
    /** One recorded layer for the screen (Backdrop's LayerBackdrop). */
    @Composable
    fun rememberLayer(): Any

    /** Marks the content behind the glass as the layer's source. */
    fun source(modifier: Modifier, layer: Any): Modifier

    /**
     * Draws [layer] behind a surface clipped to [shape] through [effects], then [surface] on top. [effects] runs whenever the
     * backend builds its effect chain — Backdrop does that when the node attaches AND while drawing.
     */
    fun drawBackdrop(modifier: Modifier, layer: Any, shape: Shape, effects: GlassLensEffects.() -> Unit, surface: DrawScope.() -> Unit): Modifier
}

/** The effect chain of a lens surface, in the backend's own units (px). */
interface GlassLensEffects : Density {
    fun vibrancy()
    fun blur(radiusPx: Float)
    /** The refraction shader (a RuntimeShader on API 33+): the step that can fail on a device. */
    fun lens(refractionHeightPx: Float, refractionAmountPx: Float, chromaticAberration: Boolean)
}

/** The device backend: plain delegation to TierALensKt, so Backdrop's classes load only when a lens is really drawn. */
internal object KyantLensBackend : GlassLensBackend {
    @Composable
    override fun rememberLayer(): Any = kyantRememberLayer()

    override fun source(modifier: Modifier, layer: Any): Modifier = modifier.kyantSource(layer)

    override fun drawBackdrop(modifier: Modifier, layer: Any, shape: Shape, effects: GlassLensEffects.() -> Unit, surface: DrawScope.() -> Unit): Modifier =
        modifier.kyantDrawBackdrop(layer, shape, effects, surface)
}

object GlassLens {
    /** The backend in use (tests swap it; production never does). */
    @Volatile
    var backend: GlassLensBackend = KyantLensBackend

    /** Composer / sheet lens (ADR 0005: 14 / 28 dp, ≤ corner radius). */
    const val REFRACTION_HEIGHT_DP = 14f
    const val REFRACTION_AMOUNT_DP = 28f
    /** Small chrome (header pill, round buttons): a shallower lens (≤ half the 36–44 dp height) so the label stays put. */
    const val CHROME_REFRACTION_HEIGHT_DP = 8f
    const val CHROME_REFRACTION_AMOUNT_DP = 16f

    @Composable
    internal fun remember(backdrop: GlassBackdrop) {
        val layer = backend.rememberLayer()
        backdrop.lens = layer
        DisposableEffect(layer) { onDispose { if (backdrop.lens === layer) backdrop.lens = null } }
    }

    internal fun source(modifier: Modifier, backdrop: GlassBackdrop): Modifier {
        if (failed) return modifier
        val layer = backdrop.lens ?: return modifier
        return guarded(modifier) { backend.source(modifier, layer) }
    }

    /**
     * beta2.1 root cause (Guest 15:33Z): Backdrop's lens() accepts only a CornerBasedShape (or its own rounded shapes) and
     * throws UnsupportedOperationException for any other shape — when the node ATTACHES, outside any draw. The tab bar and
     * the agent composer use our squircle ([ContinuousCornerShape]) and the collapsed large-title bar a RectangleShape, so
     * Agents and Réglages crashed on « Complet ». The lens is now drawn on the nearest shape it accepts (the surface itself is
     * still clipped to its own shape by [GlassSurface]); null = no lens for that shape (Haze frost or the look instead).
     */
    fun lensShape(shape: Shape): Shape? = when {
        // Rounded only: Backdrop takes any CornerBasedShape but refracts a cut corner as if it were rounded.
        shape is RoundedCornerShape || shape is androidx.compose.foundation.shape.AbsoluteRoundedCornerShape -> shape
        shape === RectangleShape -> SQUARE
        shape is ContinuousCornerShape -> RoundedCornerShape(shape.radius)
        else -> null
    }

    private val SQUARE = RoundedCornerShape(0.dp)

    private val failedState = mutableStateOf(false)

    /**
     * A lens failed on this phone in this process (a shape, a shader the GPU rejected, a library linkage error): from then
     * on every glass surface draws the static look (Allégé) — see [GlassSurface] and [rememberGlassBackdrop].
     */
    val failed: Boolean get() = failedState.value

    /** Set by the app root: persists « Complet indisponible sur ce téléphone » and re-decides the tier. */
    @Volatile
    var onFailure: ((Throwable) -> Unit)? = null

    /** A lens failure: never rethrown (that would take the app down); reported once to [onFailure]. */
    fun report(t: Throwable) {
        // Read without observation: report() runs inside Backdrop's observed effects and draw, which must not subscribe to it.
        val first = androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { !failedState.value }
        failedState.value = true
        if (first) runCatching { onFailure?.invoke(t) }
    }

    internal fun resetForTest() { failedState.value = false; onFailure = null }

    /** Runs [block]; an exception or a linkage error (Backdrop's classes, a RuntimeShader) is [report]ed instead of thrown. */
    internal inline fun <T> guarded(fallback: T, block: () -> T): T =
        try { block() } catch (e: Exception) { report(e); fallback } catch (e: LinkageError) { report(e); fallback }

    /**
     * The lens surface for [shape]: blur [blurPx] + refraction ([heightDp] / [amountDp]) + chromatic edge, [fill] on top.
     * Null = no lens for this surface (the caller draws the Haze frost or the look). The effect chain — where the
     * refraction RuntimeShader is created, at attach and while drawing — is guarded: a failure there drops this surface
     * and every other one to the look ([failed]) instead of crashing the screen.
     */
    internal fun surface(modifier: Modifier, backdrop: GlassBackdrop, shape: Shape, fill: Color, blurPx: Density.() -> Float, heightDp: Float, amountDp: Float): Modifier? {
        if (failed) return null
        val layer = backdrop.lens ?: return null
        val lensShape = lensShape(shape) ?: return null
        return guarded(null) {
            backend.drawBackdrop(
                modifier, layer, lensShape,
                effects = {
                    guarded(Unit) {
                        vibrancy()
                        blur(blurPx())
                        lens(heightDp * density, amountDp * density, chromaticAberration = true)
                    }
                },
                surface = { drawRect(fill) },
            )
        }
    }
}
