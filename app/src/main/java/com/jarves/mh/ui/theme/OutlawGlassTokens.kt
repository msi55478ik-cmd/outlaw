// Glass material values (ADR 0005a). Values only: the tier policy, governor and GlassSurface composable are lane M's.
package com.jarves.mh.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Outlaw glass (ADR 0005a, accepted 2026-10-14). The glass LOOK (rim, specular, inner highlight, soft shadow,
 * Graphite tint; vector only, no backdrop read) goes on every floating control in tiers A, B and C. REAL backdrop
 * blur on the composer + the floating top-bar cluster (tier B, one shared hazeSource); tier A adds the lens on those and real blur on the docked sheet.
 * Content, cards and the approval card stay opaque. Values mirror tokens.json elevation.glass.
 */
enum class GlassTier { A_LENS, B_BLUR, C_LOOK, TEINTE_SOLID }

@Immutable
data class GlassMaterial(
    /** Translucent fill at « Verre » Équilibré (tier A/B), over the blurred backdrop. */
    val fill: Color,
    /** Opaque fill used by the same material in tier C (drawer, palette, menus in every tier). */
    val lookFill: Color,
    /** Sheet fill (thick, α .97 / .98): effectively opaque; tier A adds a 56 dp blur behind it, B/C draw it as is. */
    val thickFill: Color,
    /** Specular tint over the fill: [tintTop] fading to transparent over a fixed 24 dp band ([tintBand]); tintStop unused (0). */
    val tintTop: Color, val tintStop: Float, val tintBand: Dp = 24.dp,
    /** 1 dp rim, top-lit vertical gradient: stops 0, 0.38 (0.40 light), 0.60 (0.70 light), 1. */
    val rim: List<Color>,
    /** Inner top line (1 dp), inner bottom line (1 dp). */
    val specular: Color, val innerBottom: Color,
    /** Outer: 0.5 dp ring + key (0, 8 dp, blur 24, spread -6/-8) + contact (0, 2 dp / 1 dp, blur 6 / 3). */
    val ring: Color, val shadowKey: Color, val shadowContact: Color,
    /** Controls inside glass (+, mic, chip, secondary Stop, selected row): fill + 0.5 dp ring + 1 dp top line. */
    val innerFill: Color, val innerRing: Color, val innerTop: Color,
    /** Segmented track (inset 0, 1 dp, blur 2) and its thumb shadow (0, 2 dp, blur 8 + 0.5 dp ring). */
    val segTrack: Color, val trackInset: Color, val thumbShadow: Color, val thumbRing: Color,
    /** Switch: off track, on track, knob, knob shadow (0, 2 dp, blur 6) + 0.5 dp knob ring. */
    val switchTrackOff: Color, val switchTrackOn: Color, val switchKnob: Color, val switchKnobShadow: Color, val switchKnobRing: Color,
    /** Text and lines on glass: placeholder = textSecondary (never textTertiary), divider, sheet grabber. */
    val placeholder: Color, val divider: Color, val grabber: Color,
)

object OutlawGlass {
    /** « Verre » setting, 3 detents with explicit values (default EQUILIBRE). Light uses alphaLight. */
    enum class Verre(val alphaDark: Float, val alphaLight: Float, val blurDp: Int) {
        CLAIR(0.56f, 0.40f, 20), EQUILIBRE(0.78f, 0.85f, 24), TEINTE(0.86f, 0.90f, 24)
    }
    val blurRegular = 24.dp
    /** The composer carries text: 24 dp (Guest's glass: blur 24, saturate 160 %). */
    val blurComposer = 24.dp
    /** Cosmic Carbon (Guest 2026-10-24 17:04Z): the dark glass blurs 28 dp; Warm Paper stays 24. */
    val blurDark = 28.dp
    val blurThick = 56.dp
    const val SATURATION_DARK = 1.6f
    const val SATURATION_LIGHT = 1.4f
    val rimWidth = 1.dp
    val shadowKeyOffset = 8.dp; val shadowKeyBlur = 24.dp
    /** Lens refraction at the edge (tier A only). */
    val lensEdge = 8.dp
    /** Scroll edge under the floating top cluster: solid to 24 dp, bg 68 % @48 dp, 28 % @96 dp, 0 % @128 dp; 12 dp blur masked to the top 70 %. */
    val scrollEdgeSolid = 24.dp
    val scrollEdgeHeight = 128.dp
    val scrollEdgeBlur = 12.dp
    /** Blur mask covers the top 70 % of the edge. Bottom edge on scrolling sheets: 32 dp, surface 0 → 92 %, content padding = nav inset + 24 dp. */
    const val SCROLL_EDGE_BLUR_MASK = 0.70f
    val bottomEdgeHeight = 32.dp
    /** Governor (ADR 0005 / 0006, one rule; the policy is lane M's): p90 frame time > 16.6 ms in 2 consecutive
     *  3 s windows drops one tier, A → B → C_LOOK → Teinté. Reduced motion keeps the tier. */
    const val FRAME_BUDGET_MS = 16.6f
    const val DOWNGRADE_WINDOWS = 2
    const val DOWNGRADE_WINDOW_MS = 3_000

