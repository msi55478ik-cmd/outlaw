package com.jarves.mh.ui.connect

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.connect.ConnectorId
import com.jarves.mh.outlaw.connect.MailPreset
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.engines.BrandLogo
import com.jarves.mh.ui.engines.BrandTile
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * 2.0.0-beta2 Connecteurs: the real brand marks, used nominatively (Simple Icons CC0 paths, white on the brand colour,
 * credited in THIRD_PARTY_NOTICES). The engine marks already in the app ([BrandLogo]) are reused for OpenRouter /
 * Gemini / OpenAI-compatible. A brand with no CC0 mark (Slack and Outlook were withdrawn from Simple Icons; Groq and
 * Composio have none) gets a neutral glyph tile — never a drawn imitation of their logo.
 */
private sealed interface Mark {
    data class Si(@DrawableRes val res: Int, val tile: Color) : Mark
    data class Engine(val logo: BrandLogo) : Mark
    data class Glyph(val icon: ImageVector, val tile: Color) : Mark
}

private fun markOf(id: ConnectorId, preset: MailPreset? = null): Mark = when (id) {
    ConnectorId.MAIL -> when (preset) {
        MailPreset.GMAIL -> Mark.Si(R.drawable.logo_si_gmail, Color(0xFFEA4335))
        else -> Mark.Glyph(Icons.Outlined.Mail, Color(0xFF8E8E93))
    }
    ConnectorId.GOOGLE_CALENDAR -> Mark.Si(R.drawable.logo_si_googlecalendar, Color(0xFF4285F4))
    ConnectorId.NOTION -> Mark.Si(R.drawable.logo_si_notion, Color(0xFF000000))
    ConnectorId.GITHUB -> Mark.Si(R.drawable.logo_si_github, Color(0xFF181717))
    ConnectorId.MCP_SERVER -> Mark.Si(R.drawable.logo_si_modelcontextprotocol, Color(0xFF000000))
    ConnectorId.COMPOSIO -> Mark.Glyph(Icons.Outlined.Hub, Color(0xFF3A3A3C))
    ConnectorId.SLACK -> Mark.Glyph(Icons.Outlined.Forum, Color(0xFF4A154B))
    ConnectorId.TELEGRAM -> Mark.Si(R.drawable.logo_si_telegram, Color(0xFF26A5E4))
    ConnectorId.DISCORD -> Mark.Si(R.drawable.logo_si_discord, Color(0xFF5865F2))
    ConnectorId.OPENROUTER -> Mark.Engine(BrandLogo.OPENROUTER)
    ConnectorId.GEMINI -> Mark.Engine(BrandLogo.GEMINI)
    ConnectorId.GROQ -> Mark.Glyph(Icons.Outlined.Bolt, Color(0xFFF55036))
    ConnectorId.OPENAI_COMPATIBLE -> Mark.Engine(BrandLogo.OPENAI_COMPATIBLE)
    ConnectorId.GOOGLE_DRIVE -> Mark.Si(R.drawable.logo_si_googledrive, Color(0xFF4285F4))
    ConnectorId.DROPBOX -> Mark.Si(R.drawable.logo_si_dropbox, Color(0xFF0061FF))
}

/** The connector's tile at [size] (29 dp in rows, 56 dp on its page). */
@Composable
fun ConnectorTile(id: ConnectorId, size: Dp = 29.dp, preset: MailPreset? = null, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val shape = ContinuousCornerShape(size * 0.24f)
    when (val m = markOf(id, preset)) {
        is Mark.Engine -> BrandTile(m.logo, size)
        is Mark.Si -> {
            val edge = c.isDark && m.tile.red + m.tile.green + m.tile.blue < 0.3f
            Box(
                modifier.size(size).background(m.tile, shape).let { if (edge) it.border(0.5.dp, c.borderStrong, shape) else it },
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(m.res), contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.6f)) }
        }
        is Mark.Glyph -> Box(
            modifier.size(size).background(m.tile, shape).let { if (c.isDark && m.tile.red + m.tile.green + m.tile.blue < 0.7f) it.border(0.5.dp, c.borderStrong, shape) else it },
            contentAlignment = Alignment.Center,
        ) { Icon(m.icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.6f)) }
    }
}
