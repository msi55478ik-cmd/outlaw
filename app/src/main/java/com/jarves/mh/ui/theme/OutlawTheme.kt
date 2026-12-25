// Outlaw 0.5 theme (lane T, ADR 0001). Drop-in for the 0.4 ui/theme/Theme.kt + ui/design/Tokens.kt.
// Source of truth: design/tokens/tokens.json (copied from outlaw-shots/redesign/tokens at the polish loop's
// final state, R9). Values change through lane T only; TokensJsonTest keeps this file and the JSON equal.
// Graphite ships (dark + light). Chaud and Terminal stay for screenshot tests only (ADR 0001 §3).
// Accent: ambre #F5B941 (dark) / #8A5A00 (light), picked by the person; state only (needs-you, busy, pending).
// Graphite has no blue: info = textSecondary; no second amber: warning = textPrimary + a triangle icon.
package com.jarves.mh.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowCompat

// Contrast (WCAG 2.x) is asserted by ThemeContrastTest over tokens.json rules.textOnSurfaces.
// textTertiary and accent-as-text only on background / surface / surfaceRaised, never on surfaceOverlay.
// The primary button is inverted neutral (primary/onPrimary), not the accent.

@Immutable
data class OutlawColors(
    val background: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val surfaceOverlay: Color,
    val border: Color,
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val textDisabled: Color,
    val accent: Color,
    val onAccent: Color,
    val accentText: Color,
    val accentContainer: Color,
    val primary: Color,
    val onPrimary: Color,
    val send: Color,
    val onSend: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val info: Color,
    val diffAddText: Color,
    val diffAddBackground: Color,
    val diffDelText: Color,
    val diffDelBackground: Color,
    val diffLineNumber: Color,
    val codeBackground: Color,
    val isDark: Boolean,
    /** Needs-you dot (8 dp). Graphite light uses #B87A00 so the small dot does not read brown. */
    val needsYouDot: Color = accent,
    /** Border of an approval card while it waits for the person. */
    val pendingBorder: Color = accent,
    /** Composer outline in Teinté / Réduire la transparence only (in glass tiers the rim replaces it). */
    val composerBorder: Color = borderStrong,
    /** The side drawer and the sheets (Cosmic Carbon #111114 / Warm Paper #F2F0EC); other palettes use their surface. */
    val sidebar: Color = surface,
)

enum class OutlawPalette { GRAPHITE, CHAUD, TERMINAL }

// COSMIC CARBON / WARM PAPER (Guest 2026-10-24 16:38Z, his exact tokens): dark bg #0A0A0C, sheets/drawer #111114, glass
// rgba(22,22,26,.78), user bubble #1C1C21, code #0E0E12, hairline white 8 %, text #F4F4F6 / #8E8E98 / #5A5A64, primary
// white on #0A0A0C; light bg #FAF9F6, sheets/drawer #F2F0EC, glass rgba(255,255,255,.85), bubble #EFECE6, code #F5F3EF,
// hairline black 7 %, text #111113 / #68676E / #9A99A2, primary #111113 on #FAF9F6. Accents: emerald (Linux ready, diff +,
// Autoriser), amber (Studio, permission), coral (error, diff −). WCAG AA kept: tertiary text is #8C8C96 / #6B6A71 (the
// muted #5A5A64 / #9A99A2 is the disabled role, 2.9:1 / 2.7:1), and light emerald / coral / amber as TEXT are the
// AA shades #047857 / #BE123C / #B45309 (#059669 measures 3.6:1, #E11D48 4.46:1, #D97706 3.0:1 on #FAF9F6).
// 0.2.2 item 0c (Guest 3:11 PM « mets-le au niveau des meilleurs », root 3:18 PM « gris très doux, plus de beige ni de noir
// pur »): colour roles from the emerald seed, the Material Theme Builder way — one key colour (emerald #10B981, its AA
// tone #047857 on light) is the only hue: actions (primary, send) take its deeper/brighter tone (#065F46 light, #34D399
// dark) so the accent stays a state colour (ThemeTokensTests.accentIsNeverAButtonFill); the neutrals are true greys:
// light = ChatGPT / Claude's white page #FFFFFF, soft grey surfaces #F7F7F8 / #F4F4F5, hairlines #ECECEF; dark keeps
// Guest's neutral near-black « Cosmic Carbon » (#0A0A0C / #1C1C21). No beige, no black or white action buttons.

