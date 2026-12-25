package com.jarves.mh.ui.obsidian

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.jarves.mh.ui.glass.lensSafe
import dev.chrisbanes.haze.hazeEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.ui.theme.OutlawFonts
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * OBSIDIAN & LIQUID GLASS (Guest spec v2.0.0, 2026-10-24): the shared vocabulary of the redesign. Values are the
 * spec's tokens verbatim; the theme palette (OutlawTheme GraphiteDark) carries the neutral half, this object the
 * semantic accents that only the new chrome uses.
 */
@Immutable
object ObsidianColors {
    val bg = Color(0xFF0A0A0C) // Cosmic Carbon
    val elevated = Color(0xFF1C1C21)
    /** Neutral glass icon tile (never brown). */
    val tile = Color(0xFF3C3C3C)
    val glass = Color(0xC716161A) // rgba(22,22,26,.78)
    val glassElevated = Color(0xE61C1C21)
    val hover = Color.White.copy(alpha = 0.08f)
    val specularTop = Color.White.copy(alpha = 0.16f)
    val subtle = Color.White.copy(alpha = 0.07f)
    val text = Color(0xFFF4F4F6)
    val textSecondary = Color(0xFF8E8E98)
    val textMuted = Color(0xFF5A5A64)
    val primaryBg = Color(0xFFFFFFFF)
    val primaryFg = Color(0xFF0A0A0C)
    val secondaryBg = Color.White.copy(alpha = 0.09f)
    val secondaryBorder = Color.White.copy(alpha = 0.16f)
    /** Linux / PRoot ready, lines added, « ● Actif ». */
    val emerald = Color(0xFF10B981)
    /** Agents / engines. */
    val ice = Color(0xFF38BDF8)
    val silver = Color(0xFFE2E8F0)
    /** Hermes, skills, MCP. */
    val amethyst = Color(0xFFA78BFA)
    /** Self-improve and the approval card only (Coffre is silver in v2.0.0). */
    val gold = Color(0xFFF59E0B) // amber (Guest 2026-10-24)
    /** Errors and removed lines. */
    val coral = Color(0xFFF43F5E)
}

/** Light theme twins of the semantic accents (darker, so they read on white). */
@Immutable
object ObsidianColorsLight {
    val emerald = Color(0xFF047857)
    val ice = Color(0xFF0369A1)
    val silver = Color(0xFF334155)
    val amethyst = Color(0xFF6D28D9)
    val gold = Color(0xFFB45309) // amber as AA text on Warm Paper
    val coral = Color(0xFFBE123C)
}

enum class ObsidianAccent { EMERALD, ICE, SILVER, AMETHYST, GOLD, CORAL }

@Composable
fun obsidianAccent(a: ObsidianAccent): Color {
    val dark = OutlawTheme.colors.isDark
    return when (a) {
        // 0.2.5 (Guest Nov 6): the brand accent is the spatial one; ice and amethyst still read as the one accent.
        ObsidianAccent.EMERALD -> com.jarves.mh.ui.theme.Spatial.accent(dark)
        ObsidianAccent.ICE -> com.jarves.mh.ui.theme.Spatial.accent(dark)
        ObsidianAccent.SILVER -> if (dark) ObsidianColors.silver else ObsidianColorsLight.silver
        ObsidianAccent.AMETHYST -> com.jarves.mh.ui.theme.Spatial.accent(dark)
        ObsidianAccent.GOLD -> if (dark) ObsidianColors.gold else ObsidianColorsLight.gold
        ObsidianAccent.CORAL -> if (dark) ObsidianColors.coral else ObsidianColorsLight.coral
    }
}

/** Spec v2.0.0 type scale (Inter as the SF stand-in, JetBrains Mono for code). */
object ObsidianType {
    val hero: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W600, fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.53).sp)
    /** Welcome headline: 28 sp / 600. */
    val welcome: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W600, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.62).sp)
    val section: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W600, fontSize = 17.sp, lineHeight = 23.sp, letterSpacing = (-0.26).sp)
    val body: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W400, fontSize = 15.5.sp, lineHeight = 24.sp, letterSpacing = (-0.08).sp)
    val code: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Mono, fontWeight = FontWeight(450), fontSize = 13.sp, lineHeight = 19.sp, letterSpacing = 0.sp, fontFeatureSettings = "calt, liga")
    /** 0.2.0 (carried, weight contrast): meta is Regular and grey; only names and headings carry weight (W600). */
    val caption: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W400, fontSize = 12.sp, lineHeight = 15.sp, letterSpacing = 0.12.sp)
    /** Pills and rows: 13.5 / 600, anchors. */
    val pill: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W600, fontSize = 13.5.sp, lineHeight = 18.sp, letterSpacing = (-0.2).sp)
    val row: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W500, fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.15).sp)
    /** 2.1 finesse (Guest 15:47Z, ChatGPT reference): the home's title, Medium — no bold hero. 2.2 « pro »: 24 sp, display tracking. */
    val calmTitle: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W500, fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.5).sp)
    /** 2.2 « pro »: a destination (drawer), 15 sp Medium — above the Regular items it leads to (ChatGPT, Linear). */
    val navRow: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W500, fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.15).sp)
    /** 2.1 finesse: a plain list row (quick actions, drawer destinations and chats), 15 sp Regular. */
    val quietRow: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W400, fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.1).sp)
    /** 2.1 finesse: a quiet secondary line (status, section titles), 13 sp Regular. */
    val quiet: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W400, fontSize = 13.sp, lineHeight = 17.sp, letterSpacing = 0.sp)
    /** 2.1 finesse: the header's centre pill label, 15 sp Medium (was 15.5 sp SemiBold). */
    val chromeTitle: TextStyle get() = TextStyle(fontFamily = OutlawFonts.Sans, fontWeight = FontWeight.W500, fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.2).sp)
}

