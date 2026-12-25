package com.jarves.mh.ui.engines

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme

/** How a mark sits in its tile (LOGOS-1, DECISIONS LOGOS-b). */
enum class LogoTreatment {
    /** The official mark is itself a square icon (its own background): it fills the tile. */
    OWN_TILE,
    /** A coloured mark, unmodified, on a neutral tile (white in light, raised grey in dark). */
    ON_TILE,
    /** A single-colour mark (black in the brand kit): tinted to the text colour, so it stays legible in dark. */
    MONO,
    /** No official mark exists or is reachable: the letter badge (explicit, recorded decision). */
    LETTER,
}

/**
 * LOGOS-1: the real official mark of every engine and provider the app lists. Each mark was fetched from the
 * product's own repo or brand kit and converted unmodified (SVG -> VectorDrawable, or a PNG render where the mark uses
 * gradients/masks a VectorDrawable cannot express); source, licence and date per mark are in
 * assets/licenses/THIRD_PARTY_NOTICES.txt (section « Logos ») and DECISIONS LOGOS-*. Trademarks belong to their
 * owners and only identify the product. [noticeKey] is the « Logo: » line that section must carry.
 */
enum class BrandLogo(
    val product: String,
    @DrawableRes val light: Int?,
    @DrawableRes val dark: Int?,
    val treatment: LogoTreatment,
    /** The mark's share of the tile side (optical size; marks with their own tile fill it). */
    val scale: Float,
    val noticeKey: String,
    /**
     * ENGM6-d (DR-ENGM2 SHOULD-2): an [LogoTreatment.OWN_TILE] mark whose own tile is black vanishes into the dark
     * grouped row (only its glyph shows). Such a mark gets the iOS app-icon hairline in dark mode: 0.5 dp in the
     * theme's [com.jarves.mh.ui.theme.OutlawColors.borderStrong] token. Marks with a light or coloured tile keep none.
     */
    val darkTileEdge: Boolean = false,
) {
    OUTLAW("Outlaw", R.drawable.logo_outlaw, R.drawable.logo_outlaw, LogoTreatment.OWN_TILE, 1f, "Outlaw"),
    ANTIGRAVITY("Antigravity", R.drawable.logo_antigravity_light, R.drawable.logo_antigravity_dark, LogoTreatment.ON_TILE, 0.9f, "Google Antigravity"),
    CLAUDE("Claude", R.drawable.logo_claude, R.drawable.logo_claude, LogoTreatment.ON_TILE, 0.66f, "Claude"),
    DEEPSEEK("DeepSeek", R.drawable.logo_deepseek, R.drawable.logo_deepseek, LogoTreatment.ON_TILE, 0.74f, "DeepSeek"),
    OPENCODE("OpenCode", R.drawable.logo_opencode_light, R.drawable.logo_opencode_dark, LogoTreatment.OWN_TILE, 1f, "OpenCode"),
    CURSOR("Cursor", R.drawable.logo_cursor, R.drawable.logo_cursor, LogoTreatment.OWN_TILE, 1f, "Cursor"),
    COPILOT("GitHub Copilot", R.drawable.logo_copilot, R.drawable.logo_copilot, LogoTreatment.MONO, 0.64f, "GitHub Copilot"),
    /** v2e: Hermes Agent's own app icon (its white plate is its tile). */
    HERMES_AGENT("Hermes Agent", R.drawable.logo_hermes_agent, R.drawable.logo_hermes_agent, LogoTreatment.OWN_TILE, 1f, "Hermes Agent"),
    /** v2e: OpenClaw's lobster mascot mark. */
    OPENCLAW("OpenClaw", R.drawable.logo_openclaw, R.drawable.logo_openclaw, LogoTreatment.ON_TILE, 0.8f, "OpenClaw"),
    GEMINI("Gemini", R.drawable.logo_gemini, R.drawable.logo_gemini, LogoTreatment.ON_TILE, 0.66f, "Gemini"),
    OPENAI("OpenAI", R.drawable.logo_openai, R.drawable.logo_openai, LogoTreatment.MONO, 0.64f, "OpenAI"),
    OPENROUTER("OpenRouter", R.drawable.logo_openrouter_light, R.drawable.logo_openrouter_dark, LogoTreatment.ON_TILE, 0.68f, "OpenRouter"),
    /** IH16: the Meta key provider (Muse Spark, from mcpx) gets Meta's official mark like every other provider (DECISION IH16-2). */
    META("Meta", R.drawable.logo_meta, R.drawable.logo_meta, LogoTreatment.ON_TILE, 0.74f, "Meta"),
    /** ENG-M5 (DR-ENGM MUST-2): the experimental MausBot engine row, the official OpenMausBot app icon (DECISION ENGM5-b). */
    MAUSBOT("MausBot", R.drawable.logo_mausbot, R.drawable.logo_mausbot, LogoTreatment.OWN_TILE, 1f, "MausBot", darkTileEdge = true),
    /** ENG-M5 (DR-ENGM MUST-2): the « Ouvrir OpenBot » link row, OpenBot's own site icon (DECISION ENGM5-b). */
    OPENBOT("OpenBot", R.drawable.logo_openbot, R.drawable.logo_openbot, LogoTreatment.OWN_TILE, 1f, "OpenBot"),
    /** 2.0.0-beta2 (Guest 2026-10-25 « vrais logo »): the drawer's Linux tile is the Ubuntu the app runs in PRoot. */
    UBUNTU("Ubuntu", R.drawable.logo_ubuntu, R.drawable.logo_ubuntu, LogoTreatment.OWN_TILE, 1f, "Ubuntu"),
    /** « OpenAI-compatible » is a protocol, not a brand: no mark to show (DECISION LOGOS-c). */
    OPENAI_COMPATIBLE("OpenAI-compatible", null, null, LogoTreatment.LETTER, 1f, "OpenAI-compatible"),
    ;

    companion object {
        /** The marks shown as a letter badge on purpose; a new entry here needs a DECISIONS line. */
        val LETTER_BADGE_DECISIONS: Set<BrandLogo> = setOf(OPENAI_COMPATIBLE)
    }
}

