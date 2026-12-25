package com.jarves.mh.ui.glass

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.jarves.mh.ui.theme.GlassMaterial
import com.jarves.mh.ui.theme.OutlawColors

/**
 * ADR 0005 « Verre » contrast rule: text on glass meets 4.5:1 at every detent. Over busy content the composer's
 * tint ramps to [BUSY_ALPHA]; if a surface still cannot meet 4.5:1 its floor is raised, never the text dimmed.
 *
 * "Busy" on device = content scrolls under the surface (a cheap proxy for the study's "luminance variance > 0.08
 * under the 24 dp strip": reading the blurred pixels back each frame would cost what the governor saves).
 * The QA probe ([worstCase] over [busyDiffBackdrop]) models a blurred diff: line backgrounds, and glyph rows
 * blurred into their background at [GLYPH_COVERAGE].
 */
object GlassContrast {
    const val MIN_TEXT_RATIO: Float = 4.5f
    const val BUSY_ALPHA: Float = 0.80f
    const val BUSY_LUMINANCE_VARIANCE: Float = 0.08f
    /** Share of a code line's area covered by glyph ink once blurred at 22–28 dp (conservative). */
    const val GLYPH_COVERAGE: Float = 0.40f

    fun ratio(a: Color, b: Color): Float {
        val la = a.luminance() + 0.05f
        val lb = b.luminance() + 0.05f
        return if (la > lb) la / lb else lb / la
    }

    /** Tint alpha actually drawn: the « Verre » base, ramped to [BUSY_ALPHA] over busy content. */
    fun adaptiveAlpha(base: Float, busy: Boolean): Float = if (busy) maxOf(base, BUSY_ALPHA) else base

    /** Same, from a measured luminance variance (Banc verre). */
    fun adaptiveAlpha(base: Float, luminanceVariance: Float): Float = adaptiveAlpha(base, luminanceVariance > BUSY_LUMINANCE_VARIANCE)

    /** Busy diff behind the composer, as blurred patches. */
    fun busyDiffBackdrop(c: OutlawColors): List<Color> = listOf(
        c.background, c.diffAddBackground, c.diffDelBackground, c.codeBackground,
        mix(c.background, c.textPrimary, GLYPH_COVERAGE),
        mix(c.diffAddBackground, c.diffAddText, GLYPH_COVERAGE),
        mix(c.diffDelBackground, c.diffDelText, GLYPH_COVERAGE),
        mix(c.background, c.diffLineNumber, GLYPH_COVERAGE),
    )

    /** Channel mix in sRGB-encoded space, the space a RenderEffect blur averages in (Compose's lerp works in Oklab). */
    fun mix(a: Color, b: Color, t: Float): Color = Color(
        red = a.red + (b.red - a.red) * t,
        green = a.green + (b.green - a.green) * t,
        blue = a.blue + (b.blue - a.blue) * t,
    )

    /** Lowest ratio of [text] over [fill] at [alpha] composited on each backdrop patch. */
    fun worstCase(text: Color, fill: Color, alpha: Float, backdrop: List<Color>): Float =
        backdrop.minOf { ratio(text, fill.copy(alpha = alpha).compositeOver(it)) }

    /** The composer's text colours (content, placeholder). */
    fun composerTexts(c: OutlawColors, m: GlassMaterial): List<Color> = listOf(c.textPrimary, m.placeholder)
}