/**
 * 2.1 « finesse » tokens (Guest 2026-10-25 15:47Z: « L’interface doit être plus fine comparée à celle de ChatGPT »).
 * Visible sizes only: every control keeps its 48 dp touch target through padding ([MIN_TOUCH]).
 */
object ObsidianFinesse {
    /** The home's Outlaw mark (was 64 dp in a 180 dp halo). */
    val idleLogo: Dp = 40.dp
    /** Thin outline icons of plain list rows (quick actions, drawer). */
    val quickIcon: Dp = 18.dp
    /** Header and composer icons (were 21–22 dp). */
    val chromeIcon: Dp = 20.dp
    /** The header's round buttons and capsule: 40 dp of glass, no drop shadow (was 44 dp with an 8 dp shadow). */
    val chromeButton: Dp = 40.dp
    val chromeShadow: Dp = 0.dp

    // 2.1 design system (MY/DESIGN_SYSTEM.md, the one token set every design lane uses): icon sizes (Lucide, 1.5 px
    // stroke at 24 dp via OutlawSizes.iconStroke), the hairline, the row and card shapes. Colours stay
    // OutlawTheme.colors (one accent: colors.accent), spacing OutlawSpacing, radii OutlawTheme.radius, type ObsidianType.
    /** Inline glyphs: row icons, chips, status. */
    val iconSmall: Dp = 18.dp
    /** Chrome: header, composer, sheet header actions. */
    val iconMedium: Dp = 20.dp
    /** Empty states and the rare standalone glyph. */
    val iconLarge: Dp = 24.dp
    /** Borders and dividers: one hairline, no shadow, no glow. */
    val hairline: Dp = 0.5.dp
    /** A list row's minimum height (= the touch target). */
    val rowMinHeight: Dp = MIN_TOUCH

    // 2.2 « plus pro » (Guest 2026-10-25 21:24Z, MY/PRO_DIRECTION.md): flat chrome, a neutral bubble, neutral counters.
    /** Chrome draws no specular rim or top highlight: a flat fill and one flat hairline ([chromeBorder]). */
    const val chromeSpecular: Boolean = false
    /** The person's message bubble: one uniform radius, no tail. */
    val bubbleRadius: Dp = 20.dp
    /** The inline message actions' glyph (copy, edit) under the person's bubble; the target stays 48 dp. */
    val messageActionIcon: Dp = 16.dp
    /** How far a [messageActionIcon] glyph sits inside its 48 dp target: the action row is offset by it, so the glyph's
     *  edge lines up with the message's edge (critic R2 N1). */
    val messageActionInset: Dp = (48.dp - messageActionIcon) / 2
    /** The person's bubble keeps this gutter on its start side (0.1.1, WhatsApp density: was 56 dp). */
    val userBubbleStartGutter: Dp = 48.dp

    /** The person's bubble fill: [tonalFill] composited over the page, solid (ChatGPT, Claude) — never the accent. */
    @Composable
    fun userBubbleFill(): Color {
        // One tone family: the tonal fill, made solid over the page (so the text over it never sees through to content).
        return tonalFill().compositeOver(OutlawTheme.colors.background)
    }

    // 2.2.0-beta2 (Guest 2026-10-26 09:47Z, his Espresso / ChatGPT-Puck refs): in a NAMED AGENT's chat both sides are
    // bubbles, iMessage-style. The main chat keeps the 2.2 look (prose on the page, the person's neutral bubble).
    /** The agent's bubble in its own chat: the same neutral tone a step above the page (dark and light). */
    @Composable
    fun agentBubbleFill(): Color = when {
        // Design loop r5 (judges r3 + r4, room 5/10; Buzz / Slack / Discord channel rows): in a room a member's words sit
        // flat on the page under its name — no bubble; the agent's own chat keeps Guest's iMessage bubbles.
        LocalRoomRow.current -> Color.Transparent
        OutlawTheme.colors.isDark -> AGENT_BUBBLE_DARK
        else -> AGENT_BUBBLE_LIGHT
    }

    /** 0.2.0 F1 (Dot / Muse refs, « fil plus doux »): in an agent's chat the agent's bubble is a soft flat grey — #F3F3F3 on the
     *  light page, #262628 on the dark one (Guest's Muse dark captures; #303030 left the grey hour under AA) — and every bubble of that chat has the rounder [agentChatBubbleRadius]. The main
     *  and code chats keep [bubbleRadius] and their own fills (Guest 11:55: the references are for the agent side only). */
    val AGENT_BUBBLE_LIGHT = Color(0xFFF3F3F3)
    val AGENT_BUBBLE_DARK = com.jarves.mh.ui.theme.AgentDark.BUBBLE // 0.2.0 G1: #303030 on the black agent page (Muse dark)

    /** 0.2.0 F1: the bubbles of an agent's chat (both sides, the typing bubble too). */
    val agentChatBubbleRadius: Dp = 24.dp

    /** A bubble in an agent's chat is never wider than this share of the list's width (both sides). 0.1.1 (Guest's
     *  WhatsApp ref): 92 %, about 90 % of the screen inside the 10 dp gutters (was 80 %). */
    const val agentBubbleMaxFraction: Float = 0.92f