/**
 * OUTLAW 0.2.5 (Guest, Nov 6 10:54 AM: « enlève l'émeraude comme le point on va prendre une sorte de couleur spatial »):
 * emerald is retired as the action colour. The ONE action colour is a « spatial » accent taken from a cited real
 * palette, one token set per candidate (light + dark: the state accent / its text, the deeper action tone for buttons,
 * the composer disc, the tinted container and the person's bubble), every pair AA (V025SpatialAccentTest). The two
 * Graphite palettes read [Spatial.current]; diff « + » and success keep their green (a state, not the brand).
 */
@Immutable
data class SpatialAccent(
    val key: String,
    val name: String,
    val source: String,
    val lightAccent: Color,
    val lightAction: Color,
    val lightOnAction: Color,
    val lightContainer: Color,
    val lightDisc: Color,
    val lightBubble: Color,
    val lightBubbleText: Color,
    val lightBubbleMeta: Color,
    val darkAccent: Color,
    val darkAction: Color,
    val darkOnAction: Color,
    val darkContainer: Color,
    val darkDisc: Color,
    val darkBubble: Color,
    val darkBubbleText: Color,
    val darkBubbleMeta: Color,
)

object SpatialAccents {
    /** A — « Indigo Linear »: Linear's brand indigo #5E6AD2 (linear.app brand assets); deeper #4B57C4 for actions. */
    val A = SpatialAccent(
        "A", "Indigo Linear", "Linear brand indigo #5E6AD2",
        lightAccent = Color(0xFF535FCB), lightAction = Color(0xFF4B57C4), lightOnAction = Color(0xFFFFFFFF),
        lightContainer = Color(0xFFEEF0FB), lightDisc = Color(0xFF5E6AD2),
        lightBubble = Color(0xFFE6E8FA), lightBubbleText = Color(0xFF1F2566), lightBubbleMeta = Color(0xFF4A55B8),
        darkAccent = Color(0xFF8A94F0), darkAction = Color(0xFF9BA3F2), darkOnAction = Color(0xFF0A0A0C),
        darkContainer = Color(0xFF1A1C35), darkDisc = Color(0xFF9BA3F2),
        darkBubble = Color(0xFF2B3170), darkBubbleText = Color(0xFFEEF0FF), darkBubbleMeta = Color(0xFFB9BFF7),
    )

    /** B — « Violet nébuleuse »: GitHub Primer's purple scale (#8250DF light, #A371F7 / #BC8CFF dark, primer.style). */
    val B = SpatialAccent(
        "B", "Violet nébuleuse", "GitHub Primer purple #8250DF / #A371F7",
        lightAccent = Color(0xFF8250DF), lightAction = Color(0xFF6639BA), lightOnAction = Color(0xFFFFFFFF),
        lightContainer = Color(0xFFFBEFFF), lightDisc = Color(0xFF8250DF),
        lightBubble = Color(0xFFF3E8FF), lightBubbleText = Color(0xFF3B1A75), lightBubbleMeta = Color(0xFF6E40C9),
        darkAccent = Color(0xFFA371F7), darkAction = Color(0xFFBC8CFF), darkOnAction = Color(0xFF0A0A0C),
        darkContainer = Color(0xFF241838), darkDisc = Color(0xFFBC8CFF),
        darkBubble = Color(0xFF3C1E70), darkBubbleText = Color(0xFFF5EEFF), darkBubbleMeta = Color(0xFFD2B8FF),
    )