/** Every engine has its decision here: a new [EngineId] does not compile until it is mapped. */
fun EngineId.logo(): BrandLogo = when (this) {
    EngineId.OUTLAW -> BrandLogo.OUTLAW
    EngineId.ANTIGRAVITY -> BrandLogo.ANTIGRAVITY
    EngineId.CLAUDE_CODE -> BrandLogo.CLAUDE
    EngineId.DEEPSEEK -> BrandLogo.DEEPSEEK
    EngineId.OPENCODE -> BrandLogo.OPENCODE
    EngineId.CURSOR -> BrandLogo.CURSOR
    EngineId.COPILOT -> BrandLogo.COPILOT
    EngineId.HERMES -> BrandLogo.HERMES_AGENT
    EngineId.OPENCLAW -> BrandLogo.OPENCLAW
    EngineId.GEMINI_CLI -> BrandLogo.GEMINI
    // 0.2.1: Codex is OpenAI's agent: OpenAI's own mark.
    EngineId.CODEX -> BrandLogo.OPENAI
}

/** Every key provider has its decision here (Anthropic keys serve Claude: the Claude mark, DECISION LOGOS-d). */
fun ProviderId.logo(): BrandLogo = when (this) {
    ProviderId.GEMINI -> BrandLogo.GEMINI
    ProviderId.DEEPSEEK -> BrandLogo.DEEPSEEK
    ProviderId.OPENAI_COMPATIBLE -> BrandLogo.OPENAI_COMPATIBLE
    ProviderId.ANTHROPIC -> BrandLogo.CLAUDE
    ProviderId.OPENAI -> BrandLogo.OPENAI
    ProviderId.OPENROUTER -> BrandLogo.OPENROUTER
    ProviderId.META -> BrandLogo.META
}

/**
 * The [logo] in a [size] tile (continuous corners, 24 % radius). [letterFill] colours the letter badge of a
 * [LogoTreatment.LETTER] mark.
 * LOGOS2-b: the tile is decorative by default (every row already names the product next to it, so TalkBack would read
 * the name twice); pass [contentDescription] only where the tile stands alone.
 * LOGOS2-c: the badge letter is sized from the tile (0.5 x size, font scale neutralised) so it never clips at font150;
 * marks in small tiles (< 22 dp, the key chips) get at least 0.8 of the tile so they don't read as a speck.
 */
@Composable
fun BrandTile(
    logo: BrandLogo,
    size: Dp,
    modifier: Modifier = Modifier,
    letterFill: Color? = null,
    contentDescription: String? = null,
) {
    val c = OutlawTheme.colors
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val shape = ContinuousCornerShape(size * 0.24f)
    val res = if (dark) logo.dark else logo.light
    val named = if (contentDescription != null) modifier.semantics { this.contentDescription = contentDescription } else modifier
    if (res == null || logo.treatment == LogoTreatment.LETTER) {
        val fill = letterFill ?: c.surfaceOverlay
        Box(named.size(size).background(fill, shape), contentAlignment = Alignment.Center) {
            val letterSize = with(LocalDensity.current) { (size * 0.5f).toSp() }
            Text(
                logo.product.take(1),
                color = inkOn(fill),
                style = IosType.headline.copy(fontSize = letterSize, lineHeight = letterSize),
                maxLines = 1,
            )
        }
        return
    }
    val tile = when (logo.treatment) {
        LogoTreatment.OWN_TILE -> named.size(size).clip(shape)
            .let { if (dark && logo.darkTileEdge) it.border(0.5.dp, c.borderStrong, shape) else it }
        else -> named.size(size).clip(shape)
            .background(if (dark) Color(0xFF2C2C2E) else Color.White)
            .border(0.5.dp, if (dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.10f), shape)
    }
    Box(tile, contentAlignment = Alignment.Center) {
        Image(
            painterResource(res),
            contentDescription = null,
            modifier = Modifier.size(size * (if (size < 22.dp) maxOf(logo.scale, 0.8f) else logo.scale)),
            contentScale = ContentScale.Fit,
            colorFilter = if (logo.treatment == LogoTreatment.MONO) ColorFilter.tint(c.textPrimary) else null,
        )
    }
}