    /** Consecutive bubbles from one side sit this far apart in an agent's chat… */
    val agentGroupGap: Dp = 4.dp

    /** …and a change of side adds this much (4 + 8 = 12 dp between sides). */
    val agentSideGapExtra: Dp = 8.dp

    /** Text on the person's coloured bubble in an agent's chat: always white (Guest's refs). */
    val onAgentUserBubble: Color = Color.White

    /**
     * Outlaw 0.1.1 final, item 3 (Guest after vc45): the person's bubble is a pale emerald in EVERY chat (main, code,
     * agents, groups) with dark text; in dark mode a deep emerald with light text — both well past AA (≈ 9:1).
     */
    @Composable
    fun personBubbleFill(): Color = if (OutlawTheme.colors.isDark) PERSON_BUBBLE_DARK else PERSON_BUBBLE_LIGHT

    @Composable
    fun onPersonBubble(): Color = personBubbleInk(OutlawTheme.colors.isDark).text

    /** The hour in the person's bubble: quieter than the text, still ≥ 4.5:1 on the fill. */
    @Composable
    fun personBubbleMeta(): Color = personBubbleInk(OutlawTheme.colors.isDark).meta

    /** 0.2.5: the spatial tint of the palette in force (it was pale / deep emerald). */
    val PERSON_BUBBLE_LIGHT: Color get() = com.jarves.mh.ui.theme.Spatial.current.lightBubble
    val PERSON_BUBBLE_DARK: Color get() = com.jarves.mh.ui.theme.Spatial.current.darkBubble

    /** The person's bubble: its fill, its text and its hour (the hour may be translucent; composited it stays ≥ 4.5:1). */
    data class PersonBubbleInk(val fill: Color, val text: Color, val meta: Color)

    /** Near-black text for a light agent colour (AgentColors' ink). */
    private val BUBBLE_INK = Color(0xFF15151A)

    /**
     * OUTLAW 0.2.2 (root, Nov 4: « la bulle de l'utilisateur est toujours émeraude ; la couleur de l'agent n'est qu'un
     * accent »): the person's bubble is the pale / deep emerald of 0.1.1 final in EVERY chat — main, code, groups and named
     * agents alike (this reverses 0.1.2's agent-coloured bubble). An agent's colour stays an accent: its avatar and small
     * touches such as the « vu » disc, drawn from [agentAccentInk].
     */
    fun personBubbleInk(dark: Boolean): PersonBubbleInk =
        com.jarves.mh.ui.theme.Spatial.current.let { s ->
            if (dark) PersonBubbleInk(s.darkBubble, s.darkBubbleText, s.darkBubbleMeta)
            else PersonBubbleInk(s.lightBubble, s.lightBubbleText, s.lightBubbleMeta)
        }

    /** The person's bubble for the theme in force (always emerald, see [personBubbleInk]). */
    @Composable
    fun personBubbleInk(): PersonBubbleInk = personBubbleInk(OutlawTheme.colors.isDark)

    /**
     * OUTLAW 0.2.2 (Guest, Nov 4 10:27 AM, back to his 0.1.2 rule; x-refs/a-agents/dots-*): in a named AGENT's chat the
     * person's bubble wears that agent's colour, solid, with white or near-black text (AA) — [agentAccentInk]. With no agent
     * (main, code, group chats) it stays the emerald of [personBubbleInk].
     */
    fun personBubbleInk(agentColour: Color?, dark: Boolean): PersonBubbleInk =
        if (agentColour == null) personBubbleInk(dark) else agentAccentInk(agentColour, dark)

    /** [personBubbleInk] for the chat's agent (null: emerald) with the theme's darkness. */
    @Composable
    fun personBubbleInk(agentColour: Color?): PersonBubbleInk = personBubbleInk(agentColour, OutlawTheme.colors.isDark)

    /**
     * An agent's colour as an ACCENT fill (its « vu » disc, small marks): [agentColour] solid with white or near-black on it,
     * whichever reads better; when neither reaches [AGENT_USER_BUBBLE_MIN_CONTRAST] the colour is darkened (OKLab lightness,
     * hue kept) and the ink is white. No agent: the emerald of [personBubbleInk]. Never the person's bubble (0.2.2).
     */
    fun agentAccentInk(agentColour: Color?, dark: Boolean): PersonBubbleInk {
        if (agentColour == null) return personBubbleInk(dark)
        val base = agentColour.copy(alpha = 1f)
        val onWhite = contrastWithWhite(base)
        val onInk = (base.luminance() + 0.05f) / (BUBBLE_INK.luminance() + 0.05f)
        val (fill, text) = when {
            onWhite >= onInk && onWhite >= AGENT_USER_BUBBLE_MIN_CONTRAST -> base to Color.White
            onInk > onWhite && onInk >= AGENT_USER_BUBBLE_MIN_CONTRAST -> base to BUBBLE_INK
            else -> agentUserBubbleFill(base) to Color.White
        }
        // The hour: the text's colour, as quiet as AA allows (WhatsApp's lighter time), else the text's own colour.
        val meta = listOf(0.8f, 0.85f, 0.9f).map { text.copy(alpha = it) }
            .firstOrNull { m -> contrastOf(m.compositeOver(fill), fill) >= 4.5f } ?: text
        return PersonBubbleInk(fill, text, meta)
    }

    /** An agent's accent for the theme in force: [agentAccentInk] with the theme's darkness. */
    @Composable
    fun agentAccentInk(agentColour: Color?): PersonBubbleInk = agentAccentInk(agentColour, OutlawTheme.colors.isDark)