    /**
     * C — « Bleu NASA » (Guest's pick, Nov 6 11:32 AM): NASA blue #0B3D91 for actions and the send disc in Light. Every
     * other tone is from the NASA Web Design System palette (nasa.github.io/nasawds-site/components/colors/):
     * $color-primary #105BD8 (accent text on white, 5.98:1), $color-primary-darker #0B3D91, $color-primary-darkest #061F4A,
     * $color-cool-blue #205493, $color-cool-blue-lighter #8BA6CA (the Dark accent and actions: 7.9:1 on the dark page,
     * NASA blue itself is 2.0:1 there), $color-cool-blue-lightest #DCE4EF, $color-primary-alt-lightest #E1F3F8.
     */
    val C = SpatialAccent(
        "C", "Bleu NASA", "NASA blue #0B3D91; NASA Web Design System palette (nasa.github.io/nasawds-site/components/colors)",
        lightAccent = Color(0xFF105BD8), lightAction = Color(0xFF0B3D91), lightOnAction = Color(0xFFFFFFFF),
        lightContainer = Color(0xFFE1F3F8), lightDisc = Color(0xFF0B3D91),
        lightBubble = Color(0xFFDCE4EF), lightBubbleText = Color(0xFF061F4A), lightBubbleMeta = Color(0xFF205493),
        darkAccent = Color(0xFF8BA6CA), darkAction = Color(0xFF8BA6CA), darkOnAction = Color(0xFF0A0A0C),
        darkContainer = Color(0xFF061F4A), darkDisc = Color(0xFF8BA6CA),
        // Design loop r1 (judge r0: « en sombre la bulle reste en #0B3D91, le bleu du thème clair »): the person's bubble in
        // Dark is #8BA6CA at 22 % over the dark page — a calm blue-grey surface (ChatGPT / Claude keep a quiet surface there).
        darkBubble = Color(0xFF262C36), darkBubbleText = Color(0xFFFFFFFF), darkBubbleMeta = Color(0xFFB8C4D6),
    )

    val ALL: List<SpatialAccent> = listOf(A, B, C)
}

/**
 * The palette in force (the person may swap it in Réglages, AccentPick). THE one line that picks the default: C « Bleu NASA », Guest's pick (Nov 6 11:32 AM, « C »). Tests and the
 * sheet may swap it; A and B stay as candidates.
 */
object Spatial {
    /** 0.2.5 item 6: observable, so a pick in Réglages (AccentPick) recolours the open screens at once. */
    var current: SpatialAccent by androidx.compose.runtime.mutableStateOf(SpatialAccents.C)

    fun accent(dark: Boolean): Color = if (dark) current.darkAccent else current.lightAccent
    fun disc(dark: Boolean): Color = if (dark) current.darkDisc else current.lightDisc
}

// One instance per candidate (screens compare palettes by identity).
private val graphiteDarkCache = java.util.concurrent.ConcurrentHashMap<SpatialAccent, OutlawColors>()
private val graphiteLightCache = java.util.concurrent.ConcurrentHashMap<SpatialAccent, OutlawColors>()

val GraphiteDark: OutlawColors get() = graphiteDarkCache.getOrPut(Spatial.current) { graphiteDark(Spatial.current) }

private fun graphiteDark(s: SpatialAccent) = OutlawColors(
    background = Color(0xFF0A0A0C),
    surface = Color(0xFF1C1C21),
    surfaceRaised = Color(0xFF25252B),
    surfaceOverlay = Color(0xFF27272D),
    border = Color(0xFF1E1E1F),
    borderStrong = Color(0xFF313133),
    textPrimary = Color(0xFFF4F4F6),
    textSecondary = Color(0xFF8E8E98),
    textTertiary = Color(0xFF8C8C96),
    textDisabled = Color(0xFF5A5A64),
    // 0.2.5 (Guest Nov 6): the spatial accent is the one action colour (emerald retired, see SpatialAccent).
    accent = s.darkAccent,
    onAccent = s.darkOnAction,
    accentText = s.darkAccent,
    accentContainer = s.darkContainer,
    primary = s.darkAction,
    onPrimary = s.darkOnAction,
    send = s.darkAction,
    onSend = s.darkOnAction,
    success = Color(0xFF10B981),
    warning = Color(0xFFF59E0B),
    danger = Color(0xFFF43F5E),
    info = Color(0xFF8E8E98),
    diffAddText = Color(0xFF10B981),
    diffAddBackground = Color(0xFF0B221C),
    diffDelText = Color(0xFFF43F5E),
    diffDelBackground = Color(0xFF2B1117),
    diffLineNumber = Color(0xFF8C8C96),
    codeBackground = Color(0xFF0E0E12),
    isDark = true,
    needsYouDot = s.darkAccent,
    pendingBorder = Color(0xFFF59E0B),
    composerBorder = Color(0xFF313133),
    sidebar = Color(0xFF111114),
)

