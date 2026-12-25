// Type: Inter (variable) for UI, JetBrains Mono (variable) for code, paths and commands only. All sizes in sp
// (150 % font safe); nothing under 12 sp ships. Values = design/tokens/tokens.json typography.scale.
@file:OptIn(ExperimentalTextApi::class)

package com.jarves.mh.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.jarves.mh.R

object OutlawFonts {
    private fun inter(w: Int) = Font(
        R.font.inter_variable, FontWeight(w),
        variationSettings = FontVariation.Settings(FontVariation.weight(w)),
    )
    private fun mono(w: Int) = Font(
        R.font.jetbrains_mono_variable, FontWeight(w),
        variationSettings = FontVariation.Settings(FontVariation.weight(w)),
    )
    /** 560 is the « Modifié » weight (ADR 0006: one token, 13 sp / 560). */
    private val Inter = FontFamily(inter(400), inter(500), inter(560), inter(600), inter(700))
    private fun arabic(w: Int) = Font(
        R.font.noto_sans_arabic_variable, FontWeight(w),
        variationSettings = FontVariation.Settings(FontVariation.weight(w)),
    )
    /** Design loop r7 (judges r6 + r6b: « ماذا نبني؟ » drawn at the fallback's regular weight beside a 600 French title):
     *  the Arabic UI's own variable face (Noto Sans Arabic, OFL — its Latin too), so every weight of the scale holds. */
    private val Arabic = FontFamily(arabic(400), arabic(500), arabic(560), arabic(600), arabic(700))
    /** Set by [OutlawTheme] from the app's language: true while the UI is in Arabic. */
    @Volatile var arabicUi: Boolean = false
    /** The UI face: Inter, unless the Atelier's theme picks another (AtelierTheme; read live); Noto Sans Arabic in Arabic. */
    val Sans: FontFamily get() = if (arabicUi) Arabic else AtelierTheme.sans(Inter)
    /** Design loop r11 (judges r10 + r10b read « +28 1- » in Arabic; measured r10: Noto Sans Arabic's « − » is 3 dp wide
     *  beside Inter's 6 dp « + », so it read as a hyphen): signs and digits of counts keep the Latin face in every language. */
    val Latin: FontFamily get() = AtelierTheme.sans(Inter)
    /** Chaud only, screenshot tests only: Source Serif is not packaged (ADR 0001 §3), so the system serif stands in. */
    val Serif: FontFamily = FontFamily.Serif
    val Mono = FontFamily(mono(400), mono(450), mono(500), mono(600))
}

object OutlawType {
    /** « Modifié » / « Modifiés » labels (ADR 0006 critic leftover c 4.0 s): one token, 13 sp / 560. */
    val modified: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight(560), fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp)
    /** DS-T #5: iOS Large Title 34/41 (Material display slots). Inter tracking (DS-T #15). */
    val largeTitle: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W700, fontSize = 34.sp, lineHeight = 41.sp, letterSpacing = (-0.74).sp)
    /** iOS Title 1 28/34 (Material headlineLarge / headlineMedium). */
    val title1: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W700, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.59).sp)
    /** iOS Title 2 22/28 (Material headlineSmall); page and sheet headings inside content. */
    val display: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W700, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.4).sp)
    /** iOS Title 3 20/25: sheet titles (were 18, against 34 page titles). */
    val titleLarge: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W600, fontSize = 20.sp, lineHeight = 25.sp, letterSpacing = (-0.33).sp)
    /** iOS Headline 17/22. */
    val titleMedium: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W600, fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.22).sp)
    val titleSmall: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W500, fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.13).sp)
    /** Named exception chatProse: assistant prose 15.5/24 (OBSIDIAN body_chat 15.5 / -0.005 em / 1.55). */
    val body: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W400, fontSize = 15.5.sp, lineHeight = 24.sp, letterSpacing = (-0.08).sp)
    /** User bubble 15.5/22. */
    val bodyBubble: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W400, fontSize = 15.5.sp, lineHeight = 22.sp, letterSpacing = (-0.08).sp)
    /** Conversation title inside the top-bar glass capsule. */
    val titleCapsule: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W600, fontSize = 15.sp, lineHeight = 18.sp, letterSpacing = (-0.13).sp)
    /** iOS Body 17/22 (Material bodyLarge): settings rows, list titles. */
    val bodyLarge: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W400, fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.22).sp)
    /** iOS Callout 16/21 (Material bodyMedium). */
    val bodyMedium: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W400, fontSize = 16.sp, lineHeight = 21.sp, letterSpacing = (-0.18).sp)
    // 0.2.2 item 0c: the label styles (times, counts, durations, badges) use Inter's tabular figures (« tnum »), so
    // « 14:02 », « 1 331 lignes » and a live timer keep their width and line up; body text keeps proportional figures.
    /** iOS Footnote 13/18 (Material bodySmall). */
    val bodySmall: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W400, fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = (-0.04).sp)
    /** iOS Subheadline semibold 15/20 (buttons). */
    val labelLarge: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W600, fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.13).sp, fontFeatureSettings = "tnum")
    /** Footnote medium 13/18 (chips, meta rows). */
    val labelMedium: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W500, fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = (-0.04).sp, fontFeatureSettings = "tnum")
    /** Caption 12/16, the floor: nothing under 12 sp ships (section labels). */
    val labelSmall: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W600, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp, fontFeatureSettings = "tnum")
    /** OBSIDIAN code_and_diff 13 / 450 / 1.45, JetBrains Mono with its ligatures on (calt, liga). */
    val code: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Mono, fontWeight = FontWeight(450), fontSize = 13.sp, lineHeight = 19.sp, letterSpacing = 0.sp, fontFeatureSettings = "calt, liga")
    val codeSmall: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Mono, fontWeight = FontWeight.W400, fontSize = 12.sp, lineHeight = 20.sp, letterSpacing = 0.sp)

    /** Assistant prose: Inter 16/24 in Graphite, Source Serif 4 16/25 in Chaud. */
    fun prose(palette: OutlawPalette): TextStyle =
        if (palette == OutlawPalette.CHAUD) {
            TextStyle(fontFamily = OutlawFonts.Serif, fontWeight = FontWeight.W400, fontSize = 16.sp, lineHeight = 25.sp, letterSpacing = 0.sp)
        } else {
            body
        }

    /** Terminal palette (deferred) sets metadata (branch, timings, section labels) in mono. */
    fun meta(palette: OutlawPalette): TextStyle =
        if (palette == OutlawPalette.TERMINAL) labelMedium.copy(fontFamily = OutlawFonts.Mono, letterSpacing = 0.sp) else labelMedium

    /** DS-T #5: one scale — the Material3 slots ARE the iOS ramp (IosType reads the same tokens), every one on Inter (no Roboto fallback). [rtl] drops all tracking (breaks Arabic joining). */
    fun typography(rtl: Boolean = false): Typography {
        fun t(s: TextStyle) = if (rtl) s.copy(letterSpacing = 0.sp) else s
        return Typography(
            displayLarge = t(largeTitle), displayMedium = t(largeTitle), displaySmall = t(largeTitle),
            headlineLarge = t(title1), headlineMedium = t(title1), headlineSmall = t(display),
            titleLarge = t(titleLarge), titleMedium = t(titleMedium), titleSmall = t(titleSmall),
            bodyLarge = t(bodyLarge), bodyMedium = t(bodyMedium), bodySmall = t(bodySmall),
            labelLarge = t(labelLarge), labelMedium = t(labelMedium), labelSmall = t(labelSmall),
        )
    }

    val typography: Typography get() = typography(rtl = false)
}