    private fun contrastOf(a: Color, b: Color): Float {
        val la = a.luminance() + 0.05f; val lb = b.luminance() + 0.05f
        return if (la > lb) la / lb else lb / la
    }

    /**
     * The person's bubble in an agent's chat: [base] (the agent's colour, else the theme accent), darkened only as far as
     * white text needs ([AGENT_USER_BUBBLE_MIN_CONTRAST]). Critic R4 N3: the darkening lowers OKLCH lightness alone, hue
     * kept and chroma kept as far as sRGB allows, so a blue stays a vivid blue (the dark accent #48AAFF becomes about
     * #0075C2) instead of greying toward black; an accent that already passes is used as is.
     */
    fun agentUserBubbleFill(base: Color): Color {
        val opaque = base.copy(alpha = 1f)
        if (contrastWithWhite(opaque) >= AGENT_USER_BUBBLE_MIN_CONTRAST) return opaque
        val (l, a, b) = Oklab.of(opaque)
        val chroma = kotlin.math.hypot(a, b)
        val hue = kotlin.math.atan2(b, a)
        var lightness = l
        var c = opaque
        for (step in 0 until 200) {
            lightness -= 0.005f
            // Quantised to 8 bits per channel, as the screen draws it, so the contrast holds on the pixels too.
            c = Color(Oklab.toColorInGamut(lightness, chroma, hue).toArgb())
            if (contrastWithWhite(c) >= AGENT_USER_BUBBLE_MIN_CONTRAST) break
        }
        return c
    }

    /**
     * The person's bubble fill from an agent's own colour when it has one (the features lane's per-agent colour, then the
     * agent's shell tint), else the theme [accent] — the single path for every agent chat; text on it is always white.
     */
    fun agentUserBubbleFill(agentColour: Color?, accent: Color): Color = agentUserBubbleFill(agentColour ?: accent)

    /** WCAG contrast of white text over [c] (opaque). */
    fun contrastWithWhite(c: Color): Float = 1.05f / (c.luminance() + 0.05f)

    /** Critic R4 N2: 4.8:1, a margin over AA's 4.5 for 15 sp anti-aliased text on a low-end panel. */
    const val AGENT_USER_BUBBLE_MIN_CONTRAST: Float = 4.8f

    /** OKLab (Björn Ottosson), enough for a lightness-only darkening. */
    internal object Oklab {
        private fun toLinear(v: Float): Float = if (v <= 0.04045f) v / 12.92f else Math.pow(((v + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
        private fun toGamma(v: Float): Float = if (v <= 0.0031308f) 12.92f * v else (1.055 * Math.pow(v.toDouble(), 1 / 2.4) - 0.055).toFloat()

        fun of(c: Color): Triple<Float, Float, Float> {
            val r = toLinear(c.red); val g = toLinear(c.green); val b = toLinear(c.blue)
            val l = Math.cbrt((0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b))
            val m = Math.cbrt((0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b))
            val s = Math.cbrt((0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b))
            return Triple(
                (0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s).toFloat(),
                (1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s).toFloat(),
                (0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s).toFloat(),
            )
        }

        private fun linear(lightness: Float, a: Float, b: Float): FloatArray {
            val l = (lightness + 0.3963377774f * a + 0.2158037573f * b).let { it * it * it }
            val m = (lightness - 0.1055613458f * a - 0.0638541728f * b).let { it * it * it }
            val s = (lightness - 0.0894841775f * a - 1.2914855480f * b).let { it * it * it }
            return floatArrayOf(
                4.0767416621f * l - 3.3077115913f * m + 0.2309699292f * s,
                -1.2684380046f * l + 2.6097574011f * m - 0.3413193965f * s,
                -0.0041960863f * l - 0.7034186147f * m + 1.7076147010f * s,
            )
        }

        /** The colour at [lightness] and [hue], its chroma lowered only as far as sRGB needs. */
        fun toColorInGamut(lightness: Float, chroma: Float, hue: Float): Color {
            var c = chroma
            var rgb = linear(lightness, c * kotlin.math.cos(hue), c * kotlin.math.sin(hue))
            while (c > 0f && rgb.any { it < -1e-4f || it > 1f + 1e-4f }) {
                c = (c - 0.002f).coerceAtLeast(0f)
                rgb = linear(lightness, c * kotlin.math.cos(hue), c * kotlin.math.sin(hue))
            }
            return Color(toGamma(rgb[0].coerceIn(0f, 1f)), toGamma(rgb[1].coerceIn(0f, 1f)), toGamma(rgb[2].coerceIn(0f, 1f)))
        }
    }

    /** The tonal fill of a secondary control (the drawer's « Nouvelle discussion », counters). */
    @Composable
    fun tonalFill(): Color = OutlawTheme.colors.textPrimary.copy(alpha = if (OutlawTheme.colors.isDark) 0.08f else 0.05f)
}

/** 2.2 « pro »: the chrome's one flat hairline (no gradient rim). */
@Composable
fun chromeBorder(): BorderStroke = BorderStroke(ObsidianFinesse.hairline, OutlawTheme.colors.border)

/**
 * 2.2 « pro »: a neutral counter at a row's end (« 2 »): a hairline capsule, caption in the secondary ink. A count is
 * information, not an alarm, so no colour fill; [description] is what TalkBack reads (« 2 propositions prêtes »).
 */
@Composable
fun CountBadge(count: Int, description: String, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(ObsidianFinesse.tonalFill())
            .border(chromeBorder(), RoundedCornerShape(50))
            .padding(horizontal = 7.dp, vertical = 2.dp)
            .clearAndSetSemantics { contentDescription = description; testTag = COUNT_BADGE_TAG },
        contentAlignment = Alignment.Center,
    ) { Text(count.toString(), style = ObsidianType.caption, color = c.textSecondary, maxLines = 1) }
}

const val COUNT_BADGE_TAG = "obsidian-count-badge"

/** Spec motion: stiffness 380, damping 30, mass 1 → damping ratio 30 / (2·√380) ≈ 0.77. */
object ObsidianMotion {
    const val STIFFNESS = 380f
    const val DAMPING = 30f
    const val MASS = 1f
    val DAMPING_RATIO: Float = (DAMPING / (2.0 * Math.sqrt((STIFFNESS * MASS).toDouble()))).toFloat()
    const val PRESS_SCALE = 0.97f
    const val ENTER_SCALE = 0.96f
    fun <T> springy(): SpringSpec<T> = com.jarves.mh.ui.motion.obsidianSpringSpec(DAMPING_RATIO, STIFFNESS)
    fun <T> springNoBounce(): SpringSpec<T> = com.jarves.mh.ui.motion.obsidianSpringSpec(Spring.DampingRatioNoBouncy, STIFFNESS)
    /** beta2 SharedTransitionLayout morphs (Guest 2026-10-24): stiffness 380, damping ratio 0.78. */
    const val MORPH_DAMPING_RATIO = 0.78f
    fun <T> morph(): SpringSpec<T> = com.jarves.mh.ui.motion.obsidianSpringSpec(MORPH_DAMPING_RATIO, STIFFNESS)
    /** beta2: diff open / close and its chevron (Guest 2026-10-24): stiffness 400, damping ratio 0.82. */
    const val FOLD_STIFFNESS = 400f
    const val FOLD_DAMPING_RATIO = 0.82f
    fun <T> fold(): SpringSpec<T> = com.jarves.mh.ui.motion.obsidianSpringSpec(FOLD_DAMPING_RATIO, FOLD_STIFFNESS)
    /** beta2: the « @ » sheet's entrance (damping ratio 0.76). */
    fun <T> sheet(): SpringSpec<T> = com.jarves.mh.ui.motion.obsidianSpringSpec(0.76f, STIFFNESS)
}

/** The spec's micro-interaction: scale 0.97 while pressed (spring) and a tick haptic on release. */
fun Modifier.obsidianPress(
    enabled: Boolean = true,
    role: Role = Role.Button,
    onClickLabel: String? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && enabled) ObsidianMotion.PRESS_SCALE else 1f, ObsidianMotion.springy(), label = "obs-press")
    val view = LocalView.current
    this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(interactionSource = source, indication = null, enabled = enabled, role = role, onClickLabel = onClickLabel) {
            view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 23) HapticFeedbackConstants.CONTEXT_CLICK else HapticFeedbackConstants.CLOCK_TICK)
            onClick()
        }
}