val GraphiteLight: OutlawColors get() = graphiteLightCache.getOrPut(Spatial.current) { graphiteLight(Spatial.current) }

private fun graphiteLight(s: SpatialAccent) = OutlawColors(
    background = Color(0xFFFFFFFF),
    surface = Color(0xFFF4F4F5),
    surfaceRaised = Color(0xFFF7F7F8),
    surfaceOverlay = Color(0xFFEDEDF0),
    border = Color(0xFFECECEF),
    borderStrong = Color(0xFFD4D4D8),
    textPrimary = Color(0xFF111113),
    textSecondary = Color(0xFF68686F),
    textTertiary = Color(0xFF6B6B72),
    textDisabled = Color(0xFFA1A1AA),
    accent = s.lightAccent,
    onAccent = s.lightOnAction,
    accentText = s.lightAccent,
    accentContainer = s.lightContainer,
    primary = s.lightAction,
    onPrimary = s.lightOnAction,
    send = s.lightAction,
    onSend = s.lightOnAction,
    success = Color(0xFF047857),
    warning = Color(0xFFB45309),
    danger = Color(0xFFBE123C),
    info = Color(0xFF68686F),
    diffAddText = Color(0xFF047857),
    diffAddBackground = Color(0xFFDDEDE5),
    diffDelText = Color(0xFFBE123C),
    diffDelBackground = Color(0xFFF8E3E5),
    diffLineNumber = Color(0xFF68686F),
    codeBackground = Color(0xFFF7F7F8),
    isDark = false,
    needsYouDot = s.lightAccent,
    pendingBorder = Color(0xFFB45309),
    composerBorder = Color(0xFFD4D4D8),
    sidebar = Color(0xFFF7F7F8),
)

val ChaudDark = OutlawColors(
    background = Color(0xFF1F1E1C),
    surface = Color(0xFF262523),
    surfaceRaised = Color(0xFF2F2E2B),
    surfaceOverlay = Color(0xFF383733),
    border = Color(0xFF34332F),
    borderStrong = Color(0xFF46443F),
    textPrimary = Color(0xFFEEECE6),
    textSecondary = Color(0xFFB3B0A6),
    textTertiary = Color(0xFF99958B),
    textDisabled = Color(0xFF625F59),
    accent = Color(0xFFDF8262),
    onAccent = Color(0xFF1F1E1C),
    accentText = Color(0xFFDF8262),
    accentContainer = Color(0xFF3D2A22),
    primary = Color(0xFFEEECE6),
    onPrimary = Color(0xFF1F1E1C),
    send = Color(0xFFDF8262),
    onSend = Color(0xFF1F1E1C),
    success = Color(0xFF4CC38A),
    warning = Color(0xFFEEECE6), // ADR 0001/0006: the stray second amber is removed; a warning = triangle icon + text colour
    danger = Color(0xFFF66A6E),
    info = Color(0xFF6AA6F8),
    diffAddText = Color(0xFFEEECE6),
    diffAddBackground = Color(0xFF2B382F),
    diffDelText = Color(0xFFEEECE6),
    diffDelBackground = Color(0xFF3F2D2C),
    diffLineNumber = Color(0xFF99958B),
    codeBackground = Color(0xFF1F1E1C),
    isDark = true,
)

