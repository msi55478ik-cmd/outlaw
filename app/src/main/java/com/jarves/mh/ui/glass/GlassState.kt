package com.jarves.mh.ui.glass

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import com.jarves.mh.ui.theme.GlassRole
import com.jarves.mh.ui.theme.GlassTier
import com.jarves.mh.ui.theme.OutlawGlass

/** What every glass surface reads (provided once at the app root by [GlassController]). */
@Immutable
data class GlassUiState(
    /** 0.1.1: no blur anywhere — the opaque look is the default. */
    val tier: GlassTier = GlassTier.C_LOOK,
    val verre: OutlawGlass.Verre = OutlawGlass.Verre.EQUILIBRE,
    val reason: GlassReason = GlassReason.PROBE_MISSING,
    /** Tier A only: lens frozen during a fast fling ([LensFreeze]). */
    val lensFrozen: Boolean = false,
)

/** The glass state the whole tree reads. Default = the itel (tier B, Équilibré). */
val LocalGlass = compositionLocalOf { GlassUiState() }

/** The surfaces of ADR 0005's table; each maps to a token-side [GlassRole]. */
enum class GlassKind(val role: GlassRole) {
    /** The earlier Graphite composer card (DESIGN_DOC §3.1). Real blur in A/B. */
    COMPOSER(GlassRole.COMPOSER),
    /** Floating top-bar button cluster (ADR 0005a). Real blur in A/B (shared hazeSource). */
    TOP_CLUSTER(GlassRole.TOP_CLUSTER),
    /** « ↓ Nouveau » floating pill: solid + alpha/scale in B/C, lens + materialize in A. */
    PILL_NEW(GlassRole.CONTROL),
    /** « Attend ta réponse » floating pill (accent subtle, state only). */
    PILL_WAITING(GlassRole.CONTROL),
    /** Picker / mode sheet at the partial detent: blur + lens in A only, solid otherwise. */
    SHEET(GlassRole.SHEET),
    /** Any other floating control (round buttons, chips, toggles): vector look only. */
    CONTROL(GlassRole.CONTROL),
}

/** Réglages → Apparence « Verre » (content composable state). */
@Immutable
data class VerreSettingsState(
    val verre: OutlawGlass.Verre = OutlawGlass.Verre.EQUILIBRE,
    val tier: GlassTier = GlassTier.B_BLUR,
    /** « Texte à contraste élevé » is on: Teinté is forced and the control is disabled. */
    val forcedByHighContrast: Boolean = false,
)

/** Réglages → Avancé « Qualité du verre ». */
@Immutable
data class GlassQualityState(
    val quality: GlassQuality = GlassQuality.AUTO,
    val tier: GlassTier = GlassTier.B_BLUR,
    val reason: GlassReason = GlassReason.PROBE_MISSING,
    val completWarning: Boolean = false,
)

/** Réglages → Accessibilité, the motion/transparency part. */
@Immutable
data class MotionAccessibilityState(
    val reduceMotion: Boolean = false,
    val systemAnimationsOff: Boolean = false,
    val highContrastText: Boolean = false,
)

/** « Banc verre » scenes (ADR 0005 measurement gate, 0005a « Partout », MICRO_INTERACTIONS « Micro »). */
enum class BancScene { DEFILEMENT, STREAMING, MICRO, PARTOUT }

/** One measured run of a scene. */
@Immutable
data class BancMeasurement(
    val scene: BancScene,
    val tier: GlassTier,
    val frames: Int,
    val p50Ms: Float,
    val p90Ms: Float,
)

/** Debug « Banc verre » screen state. */
@Immutable
data class BancVerreState(
    val scene: BancScene = BancScene.DEFILEMENT,
    val tier: GlassTier = GlassTier.B_BLUR,
    val running: Boolean = false,
    val liveP50Ms: Float = Float.NaN,
    val liveP90Ms: Float = Float.NaN,
    val liveFrames: Int = 0,
    val refreshHz: Float = 60f,
    val device: String = "",
    val sdk: Int = 0,
    val results: List<BancMeasurement> = emptyList(),
)