/** Entry: scale 0.96 → 1 with a fade, on the spec spring. Runs once per key. */
fun Modifier.obsidianEnter(key: Any? = Unit): Modifier = composed {
    val reduced = com.jarves.mh.ui.motion.LocalReducedMotion.current
    val progress = remember(key) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(key) { progress.animateTo(1f, ObsidianMotion.springNoBounce()) }
    this.graphicsLayer {
        val p = progress.value
        alpha = p.coerceIn(0f, 1f)
        val s = ObsidianMotion.ENTER_SCALE + (1f - ObsidianMotion.ENTER_SCALE) * p
        scaleX = s; scaleY = s
    }
}

/**
 * AUDIT v3 §1.3: the specular highlight sits on the TOP edge only — white .18 along the top, gone by a third of the
 * height, nothing on the sides or bottom (light theme: a faint black hairline, since white on white reads as nothing).
 */
@Composable
fun specularBorder(strong: Boolean = false): BorderStroke {
    val dark = OutlawTheme.colors.isDark
    // Guest 2026-10-24: a 0.5 dp hairline all round (white .08 on Cosmic Carbon, black .07 on Warm Paper) and, in the
    // dark, the top specular white .16 fading into it by a third of the height.
    return if (dark) {
        BorderStroke(
            0.5.dp,
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = if (strong) 0.22f else 0.16f),
                0.32f to Color.White.copy(alpha = 0.08f),
                1f to Color.White.copy(alpha = 0.08f),
            ),
        )
    } else {
        BorderStroke(0.5.dp, Color.Black.copy(alpha = 0.07f))
    }
}

/**
 * AUDIT v3 §1.3: an ultra-diffuse radial halo (5 % by default) drawn behind the content, so the smoked glass over it
 * has light to refract — behind the /▮ emblem and under the composer.
 */
fun Modifier.radialGlow(color: Color, alpha: Float = 0.05f, radiusFraction: Float = 0.75f, centerYFraction: Float = 0.5f): Modifier =
    this.drawBehind {
        val r = size.maxDimension * radiusFraction
        drawRect(
            Brush.radialGradient(
                listOf(color.copy(alpha = alpha), color.copy(alpha = alpha * 0.35f), Color.Transparent),
                center = Offset(size.width / 2f, size.height * centerYFraction),
                radius = r.coerceAtLeast(1f),
            ),
        )
    }

/**
 * AUDIT v3 §1.3: Apple's continuous-curvature corner (« squircle »): each corner is two cubic segments whose handles
 * run past the tangent point (smoothing 0.6, as iOS draws it), not a circular arc.
 */
