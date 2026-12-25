package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.ApprovalRequest
import com.jarves.mh.tools.McpListState
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpStatus
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.tools.ApprovalCard
import com.jarves.mh.ui.tools.McpServersScreen
import com.jarves.mh.ui.tools.ProjectTrustPanel
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * I5 (0.4.0-rc2): lane L's FL4 states wired in the UI — the approval card without "Toujours autoriser"
 * when the broker won't remember the line (request.canAlwaysAllow = false), NETWORK approvals (the URL,
 * its site first), the MCP mobile-data warning for npx/uvx servers, and "Faire confiance à ce projet ?".
 * Review only, no goldens.
 */
abstract class I5Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private val now = 1_760_000_000_000L
    private fun n(name: String) = "${prefix}_i5_$name"
    private fun tr(fr: String, en: String, ar: String) = when {
        prefix.startsWith("ar") -> ar
        prefix.startsWith("en") -> en
        else -> fr
    }

    @Composable private fun Cards(content: @Composable () -> Unit) {
        Column(
            Modifier.fillMaxSize().background(OutlawTheme.colors.background).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }

    @Test fun approvalNoAlways() = shot(n("approval_no_always"), dark) {
        Cards {
            // Lane L refuses to remember a redirection; FD4's classifier alone would have offered it.
            ApprovalCard(
                ApprovalRequest("b1", "run_command", ApprovalKind.COMMAND, "", "npm test > test-results.txt", createdAt = now - 12_000, canAlwaysAllow = false),
                onDecision = {}, now = now,
            )
            ApprovalCard(ApprovalRequest("b2", "run_command", ApprovalKind.COMMAND, "", "npm run lint", createdAt = now - 3_000), onDecision = {}, now = now)
        }
    }

    @Test fun approvalNetwork() = shot(n("approval_network"), dark) {
        Cards {
            ApprovalCard(
                ApprovalRequest("c1", "read_url_content", ApprovalKind.NETWORK, "", "https://docs.wave.com/business/checkout#webhooks", createdAt = now - 8_000),
                onDecision = {}, now = now,
            )
            ApprovalCard(
                ApprovalRequest(
                    "c2", "search_web", ApprovalKind.NETWORK,
                    tr("Cherche la limite de débit de l'API GitHub", "Looks up the GitHub API rate limit", "يبحث عن حد معدل واجهة GitHub"),
                    "https://api.github.com/repos/awa-kone/boutique-abidjan/issues?state=open&per_page=50",
                    createdAt = now - 95_000,
                ),
                onDecision = {}, now = now,
            )
        }
    }

    @Test fun mcpMayDownload() = shot(n("mcp_may_download"), dark) {
        val servers = listOf(
            McpServer("fichiers", "fichiers", McpTransport.STDIO, command = "npx", args = listOf("-y", "@modelcontextprotocol/server-filesystem", "/root/projets"), status = McpStatus.UNKNOWN),
            McpServer("recherche", "recherche", McpTransport.STDIO, command = "uvx", args = listOf("mcp-server-fetch"), status = McpStatus.UNKNOWN),
            McpServer("github", "github", McpTransport.HTTP, url = "https://api.githubcopilot.com/mcp/", status = McpStatus.CONNECTED, toolCount = 12),
            McpServer("docs-boutique", "docs-boutique", McpTransport.STDIO, command = "node", args = listOf("tools/docs-mcp.js"), scope = McpScope.PROJECT, status = McpStatus.CONNECTED, toolCount = 3),
        )
        McpServersScreen(McpListState(servers = servers), onBack = {}, onAdd = {}, onOpen = {}, onToggle = { _, _ -> }, onTest = {}, onRetry = {})
    }

    @Test fun projectTrust() = shot(n("project_trust"), dark) {
        Box(Modifier.fillMaxSize().background(OutlawTheme.colors.background)) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
                ProjectTrustPanel(
                    commands = listOf(
                        "SessionStart: ./scripts/annonce.sh",
                        "PostToolUse: npx prettier --write . && npm run lint",
                        "Stop: curl -fsS https://hooks.boutique-abidjan.ci/fin",
                    ),
                    onTrust = {}, onDismiss = {},
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
        }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class I5ShotsFrLight : I5Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class I5ShotsFrDark : I5Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class I5ShotsEnLight : I5Shots("en_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class I5ShotsEnDark : I5Shots("en_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class I5ShotsFrLightLargeFont : I5Shots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class I5ShotsFrDarkLargeFont : I5Shots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class I5ShotsArLight : I5Shots("ar_light", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class I5ShotsArDark : I5Shots("ar_dark", true)