val ChaudLight = OutlawColors(
    background = Color(0xFFFAF9F5),
    surface = Color(0xFFF4F2EC),
    surfaceRaised = Color(0xFFEDEAE2),
    surfaceOverlay = Color(0xFFE5E2D9),
    border = Color(0xFFE3E0D6),
    borderStrong = Color(0xFFCFCBBF),
    textPrimary = Color(0xFF1C1B19),
    textSecondary = Color(0xFF5E5B54),
    textTertiary = Color(0xFF67645C),
    textDisabled = Color(0xFFAAA69C),
    accent = Color(0xFFA64A28),
    onAccent = Color(0xFFFFFFFF),
    accentText = Color(0xFFA64A28),
    accentContainer = Color(0xFFF6E7DF),
    primary = Color(0xFF1C1B19),
    onPrimary = Color(0xFFFAF9F5),
    send = Color(0xFFA64A28),
    onSend = Color(0xFFFFFFFF),
    success = Color(0xFF156F47),
    warning = Color(0xFF975A00),
    danger = Color(0xFFC2252B),
    info = Color(0xFF0B62C9),
    diffAddText = Color(0xFF1C1B19),
    diffAddBackground = Color(0xFFDEE5DC),
    diffDelText = Color(0xFF1C1B19),
    diffDelBackground = Color(0xFFEFDED9),
    diffLineNumber = Color(0xFF67645C),
    codeBackground = Color(0xFFFAF9F5),
    isDark = false,
)

val TerminalDark = OutlawColors(
    background = Color(0xFF0A0A0A),
    surface = Color(0xFF121212),
    surfaceRaised = Color(0xFF1A1A1A),
    surfaceOverlay = Color(0xFF242424),
    border = Color(0xFF222222),
    borderStrong = Color(0xFF333333),
    textPrimary = Color(0xFFE8E8E8),
    textSecondary = Color(0xFFA3A3A3),
    textTertiary = Color(0xFF878787),
    textDisabled = Color(0xFF555555),
    accent = Color(0xFFF2A97A),
    onAccent = Color(0xFF0A0A0A),
    accentText = Color(0xFFF2A97A),
    accentContainer = Color(0xFF2A1E16),
    primary = Color(0xFFE8E8E8),
    onPrimary = Color(0xFF0A0A0A),
    send = Color(0xFFF2A97A),
    onSend = Color(0xFF0A0A0A),
    success = Color(0xFF4CC38A),
    warning = Color(0xFFE8E8E8), // ADR 0001/0006: the stray second amber is removed; a warning = triangle icon + text colour
    danger = Color(0xFFF66A6E),
    info = Color(0xFF6AA6F8),
    diffAddText = Color(0xFFE8E8E8),
    diffAddBackground = Color(0xFF192720),
    diffDelText = Color(0xFFE8E8E8),
    diffDelBackground = Color(0xFF2D1D1D),
    diffLineNumber = Color(0xFF878787),
    codeBackground = Color(0xFF0A0A0A),
    isDark = true,
)

val TerminalLight = OutlawColors(
    background = Color(0xFFFFFFFF),
    surface = Color(0xFFFAFAFA),
    surfaceRaised = Color(0xFFF4F4F4),
    surfaceOverlay = Color(0xFFEBEBEB),
    border = Color(0xFFE4E4E4),
    borderStrong = Color(0xFFD0D0D0),
    textPrimary = Color(0xFF171717),
    textSecondary = Color(0xFF5A5A5A),
    textTertiary = Color(0xFF707070),
    textDisabled = Color(0xFFA3A3A3),
    accent = Color(0xFFA84B14),
    onAccent = Color(0xFFFFFFFF),
    accentText = Color(0xFFA84B14),
    accentContainer = Color(0xFFFBEDE4),
    primary = Color(0xFF171717),
    onPrimary = Color(0xFFFFFFFF),
    send = Color(0xFFA84B14),
    onSend = Color(0xFFFFFFFF),
    success = Color(0xFF156F47),
    warning = Color(0xFF975A00),
    danger = Color(0xFFC2252B),
    info = Color(0xFF0B62C9),
    diffAddText = Color(0xFF171717),
    diffAddBackground = Color(0xFFE3ECE8),
    diffDelText = Color(0xFF171717),
    diffDelBackground = Color(0xFFF4E5E5),
    diffLineNumber = Color(0xFF707070),
    codeBackground = Color(0xFFFFFFFF),
    isDark = false,
)

