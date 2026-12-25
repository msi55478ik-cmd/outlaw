package com.jarves.mh.ui.obsidian

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.tools.ApprovalRisk

/** The risk badge on the approval banner (pure, ObsidianApprovalTest). */
enum class ApprovalRiskLevel {
    LOW, MEDIUM, HIGH;

    companion object {
        /**
         * HIGH = what « Toujours autoriser » is withheld for (recursive delete, force push, curl | sh, root, chained
         * commands, file deletes); MEDIUM = any other command or file edit; LOW = network reads.
         *
         * F5 (AUDIT A P1 #14): another tool ([ApprovalKind.OTHER]: MCP tools, sub-agents…) is LOW only when its server
         * marked it read-only ([com.jarves.mh.hooks.McpReadOnlyRegistry]). One that sends, posts, pays or deletes is HIGH
         * (it leaves the phone and cannot be taken back); any other is MEDIUM — never « Risque faible » for an email sent
         * or a page written.
         */
        fun of(kind: ApprovalKind, commandOrPath: String, tool: String = ""): ApprovalRiskLevel = when {
            // Outlaw 0.1.1 final: « never remembered » (network, edit, push) is about memory, not danger — no risk bump.
            ApprovalRisk.alwaysAllowBlockedReason(kind, commandOrPath).let { it != null && it != ApprovalRisk.Reason.NEVER_REMEMBERED && it != ApprovalRisk.Reason.PUSH } -> HIGH
            kind == ApprovalKind.COMMAND || kind == ApprovalKind.FILE_EDIT -> MEDIUM
            kind == ApprovalKind.OTHER -> otherTool(tool)
            // CRITIC_F5 S2: an MCP tool whose name holds web/http/url/fetch is typed NETWORK, but it may post or send:
            // it goes through the same read-only registry and outward verbs as any other MCP tool.
            tool.startsWith("mcp__", ignoreCase = true) -> otherTool(tool)
            else -> LOW
        }

        private val OUTWARD = Regex("(^|[^a-z])(send|reply|forward|post|publish|tweet|invite|share|pay|charge|refund|transfer|purchase|order|book|delete|remove|trash|destroy|drop|archive)($|[^a-z])", RegexOption.IGNORE_CASE)

        /** The tool's own name (after an `mcp__server__` prefix), split on _ - . and camel case. */
        private fun otherTool(tool: String): ApprovalRiskLevel {
            if (tool.isNotBlank() && com.jarves.mh.hooks.McpReadOnlyRegistry.isReadOnly(tool)) return LOW
            val name = tool.substringAfterLast("__").replace(Regex("([a-z])([A-Z])"), "$1_$2")
            return if (OUTWARD.containsMatchIn(name)) HIGH else MEDIUM
        }
    }
}

@Composable
fun RiskBadge(level: ApprovalRiskLevel, modifier: Modifier = Modifier) {
    val color = when (level) {
        ApprovalRiskLevel.HIGH -> obsidianAccent(ObsidianAccent.CORAL)
        ApprovalRiskLevel.MEDIUM -> obsidianAccent(ObsidianAccent.GOLD)
        ApprovalRiskLevel.LOW -> obsidianAccent(ObsidianAccent.EMERALD)
    }
    val label = stringResource(
        when (level) {
            ApprovalRiskLevel.HIGH -> R.string.obs_risk_high
            ApprovalRiskLevel.MEDIUM -> R.string.obs_risk_medium
            ApprovalRiskLevel.LOW -> R.string.obs_risk_low
        },
    )
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.13f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) { Text(label, style = ObsidianType.caption.copy(fontWeight = FontWeight.W600), color = riskTextColor(color, OutlawTheme.colors.textPrimary), maxLines = 1) }
}

/**
 * F5 (AUDIT A P2 #66): the badge's words are its accent moved a quarter toward the theme's text colour, so 12 sp text keeps
 * at least 4.8:1 on its 13 % tint (coral dark was 4.1:1, amber light 4.0:1).
 */
internal fun riskTextColor(accent: androidx.compose.ui.graphics.Color, textPrimary: androidx.compose.ui.graphics.Color): androidx.compose.ui.graphics.Color =
    androidx.compose.ui.graphics.lerp(accent, textPrimary, RISK_TEXT_TOWARD_TEXT)

internal const val RISK_TEXT_TOWARD_TEXT = 0.25f


/** Amber Liquid Glass: elevated glass fill, a gold glow in the top-left corner, a gold-tinted specular rim. */
@Composable
fun ApprovalGlass(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val c = OutlawTheme.colors
    val gold = obsidianAccent(ObsidianAccent.GOLD)
    val shape = SquircleShape(26.dp) // the composer's own shape: the card IS the composer, morphed (AUDIT v3 §1.2)
    Box(
        modifier
            .testTag(APPROVAL_BANNER_TAG)
            .obsidianGlass(
                shape = shape,
                fill = if (c.isDark) Color(0xF01A1A20) else Color(0xFAFFFFFF),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    Brush.linearGradient(listOf(gold.copy(alpha = 0.55f), gold.copy(alpha = 0.18f), Color.White.copy(alpha = if (c.isDark) 0.05f else 0f))),
                ),
                shadow = 12.dp,
                tint = Brush.radialGradient(listOf(gold.copy(alpha = if (c.isDark) 0.14f else 0.08f), Color.Transparent), radius = 520f, center = androidx.compose.ui.geometry.Offset(0f, 0f)),
            ),
        content = content,
    )
}

/** A frosted secondary action at button height (48 dp target): « Refuser », « Rejeter ». */
@Composable
fun GlassActionPill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = OutlawTheme.colors
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (c.isDark) ObsidianColors.secondaryBg else Color.Black.copy(alpha = 0.06f))
            .border(1.dp, if (c.isDark) ObsidianColors.secondaryBorder else Color.Black.copy(alpha = 0.12f), shape)
            .obsidianPress(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = ObsidianType.pill.copy(fontSize = ObsidianType.row.fontSize), color = if (enabled) c.textPrimary else c.textTertiary, maxLines = 1)
    }
}

const val APPROVAL_BANNER_TAG = "obsidian-approval-banner"
