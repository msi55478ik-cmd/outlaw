package com.jarves.mh.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import com.jarves.mh.atelier.DesignTokens
import com.jarves.mh.atelier.FontChoice

/**
 * Atelier level 1: the design tokens the app is drawn with RIGHT NOW. One snapshot state, written by the activity
 * from the Atelier store (and by screenshot tests), read by [PocketTheme] and by the token objects that are plain
 * Kotlin (OutlawSpacing, OutlawType, the 0.4 aliases): a read inside composition subscribes, so a change recomposes
 * the whole app live — no restart. [DesignTokens.DEFAULT] = the shipped look.
 */
object AtelierTheme {
    var active: DesignTokens by mutableStateOf(DesignTokens.DEFAULT)

    /** The spacing grid factor (1 = shipped). */
    val spacing: Float get() = active.density.scale

    fun space(base: Dp): Dp = base * active.density.scale

    /** The UI face for the current tokens (mono and code text keep JetBrains Mono whatever is picked). */
    fun sans(inter: FontFamily): FontFamily = when (active.fontFamily) {
        FontChoice.INTER -> inter
        FontChoice.SYSTEM -> FontFamily.Default
        FontChoice.SERIF -> FontFamily.Serif
        FontChoice.MONO -> OutlawFonts.Mono
    }
}

/** Applying tokens to the palette, the radii, and checking a palette is still readable. Pure. */
object AtelierThemeApply {
    fun colors(base: OutlawColors, overrides: Map<String, Long>): OutlawColors {
        if (overrides.isEmpty()) return base
        fun c(role: String, now: Color): Color = overrides[role]?.let { Color(it.toInt()) } ?: now
        return base.copy(
            background = c("background", base.background), surface = c("surface", base.surface),
            surfaceRaised = c("surfaceRaised", base.surfaceRaised), surfaceOverlay = c("surfaceOverlay", base.surfaceOverlay),
            border = c("border", base.border), borderStrong = c("borderStrong", base.borderStrong),
            textPrimary = c("textPrimary", base.textPrimary), textSecondary = c("textSecondary", base.textSecondary),
            textTertiary = c("textTertiary", base.textTertiary), textDisabled = c("textDisabled", base.textDisabled),
            accent = c("accent", base.accent), onAccent = c("onAccent", base.onAccent), accentText = c("accentText", base.accentText),
            accentContainer = c("accentContainer", base.accentContainer), primary = c("primary", base.primary), onPrimary = c("onPrimary", base.onPrimary),
            send = c("send", base.send), onSend = c("onSend", base.onSend), success = c("success", base.success), warning = c("warning", base.warning),
            danger = c("danger", base.danger), info = c("info", base.info),
            diffAddText = c("diffAddText", base.diffAddText), diffAddBackground = c("diffAddBackground", base.diffAddBackground),
            diffDelText = c("diffDelText", base.diffDelText), diffDelBackground = c("diffDelBackground", base.diffDelBackground),
            diffLineNumber = c("diffLineNumber", base.diffLineNumber), codeBackground = c("codeBackground", base.codeBackground),
            // A new accent carries the accent-coloured details along unless they are named themselves.
            needsYouDot = c("needsYouDot", overrides["accent"]?.let { Color(it.toInt()) } ?: base.needsYouDot),
            pendingBorder = c("pendingBorder", overrides["accent"]?.let { Color(it.toInt()) } ?: base.pendingBorder),
            composerBorder = c("composerBorder", base.composerBorder),
        )
    }

    fun colors(base: OutlawColors, tokens: DesignTokens): OutlawColors = colors(base, if (base.isDark) tokens.darkColors else tokens.lightColors)

    fun radius(base: OutlawRadius, scale: Float): OutlawRadius {
        if (scale == 1f) return base
        fun s(d: Dp) = d * scale
        return base.copy(
            xs = s(base.xs), sm = s(base.sm), md = s(base.md), lg = s(base.lg), xl = s(base.xl),
            button = if (base.button >= PILL) base.button else s(base.button),
            bubble = s(base.bubble), composer = s(base.composer),
        )
    }

    /** WCAG contrast ratio of two opaque colours (alpha is ignored). */
    fun contrast(a: Color, b: Color): Double {
        val la = a.copy(alpha = 1f).luminance().toDouble()
        val lb = b.copy(alpha = 1f).luminance().toDouble()
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    /**
     * Why [tokens] would make the app unreadable (empty = fine): body text, buttons and the send key must stay legible on
     * both palettes. Checked before a theme is applied; an unreadable theme is refused and the old one kept.
     */
    fun readabilityProblems(tokens: DesignTokens): List<String> {
        val out = ArrayList<String>()
        for ((name, base) in listOf("sombre" to GraphiteDark, "clair" to GraphiteLight)) {
            val c = colors(base, tokens)
            fun need(fg: Color, bg: Color, min: Double, what: String) {
                val r = contrast(fg, bg)
                if (r < min) out += "thème $name : $what illisible (contraste ${"%.1f".format(java.util.Locale.ROOT, r)}:1, il faut $min:1)"
            }
            need(c.textPrimary, c.background, 4.5, "texte sur le fond")
            need(c.textPrimary, c.surface, 4.5, "texte sur les cartes")
            need(c.textSecondary, c.background, 3.0, "texte secondaire")
            need(c.onPrimary, c.primary, 3.0, "bouton principal")
            need(c.onSend, c.send, 3.0, "bouton Envoyer")
            need(c.onAccent, c.accent, 3.0, "texte sur l’accent")
        }
        return out
    }

    private val PILL = Dp(999f)
}