class SquircleShape(private val radius: Dp) : Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density): androidx.compose.ui.graphics.Outline {
        val r = with(density) { radius.toPx() }.coerceAtMost(minOf(size.width, size.height) / 2f)
        val w = size.width
        val h = size.height
        // The curve starts 1.28 r from the corner and its handles reach 72 % of the way in: one cubic per corner whose
        // curvature ramps up from 0 (continuous), unlike a circular arc that jumps to 1/r at the tangent point.
        val s = (r * 1.28f).coerceAtMost(minOf(w, h) / 2f)
        val t = s * 0.72f
        val p = androidx.compose.ui.graphics.Path().apply {
            moveTo(s, 0f)
            lineTo(w - s, 0f)
            cubicTo(w - s + t, 0f, w, s - t, w, s)
            lineTo(w, h - s)
            cubicTo(w, h - s + t, w - s + t, h, w - s, h)
            lineTo(s, h)
            cubicTo(s - t, h, 0f, h - s + t, 0f, h - s)
            lineTo(0f, s)
            cubicTo(0f, s - t, s - t, 0f, s, 0f)
            close()
        }
        return androidx.compose.ui.graphics.Outline.Generic(p)
    }

    override fun equals(other: Any?): Boolean = other is SquircleShape && other.radius == radius
    override fun hashCode(): Int = radius.hashCode()
}

/** AUDIT v3 §1.1: the trace line's soft grey (#A1A1AA on obsidian; the theme's secondary text in light). */
@Composable
fun traceColor(): Color = if (OutlawTheme.colors.isDark) Color(0xFFA1A1AA) else OutlawTheme.colors.textSecondary

/** 0.1.1: an opaque pill surface (« Revenir en bas »): white on paper, raised carbon in dark. */
@Composable
fun obsidianSolidPillFill(): Color = if (OutlawTheme.colors.isDark) Color(0xFF1C1C21) else Color(0xFFFFFFFF)

/** Glass fill for small floating controls (pills, round buttons): look-only, the real blur belongs to GlassSurface. */
@Composable
fun obsidianGlassFill(elevated: Boolean = false): Color {
    val dark = OutlawTheme.colors.isDark
    return when {
        // Cosmic Carbon (Guest 2026-10-24): glass rgba(22,22,26,.78), the raised form #1C1C21 at .90.
        dark && elevated -> Color(0xE61C1C21)
        // Design loop r3 (judge r1, twice: header circles #131317 on #0A0A0C = 1.07:1, the shapes vanished): small dark
        // controls sit on #1F1F24 (ChatGPT dark's raised grey), still a touch translucent.
        dark -> Color(0xF21F1F24)
        // Warm Paper: glass rgba(255,255,255,.85), the raised form .92.
        elevated -> Color(0xEBFFFFFF)
        else -> Color(0xD9FFFFFF)
    }
}

/**
 * A smoked-glass surface (look tier): fill, specular rim, soft shadow — black .55 on Cosmic Carbon, the theme's own
 * soft key (black 5 %, « 0 4 20 rgba(0,0,0,.05) ») on Warm Paper, where a heavy shadow would read as a grey box.
 */
@Composable
fun Modifier.obsidianGlass(
    shape: Shape,
    fill: Color,
    border: BorderStroke,
    shadow: Dp = 10.dp,
    tint: Brush? = null,
    /** beta2: the 1 dp top specular of the floating pills and the « @ » sheet. */
    specularTop: Boolean = false,
): Modifier = this
    .then(
        if (shadow > 0.dp) {
            val key = if (OutlawTheme.colors.isDark) Color.Black.copy(alpha = 0.55f) else OutlawTheme.glass.shadowKey
            Modifier.shadow(shadow, shape, ambientColor = key, spotColor = key)
        } else Modifier,
    )
    .clip(shape)
    .background(fill)
    .then(if (tint != null) Modifier.background(tint) else Modifier)
    .border(border, shape)
    .then(if (specularTop) Modifier.topSpecular(OutlawTheme.colors.isDark) else Modifier)

/**
 * beta2 floating glass (Guest 2026-10-24): a 1 dp specular line along the top edge — #E6FFFFFF on Light, #2EFFFFFF on
 * Dark — inside the (already clipped) shape. Plain drawing, no shader: the same on Complet and Allégé.
 */
fun Modifier.topSpecular(dark: Boolean): Modifier = drawWithContent {
    drawContent()
    val w = 1.dp.toPx()
    drawRect(
        Brush.horizontalGradient(
            0f to Color.Transparent,
            0.18f to GlassSpecular.of(dark),
            0.82f to GlassSpecular.of(dark),
            1f to Color.Transparent,
        ),
        size = androidx.compose.ui.geometry.Size(size.width, w),
    )
}

/** beta2: the top specular colours (Light #E6FFFFFF, Dark #2EFFFFFF). */
object GlassSpecular {
    val LIGHT = Color(0xE6FFFFFF)
    val DARK = Color(0x2EFFFFFF)
    fun of(dark: Boolean): Color = if (dark) DARK else LIGHT
}

/** Horizontal fade on the trailing edge instead of a hard cut (spec: « fade masks, never hard truncation »). */
fun Modifier.fadeEnd(fraction: Float = 0.14f): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val start = size.width * (1f - fraction)
        drawRect(
            brush = Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = start, endX = size.width),
            topLeft = Offset(start, 0f),
            blendMode = BlendMode.DstIn,
        )
    }

