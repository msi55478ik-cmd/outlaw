package com.jarves.mh.ui.design.ios


import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.ui.theme.OutlawColors
import com.jarves.mh.ui.theme.OutlawType

/**
 * DS-LEAD (docs/DESIGN_SYSTEM.md §2–3): Apple's public HIG type ramp and layout metrics, ported to Compose with the
 * app's open font (Inter, OFL — already bundled as res/font/inter_variable.ttf). No SF font, no Apple asset.
 */
object IosType {
    // DS-T #5/#15/#16: one scale. Each slot IS the OutlawType token (Inter tracking, not SF's), floor 12 sp.
    val largeTitle get() = OutlawType.largeTitle
    val title1 get() = OutlawType.title1
    val title2 get() = OutlawType.display
    val title3 get() = OutlawType.titleLarge
    val headline get() = OutlawType.titleMedium
    val body get() = OutlawType.bodyLarge
    val callout get() = OutlawType.bodyMedium
    val subheadline get() = OutlawType.titleSmall.copy(fontWeight = FontWeight.W400)
    val footnote get() = OutlawType.bodySmall
    val caption1 get() = OutlawType.labelSmall.copy(fontWeight = FontWeight.W400)
    /** Was 11/13: raised to the 12 sp floor (DS-T #16); tab-bar labels. */
    val caption2 get() = OutlawType.labelSmall.copy(fontWeight = FontWeight.W500)
}

/** 8-pt grid + iOS layout margins and control sizes (HIG « Layout », « Buttons », « Tab bars »). */
object IosMetrics {
    val grid = 8.dp
    val layoutMargin = 16.dp
    val navBarHeight = 44.dp
    val largeTitleHeight = 52.dp
    /** DS-T #8: Android needs 48 dp touch targets (was the iOS 44). */
    val rowMinHeight = 48.dp
    val minTouch = 48.dp
    val groupedRadius = 16.dp
    val controlRadius = 9.dp
    val sheetRadius = 28.dp
    val tabBarHeight = 62.dp
    val tabBarRadius = 31.dp
    /** Content bottom padding so the last row clears the floating tab bar. */
    val tabBarClearance = 96.dp
    val toggleWidth = 51.dp
    val toggleHeight = 31.dp
    val toggleThumb = 27.dp
}

/**
 * DS-LEADc (DR-DSLEAD MUST-2, SHOULD-1/2): iOS system neutrals for grouped lists and controls (public HIG values,
 * light / dark). Settings signature: systemGroupedBackground behind white cells (dark: black behind #1C1C1E).
 * Guest 2026-10-24: in the app's palettes — Warm Paper #F2F0EC behind white cells, Cosmic Carbon #0A0A0C behind
 * #1C1C21 (sheets #111114 behind #25252B); every pair keeps ΔL ≥ 8 (IosContrast).
 */
object IosColors {
    fun groupedBackground(c: OutlawColors) = groupedBackground(c.isDark)
    fun groupedBackground(dark: Boolean) = if (dark) Color(0xFF0A0A0C) else Color(0xFFF5F5F6) // 0.2.2 0c: soft grey, no beige (white cards stand out: ΔL ≥ 8)
    fun groupedCell(c: OutlawColors) = groupedCell(c.isDark)
    fun groupedCell(dark: Boolean) = if (dark) Color(0xFF1C1C21) else Color(0xFFFFFFFF)
    /** Grouped cards inside a sheet ([LocalIosElevated]): iOS secondarySystemGroupedBackground, elevated. */
    fun groupedCellElevated(c: OutlawColors) = groupedCellElevated(c.isDark)
    fun groupedCellElevated(dark: Boolean) = if (dark) Color(0xFF25252B) else Color(0xFFFFFFFF)
    /** DR-DSLEAD MUST-A: the sheet behind grouped content (iOS systemGroupedBackground, elevated): #F2F2F7 / #1C1C1E. */
    fun groupedSheetBackground(c: OutlawColors) = groupedSheetBackground(c.isDark)
    fun groupedSheetBackground(dark: Boolean) = if (dark) Color(0xFF111114) else Color(0xFFF5F5F6) // 0.2.2 0c
    /** 2.0: the iOS opaque separator (#C6C6C8 / #38383A) — 0.5 dp hairlines that stay visible on a grouped cell. */
    fun separator(c: OutlawColors) = if (c.isDark) Color(0xFF38383A) else Color(0xFFC6C6C8)
    fun segmentTrack(c: OutlawColors) = if (c.isDark) Color(0xFF3A3A3C) else Color(0xFFE3E3E8)
    /** The selected segment is LIGHTER than the track in both themes, as on iOS. */
    fun segmentThumb(c: OutlawColors) = if (c.isDark) Color(0xFF636366) else Color(0xFFFFFFFF)
    /** Bright brand amber for the switch track in both themes (the dark amber stays for text only). */
    /** Outlaw 0.1.1 R5: ON is the accent, emerald (amber is for warnings only). */
    // 0.2.5: the switch ON is the one action colour in every palette, the spatial accent (it was emerald).
    fun switchOn(c: OutlawColors) = com.jarves.mh.ui.theme.Spatial.accent(c.isDark)
    fun switchOff(c: OutlawColors) = if (c.isDark) Color(0xFF39393D) else Color(0xFFE9E9EA)
}

/**
 * DR-DSLEAD MUST-A: true inside [OutlawSheet] / [OutlawSheetSurface]; [InsetGroupedSection] then paints
 * [IosColors.groupedCellElevated] on the sheet's [IosColors.groupedSheetBackground], as iOS does.
 */
val LocalIosElevated = staticCompositionLocalOf { false }

/**
 * P20 S2 (DSP-INT): whether the enclosing [LargeTitleScaffold] paints the grouped background — null outside any scaffold.
 * An [InsetGroupedSection] on an explicitly non-grouped page (false) paints a grey card so it never reads white on white.
 */
val LocalIosGroupedPage = staticCompositionLocalOf<Boolean?> { null }

/** A grouped card must stand out from what is behind it: mean luminance (0..255, Rec. 601) differs by >= 8 levels. */
object IosContrast {
    const val MIN_CARD_DELTA_L = 8f
    fun luminance255(c: Color): Float = 255f * (0.299f * c.red + 0.587f * c.green + 0.114f * c.blue)
    fun deltaL(a: Color, b: Color): Float = kotlin.math.abs(luminance255(a) - luminance255(b))
    fun cardVisible(card: Color, background: Color): Boolean = deltaL(card, background) >= MIN_CARD_DELTA_L
}