fun outlawColors(palette: OutlawPalette, dark: Boolean): OutlawColors = when (palette) {
    OutlawPalette.GRAPHITE -> if (dark) GraphiteDark else GraphiteLight
    OutlawPalette.CHAUD -> if (dark) ChaudDark else ChaudLight
    OutlawPalette.TERMINAL -> if (dark) TerminalDark else TerminalLight
}

// Legacy names (old screens). DarkOutlawColors / LightOutlawColors now mean the default palette.
// Pocket* aliases stay un-annotated for one release (0-warning gate); PocketAliasCountTest counts their uses.
val DarkOutlawColors: OutlawColors get() = GraphiteDark
val LightOutlawColors: OutlawColors get() = GraphiteLight

/**
 * OUTLAW 0.2.2 (Grok / ChatGPT): the round composer discs — send, voice, call — wear a VISIBLY emerald tone. The light
 * action emerald #065F46 is right for text buttons (AA on white) but reads as a black disc at 36 dp, so the light Graphite
 * disc takes emerald-600 #059669 (white glyph 3.8:1, WCAG 1.4.11). Dark keeps #34D399; another palette keeps its own send.
 */
fun OutlawColors.composerDisc(): Color = when (this.send) {
    // 0.2.5: the Graphite discs take the spatial disc tone (visible at 36 dp, white / near-black glyph ≥ 4.5:1).
    GraphiteLight.send -> Spatial.current.lightDisc
    GraphiteDark.send -> Spatial.current.darkDisc
    else -> this.send
}

val LocalOutlawColors = staticCompositionLocalOf { GraphiteDark }
val LocalOutlawPalette = staticCompositionLocalOf { OutlawPalette.GRAPHITE }

object OutlawTheme {
    val colors: OutlawColors
        @Composable @ReadOnlyComposable get() = LocalOutlawColors.current
    val palette: OutlawPalette
        @Composable @ReadOnlyComposable get() = LocalOutlawPalette.current
    val radius: OutlawRadius
        @Composable @ReadOnlyComposable get() = AtelierThemeApply.radius(OutlawRadius.of(LocalOutlawPalette.current), AtelierTheme.active.radiusScale)
    /** The glass material values for the current colours (ADR 0005a); the policy that picks a tier is lane M's. */
    val glass: GlassMaterial
        @Composable @ReadOnlyComposable get() = OutlawGlass.material(LocalOutlawColors.current)
    val type: OutlawType get() = OutlawType
    val spacing: OutlawSpacing get() = OutlawSpacing
    val sizes: OutlawSizes get() = OutlawSizes
}

val PocketOrange: Color @Composable @ReadOnlyComposable get() = LocalOutlawColors.current.accentText
val PocketBlue: Color @Composable @ReadOnlyComposable get() = LocalOutlawColors.current.accentText
val PocketGreen: Color @Composable @ReadOnlyComposable get() = LocalOutlawColors.current.success
val PocketBackground: Color @Composable @ReadOnlyComposable get() = LocalOutlawColors.current.background
val PocketSurface: Color @Composable @ReadOnlyComposable get() = LocalOutlawColors.current.surface
val PocketSurfaceVariant: Color @Composable @ReadOnlyComposable get() = LocalOutlawColors.current.surfaceRaised
val PocketOutline: Color @Composable @ReadOnlyComposable get() = LocalOutlawColors.current.border

/** ADR 0001 §5: the Material3 bridge, so untouched M3 components read the Outlaw roles. No dynamic colour. */
fun OutlawColors.toM3(): ColorScheme = toM3Scheme(this)