/**
 * A round glass button (ChatGPT iOS: 44 dp header buttons). The glass is [size]; the touch target around it is never
 * under 48 dp (A11yAudit), the extra ring transparent.
 */
@Composable
fun GlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 38.dp,
    tint: Color = OutlawTheme.colors.textPrimary,
    /** Frost the content scrolling under it (the chat header's buttons); see [glassBackdrop]. */
    frost: Boolean = false,
    /** 2.1 finesse: the header passes [ObsidianFinesse.chromeShadow] (none). */
    shadow: Dp = 8.dp,
    iconSize: Dp = if (size >= 44.dp) 21.dp else 19.dp,
    /** 2.2 « pro »: header chrome passes `!ObsidianFinesse.chromeSpecular` — a flat hairline, no specular rim or top line. */
    flat: Boolean = false,
) {
    Box(
        modifier
            .size(maxOf(size, MIN_TOUCH))
            .obsidianPress(onClickLabel = contentDescription, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(size)
                .obsidianGlass(CircleShape, if (frost && glassFrosts()) Color.Transparent else obsidianGlassFill(), if (flat) chromeBorder() else specularBorder(), shadow = shadow, specularTop = frost && !flat)
                .then(if (frost) Modifier.glassBackdrop(obsidianGlassFill(), shape = CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, Modifier.size(iconSize), tint = tint) }
    }
}

/** The smallest touch target of a control (Material / A11yAudit): 48 dp. */
val MIN_TOUCH: Dp = 48.dp

/**
 * A glass pill: a row of content in a capsule (header model pill, suggestions, lightbox actions). A tappable pill keeps
 * its glass at [height] but its touch target is never under 48 dp (the ring above and below is transparent).
 */
@Composable
fun GlassPill(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    height: Dp = 36.dp,
    fill: Color = obsidianGlassFill(),
    border: BorderStroke = specularBorder(),
    shadow: Dp = 8.dp,
    horizontalPadding: Dp = 13.dp,
    /** Frost the content scrolling under it (header pill); see [glassBackdrop]. */
    frost: Boolean = false,
    /** 2.2 « pro »: no top specular line (pass a flat [border] too, e.g. [chromeBorder]). */
    flat: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val shape = RoundedCornerShape(50)
    val inset = if (onClick != null && height < MIN_TOUCH) (MIN_TOUCH - height) / 2 else 0.dp
    Box(
        modifier
            .heightIn(min = height + inset * 2)
            .then(if (onClick != null) Modifier.obsidianPress(onClickLabel = onClickLabel, onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .matchParentSize()
                .padding(vertical = inset)
                .obsidianGlass(shape, if (frost && glassFrosts()) Color.Transparent else fill, border, shadow, specularTop = frost && !flat)
                .then(if (frost) Modifier.glassBackdrop(fill, shape = shape) else Modifier),
        )
        Row(
            Modifier.heightIn(min = height).padding(horizontal = horizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            content = content,
        )
    }
}

/** App-Store style secondary pill: rgba(255,255,255,.09) fill, .16 border, white label (« ↓ Obtenir · 75 Mo »). */
@Composable
fun StorePill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = OutlawTheme.colors
    val dark = c.isDark
    Box(
        modifier
            .heightIn(min = 32.dp)
            .clip(RoundedCornerShape(50))
            .background(if (dark) ObsidianColors.secondaryBg else Color.Black.copy(alpha = 0.06f))
            .border(1.dp, if (dark) ObsidianColors.secondaryBorder else Color.Black.copy(alpha = 0.12f), RoundedCornerShape(50))
            .obsidianPress(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = ObsidianType.pill.copy(fontSize = 13.sp), color = if (enabled) c.textPrimary else c.textTertiary, maxLines = 1, softWrap = false)
    }
}

/** Primary action: pure white capsule with #09090B text (inverted in light theme). */
@Composable
fun WhitePill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, height: Dp = 36.dp, enabled: Boolean = true, leading: (@Composable () -> Unit)? = null) {
    val c = OutlawTheme.colors
    Row(
        modifier
            .heightIn(min = height)
            .clip(RoundedCornerShape(50))
            .background(if (enabled) c.primary else c.surfaceOverlay)
            .obsidianPress(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        leading?.invoke()
        Text(label, style = ObsidianType.pill.copy(fontSize = 14.5.sp), color = if (enabled) c.onPrimary else c.textTertiary, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
    }
}

/** « ● Actif » / « ● Connecté »: the only glowing badge, emerald. */
@Composable
fun EmeraldBadge(label: String, modifier: Modifier = Modifier) {
    val e = obsidianAccent(ObsidianAccent.EMERALD)
    Row(
        modifier
            .shadow(10.dp, RoundedCornerShape(50), ambientColor = e, spotColor = e)
            .clip(RoundedCornerShape(50))
            .background(e.copy(alpha = 0.14f))
            .border(1.dp, e.copy(alpha = 0.40f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(e))
        Text(label, style = ObsidianType.caption.copy(fontWeight = FontWeight.W600), color = e, maxLines = 1)
    }
}

/** The micro status dot (6 dp) with a soft glow. */
@Composable
fun GlowDot(color: Color, modifier: Modifier = Modifier, size: Dp = 6.dp) {
    Box(modifier.size(size).shadow(size, CircleShape, ambientColor = color, spotColor = color).clip(CircleShape).background(color))
}

/** A semantic icon on the neutral #18181E glass tile. */
@Composable
fun SemanticTile(icon: ImageVector, accent: ObsidianAccent, modifier: Modifier = Modifier, size: Dp = 36.dp, iconSize: Dp = 18.dp, corner: Dp = 11.dp) {
    val c = OutlawTheme.colors
    val tint = obsidianAccent(accent)
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(if (c.isDark) ObsidianColors.tile else c.surfaceRaised)
            .border(1.dp, if (c.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f), RoundedCornerShape(corner))
            .background(Brush.radialGradient(listOf(tint.copy(alpha = 0.16f), Color.Transparent))),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(iconSize), tint = tint) }
}

/**
 * ChatGPT iOS glass (Guest 2026-10-24 14:25Z): the obsidian chrome (header buttons and pills) frosts what scrolls under
 * it through the screen's shared [com.jarves.mh.ui.glass.GlassBackdrop] — Haze blur on the B tier (RenderEffect, API 31+),
 * tinted with [fill]. No backdrop, or a tier that reads none (C look, reduced transparency) = no-op: the fill draws.
 */
@Composable
fun glassFrosts(): Boolean {
    // beta2.1: a lens failure on this phone means the look (Allégé) for the chrome too ([com.jarves.mh.ui.glass.GlassLens.failed]).
    val tier = com.jarves.mh.ui.glass.LocalGlass.current.lensSafe().tier
    return com.jarves.mh.ui.glass.LocalGlassBackdrop.current != null &&
        tier != com.jarves.mh.ui.theme.GlassTier.C_LOOK && tier != com.jarves.mh.ui.theme.GlassTier.TEINTE_SOLID
}

/**
 * OUTLAW 0.2.2 (Hark: « le fond et les barres en verre dépoli ») — a FROSTED BAR across the screen's width: what scrolls
 * under it is blurred ([FROSTED_BAR_BLUR]) and veiled by the page colour at [FROSTED_BAR_TINT] — enough that no line of
 * text can be read through it — with one [hairline] in [edge] along its bottom ([top] = true) or top. Where the phone
 * reads no blur (look tier, reduced transparency, no backdrop) the bar is the page colour, opaque, with the same hairline.
 */
@Composable
fun Modifier.frostedBar(backdrop: com.jarves.mh.ui.glass.GlassBackdrop?, bg: Color, edge: Color, hairline: Dp, top: Boolean = true): Modifier {
    val tier = com.jarves.mh.ui.glass.LocalGlass.current.lensSafe().tier
    val frosts = backdrop != null && tier != com.jarves.mh.ui.theme.GlassTier.C_LOOK && tier != com.jarves.mh.ui.theme.GlassTier.TEINTE_SOLID
    val glass = if (frosts) Modifier.hazeEffect(
        state = backdrop!!.haze,
        style = dev.chrisbanes.haze.HazeStyle(
            backgroundColor = bg,
            tint = dev.chrisbanes.haze.HazeTint(bg.copy(alpha = FROSTED_BAR_TINT)),
            blurRadius = FROSTED_BAR_BLUR,
            noiseFactor = 0f,
        ),
    ) else Modifier.background(bg)
    return this.then(glass).drawWithContent {
        drawContent()
        if (edge.alpha > 0f) {
            val px = hairline.toPx().coerceAtLeast(1f)
            drawRect(edge, topLeft = Offset(0f, if (top) size.height - px else 0f), size = Size(size.width, px))
        }
    }
}

/** The page colour's share over a frosted bar's blur (0.2.2): text under the bar never reads through. */
const val FROSTED_BAR_TINT = 0.80f
val FROSTED_BAR_BLUR: Dp = 28.dp

/** 2.0: the tint ceiling and blur floor of [glassBackdrop] on the Haze (B) tier. */
const val HAZE_TINT_ALPHA = 0.62f
val HAZE_MIN_BLUR: Dp = 24.dp

@Composable
fun Modifier.glassBackdrop(fill: Color, blur: Dp = 22.dp, shape: Shape = RoundedCornerShape(50)): Modifier {
    val backdrop = com.jarves.mh.ui.glass.LocalGlassBackdrop.current
    if (backdrop == null || !glassFrosts()) return this
    val glass = com.jarves.mh.ui.glass.LocalGlass.current
    // beta2 « Complet » (tier A, API 33+): refraction + chromatic edge through Backdrop; the lens layer exists only on A.
    if (glass.tier == com.jarves.mh.ui.theme.GlassTier.A_LENS && !glass.lensFrozen && backdrop.lens != null) {
        com.jarves.mh.ui.glass.glassLensChrome(this, backdrop, shape, fill, blur.value)?.let { return it }
    }
    val page = OutlawTheme.colors.background
    return this.then(
        Modifier.hazeEffect(
            state = backdrop.haze,
            // 2.0 / beta leftover (root steer 2026-10-24 19:55Z « haze 24 dp tint .62 »): over a REAL blur the tint is capped
            // at .62 so the pill reads as glass, not as a grey disc; the blur carries legibility (the fill stays the look tier).
            style = dev.chrisbanes.haze.HazeStyle(
                backgroundColor = page,
                tint = dev.chrisbanes.haze.HazeTint(fill.copy(alpha = minOf(fill.alpha, HAZE_TINT_ALPHA))),
                blurRadius = maxOf(blur, HAZE_MIN_BLUR),
                noiseFactor = 0f,
            ),
        ),
    )
}

/** Design loop r5: true inside a room's channel row (GroupSpeaker): the agent's words have no bubble. */
val LocalRoomRow = androidx.compose.runtime.staticCompositionLocalOf { false }