    val Dark = GlassMaterial(
        // Cosmic Carbon (Guest 2026-10-24 16:38Z): glass rgba(22,22,26,.78) over the #0A0A0C page; sheets #111114.
        fill = Color(0xC716161A), lookFill = Color(0xFF16161A), thickFill = Color(0xFA111114),
        tintTop = Color.White.copy(alpha = 0.06f), tintStop = 0f,
        rim = listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.07f), Color.White.copy(alpha = 0.03f), Color.Black.copy(alpha = 0.30f)),
        specular = Color.White.copy(alpha = 0.16f), innerBottom = Color.Black.copy(alpha = 0.30f),
        ring = Color.Black.copy(alpha = 0.55f), shadowKey = Color.Black.copy(alpha = 0.55f), shadowContact = Color.Black.copy(alpha = 0.35f),
        innerFill = Color.White.copy(alpha = 0.09f), innerRing = Color.White.copy(alpha = 0.16f), innerTop = Color.White.copy(alpha = 0.10f),
        segTrack = Color.Black.copy(alpha = 0.28f), trackInset = Color.Black.copy(alpha = 0.35f), thumbShadow = Color.Black.copy(alpha = 0.22f), thumbRing = Color.Black.copy(alpha = 0.10f),
        switchTrackOff = Color(0xFF3A3A42), switchTrackOn = Spatial.accent(true), switchKnob = Color(0xFFFFFFFF),
        switchKnobShadow = Color.Black.copy(alpha = 0.25f), switchKnobRing = Color.Black.copy(alpha = 0.12f),
        placeholder = Color(0xFF8E8E98), divider = Color.White.copy(alpha = 0.08f), grabber = Color.White.copy(alpha = 0.28f),
    )
    val Light = GlassMaterial(
        // Warm Paper (Guest 2026-10-24 16:38Z): glass rgba(255,255,255,.85) over #FAF9F6, shadow 0 4 20 black 5 %; sheets #F2F0EC.
        fill = Color(0xD9FFFFFF), lookFill = Color(0xFFFCFCFD), thickFill = Color(0xFAF7F7F8),
        tintTop = Color.White.copy(alpha = 0.55f), tintStop = 0f,
        rim = listOf(Color.White.copy(alpha = 0.95f), Color.White.copy(alpha = 0.50f), Color.White.copy(alpha = 0.20f), Color.Black.copy(alpha = 0.09f)),
        specular = Color.White.copy(alpha = 0.85f), innerBottom = Color.Black.copy(alpha = 0.05f),
        ring = Color.Black.copy(alpha = 0.07f) /* 0.5 dp */, shadowKey = Color.Black.copy(alpha = 0.05f), shadowContact = Color.Black.copy(alpha = 0.04f),
        innerFill = Color.Black.copy(alpha = 0.045f), innerRing = Color.Black.copy(alpha = 0.08f), innerTop = Color.White.copy(alpha = 0.90f),
        segTrack = Color.Black.copy(alpha = 0.07f), trackInset = Color.Black.copy(alpha = 0.10f), thumbShadow = Color.Black.copy(alpha = 0.22f), thumbRing = Color.Black.copy(alpha = 0.10f),
        switchTrackOff = Color.Black.copy(alpha = 0.45f), switchTrackOn = Spatial.disc(false), switchKnob = Color.White,
        switchKnobShadow = Color.Black.copy(alpha = 0.25f), switchKnobRing = Color.Black.copy(alpha = 0.12f),
        placeholder = Color(0xFF68676E), divider = Color.Black.copy(alpha = 0.07f), grabber = Color.Black.copy(alpha = 0.22f),
    )
    fun material(c: OutlawColors) = if (c.isDark) Dark else Light

    /** Real blur: composer + top-bar cluster in tiers A/B; the sheet only in tier A. Everything else uses lookFill. */
    fun usesBlur(tier: GlassTier, role: GlassRole) = when (role) {
        GlassRole.COMPOSER, GlassRole.TOP_CLUSTER -> tier == GlassTier.A_LENS || tier == GlassTier.B_BLUR
        GlassRole.SHEET -> tier == GlassTier.A_LENS
        else -> false
    }

    /** Teinté: fill at alpha 0.86/0.90 + 1 dp composerBorder, no rim, no highlight, no shadow. */
    fun teinteFill(c: OutlawColors) = if (c.isDark) Color(0xEB16161A) else Color(0xE6F7F7F8)
    fun teinteBorder(c: OutlawColors) = c.composerBorder
}

/** Which surface a glass value is for (token-side name; lane M's composable is ui/glass/GlassSurface). */
enum class GlassRole { COMPOSER, TOP_CLUSTER, SHEET, PANEL, CONTROL }