private fun toM3Scheme(c: OutlawColors): ColorScheme = if (c.isDark) {
    darkColorScheme(
        primary = c.primary, onPrimary = c.onPrimary,
        primaryContainer = c.surfaceRaised, onPrimaryContainer = c.textPrimary,
        secondary = c.accent, onSecondary = c.onAccent,
        secondaryContainer = c.accentContainer, onSecondaryContainer = c.textPrimary,
        tertiary = c.success, onTertiary = c.background,
        background = c.background, onBackground = c.textPrimary,
        surface = c.background, onSurface = c.textPrimary,
        surfaceVariant = c.surface, onSurfaceVariant = c.textSecondary,
        surfaceContainerLowest = c.background, surfaceContainerLow = c.surface,
        surfaceContainer = c.surface, surfaceContainerHigh = c.surfaceRaised, surfaceContainerHighest = c.surfaceOverlay,
        outline = c.borderStrong, outlineVariant = c.border,
        error = c.danger, onError = c.background,
        errorContainer = c.diffDelBackground, onErrorContainer = c.textPrimary,
        inverseSurface = c.textPrimary, inverseOnSurface = c.background, inversePrimary = c.background,
        scrim = Color.Black,
    )
} else {
    lightColorScheme(
        primary = c.primary, onPrimary = c.onPrimary,
        primaryContainer = c.surfaceRaised, onPrimaryContainer = c.textPrimary,
        secondary = c.accent, onSecondary = c.onAccent,
        secondaryContainer = c.accentContainer, onSecondaryContainer = c.textPrimary,
        tertiary = c.success, onTertiary = Color.White,
        background = c.background, onBackground = c.textPrimary,
        surface = c.background, onSurface = c.textPrimary,
        surfaceVariant = c.surface, onSurfaceVariant = c.textSecondary,
        surfaceContainerLowest = c.background, surfaceContainerLow = c.surface,
        surfaceContainer = c.surface, surfaceContainerHigh = c.surfaceRaised, surfaceContainerHighest = c.surfaceOverlay,
        outline = c.borderStrong, outlineVariant = c.border,
        error = c.danger, onError = Color.White,
        errorContainer = c.diffDelBackground, onErrorContainer = c.textPrimary,
        inverseSurface = c.textPrimary, inverseOnSurface = c.background, inversePrimary = c.background,
        scrim = Color.Black,
    )
}


internal fun shapesFor(r: OutlawRadius) = Shapes(
    extraSmall = RoundedCornerShape(r.xs),
    small = RoundedCornerShape(r.sm),
    medium = RoundedCornerShape(r.md),
    large = RoundedCornerShape(r.lg),
    extraLarge = RoundedCornerShape(r.xl),
)

enum class AppThemeMode { SYSTEM, DARK, LIGHT }

@Composable
fun PocketTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    palette: OutlawPalette = OutlawPalette.GRAPHITE,
    /** Atelier level 1: the runtime design tokens (default = what the Atelier store holds now; DEFAULT = the shipped look). */
    tokens: com.jarves.mh.atelier.DesignTokens = AtelierTheme.active,
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colors = AtelierThemeApply.colors(outlawColors(palette, isDark), tokens)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val userScale = AppTextSize.scale
    val scaledDensity = if (tokens.fontScale == 1f && userScale == 1f) density else androidx.compose.ui.unit.Density(density.density, density.fontScale * tokens.fontScale * userScale)

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !isDark
            insetsController.isAppearanceLightNavigationBars = !isDark
        }
    }

    // Design loop r7: the Arabic UI draws in its own face (OutlawFonts.Sans reads this flag).
    OutlawFonts.arabicUi = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
    CompositionLocalProvider(
        LocalOutlawColors provides colors,
        LocalOutlawPalette provides palette,
        androidx.compose.ui.platform.LocalDensity provides scaledDensity,
    ) {
        MaterialTheme(
            colorScheme = colors.toM3(),
            typography = OutlawType.typography(rtl = LocalLayoutDirection.current == LayoutDirection.Rtl),
            shapes = shapesFor(AtelierThemeApply.radius(OutlawRadius.of(palette), tokens.radiusScale)),
        ) {
            CompositionLocalProvider(LocalContentColor provides colors.textPrimary, content = content)
        }
    }
}
