package com.jarves.mh.ui.motion

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max

/**
 * beta2 edge-to-edge chat (Guest 2026-10-24): the message list and the diff cards scroll under the top pills
 * (≡ · model pill · ✎ ⋯) and the floating composer. Since 2.2 (Guest 2026-10-25 « Opaque ») the top bar is opaque. The list's padding keeps the first and last items
 * clear of them: at least 76 dp at the top and 92 dp at the bottom (more when the measured header / composer is taller).
 */
object ChatEdgeToEdge {
    val TOP_MIN: Dp = 76.dp
    val BOTTOM_MIN: Dp = 92.dp
    val FADE: Dp = 28.dp
    private val TOP_GAP: Dp = 16.dp
    private val BOTTOM_GAP: Dp = 20.dp

    fun top(headerInset: Dp): Dp = max(TOP_MIN, headerInset + TOP_GAP)
    fun bottom(composerHeight: Dp): Dp = max(BOTTOM_MIN, composerHeight + BOTTOM_GAP)

    fun padding(horizontal: Dp, headerInset: Dp, composerHeight: Dp): PaddingValues =
        PaddingValues(start = horizontal, end = horizontal, top = top(headerInset), bottom = bottom(composerHeight))

    /**
     * The progressive mask under the composer: content is whole until [FADE] above the composer's top edge, then fades
     * to 15 % at that edge and out at the screen's bottom. A plain alpha mask (no shader): the same on every glass tier.
     */
    fun bottomFade(composerHeight: Dp, pillBand: Dp = 0.dp): Modifier = Modifier
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val h = size.height
            if (h <= 0f) return@drawWithContent
            // beta3: while « Revenir en bas » shows, the faded band rises to the pill's top, so no card text reads under it.
            val composerTop = (h - composerHeight.toPx() - pillBand.toPx()).coerceIn(0f, h)
            val fadeStart = (composerTop - FADE.toPx()).coerceAtLeast(0f)
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color.Black,
                    (fadeStart / h) to Color.Black,
                    (composerTop / h).coerceAtLeast(fadeStart / h) to Color.Black.copy(alpha = edgeAlpha(pillBand.value / SCROLL_PILL_BAND.value)),
                    1f to Color.Transparent,
                ),
                blendMode = BlendMode.DstIn,
            )
        }

    // ---- 2.2 « pro »: the opaque top bar (Guest 2026-10-25 22:49Z « Opaque », like ChatGPT). This REPLACES his beta3
    // spec of 2026-10-24 15:54 PDT (chantier 1a: the pill row at 88 % of the page colour, then a 32 dp fade below it). ----

    /** The top bar is the page colour, whole: across the status bar and the pill row, nothing of the Fil shows through. */
    const val HEADER_SCRIM_ALPHA: Float = 1f
    /** No fade below the bar any more: its edge is one hairline, drawn only while the Fil is scrolled under it. */
    val HEADER_SCRIM: Dp = 0.dp
    /**
     * The bar's buttons and pill draw their own fill and never frost the Fil (no blurred text ghosting inside them): the
     * top bar provides no glass backdrop to its children. The composer keeps frosting.
     */
    const val HEADER_FROSTS: Boolean = false

    // ---- beta3 (Guest 2026-10-24 15:54 PDT, chantier 1b) ----

    /** « Revenir en bas » sits this far above the last docked banner or the composer (never on a card). */
    val SCROLL_PILL_GAP: Dp = 12.dp
    // 0.1.1 (Stitch review): smaller (30 dp, the 48 dp touch target kept around it).
    val SCROLL_PILL_HEIGHT: Dp = 30.dp

    /** The mask's alpha at the band's lower edge: 15 % under the composer alone, 0 once the pill's band is fully up. */
    fun edgeAlpha(pillShown: Float): Float = 0.15f * (1f - pillShown.coerceIn(0f, 1f))

    /** The band the list keeps clear for the pill while it shows: the pill plus its gap above the footer. */
    val SCROLL_PILL_BAND: Dp = SCROLL_PILL_HEIGHT + SCROLL_PILL_GAP

    /**
     * Drawn behind the chat's top bar: the page colour, opaque, across the status bar and the pill row (2.2, Guest « Opaque »),
     * and its edge — one [hairline] in [edge] along the bar's bottom, drawn only when [edge] is visible (the caller passes
     * a transparent edge until the Fil is scrolled under the bar).
     */
    /** 0.1.3 (refs Espresso / Puck): how far the Fil fades out under an agent or group header (no hairline there). */
    val FADE_UNDER: Dp = 20.dp

    /**
     * 0.1.3 (Guest 2026-11-01, refs Espresso / Puck): the agent / group chat header has no bar of its own — it is the chat's
     * own background (opaque behind the mascot and the name, so they stay legible), with no hairline, and the Fil scrolling
     * under it fades out softly over [FADE_UNDER] below its edge.
     */
    fun headerFade(bg: Color, fade: Dp = FADE_UNDER): Modifier = Modifier.drawBehind {
        if (size.height <= 0f) return@drawBehind
        drawRect(bg)
        val f = fade.toPx()
        if (f > 0f) {
            drawRect(
                Brush.verticalGradient(listOf(bg, bg.copy(alpha = 0f)), startY = size.height, endY = size.height + f),
                topLeft = Offset(0f, size.height),
                size = Size(size.width, f),
            )
        }
    }

    fun headerBar(bg: Color, edge: Color = Color.Transparent, hairline: Dp = 0.dp): Modifier = Modifier.drawBehind {
        if (size.height <= 0f) return@drawBehind
        drawRect(bg.copy(alpha = HEADER_SCRIM_ALPHA * bg.alpha))
        if (edge.alpha > 0f) {
            val px = hairline.toPx().coerceAtLeast(1f)
            drawRect(edge, topLeft = Offset(0f, size.height - px), size = Size(size.width, px))
        }
    }
}
