package com.jarves.mh.ui.tools

import com.jarves.mh.outlaw.tool.builtin.BuiltinMcp
import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import com.jarves.mh.outlaw.tool.builtin.SearchProvider
import com.jarves.mh.outlaw.tool.mcp.oauth.OAuthStore
import com.jarves.mh.tools.McpListState
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpStatus
import com.jarves.mh.tools.McpTestResult
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.ui.ScreenshotBase
import org.junit.Test
import org.robolectric.annotation.Config

/** MCPX-B goldens: the « En ligne » catalog with Higgsfield (OAuth) and Blender (PC), the OAuth sheet and the Blender sheet. */
internal object McpxbFixtures {
    fun ui(higgsfield: McpOAuthUi, blender: BlenderUi) = BuiltinMcpUi(
        builtins = BuiltinMcp.ids.map { it to (it != "sqlite") },
        remotes = listOf(
            RemoteMcpUi(RemotePresets.GITHUB.id, RemotePresets.GITHUB.url, on = true, takesKey = true, keyRequired = true, keySet = true),
            RemoteMcpUi(RemotePresets.CONTEXT7.id, RemotePresets.CONTEXT7.url, on = false, takesKey = true, keyRequired = false, keySet = false),
            RemoteMcpUi(RemotePresets.DEEPWIKI.id, RemotePresets.DEEPWIKI.url, on = false, takesKey = false, keyRequired = false, keySet = false),
            RemoteMcpUi(RemotePresets.HIGGSFIELD.id, RemotePresets.HIGGSFIELD.url, on = higgsfield.status == OAuthStore.Status.CONNECTED, takesKey = false, keyRequired = false, keySet = false, oauth = higgsfield),
        ),
        search = SearchProvider.BRAVE,
        searchKeySet = true,
        githubReadOnly = true,
        blender = blender,
    )
    val connected = McpOAuthUi(OAuthStore.Status.CONNECTED, email = "ava@exemple.fr")
    val disconnected = McpOAuthUi(OAuthStore.Status.DISCONNECTED)
    val blenderOn = BlenderUi(on = true, host = "192.168.1.20")
    val servers = listOf(
        McpServer("supabase", "supabase", McpTransport.STDIO, command = "npx", args = listOf("-y", "@supabase/mcp-server"), status = McpStatus.CONNECTED, toolCount = 5),
    )
    val blenderTools = McpTestResult.Ok(List(22) { "tool_$it" }, 140)
}

abstract class McpxbShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun list(ui: BuiltinMcpUi) = @androidx.compose.runtime.Composable {
        McpServersScreen(McpListState(servers = McpxbFixtures.servers), onBack = {}, onAdd = {}, onOpen = {}, onToggle = { _, _ -> }, onTest = {}, onRetry = {}, builtins = ui)
    }

    @Test fun oauthSheet() = shot("${prefix}_mcpxb_oauth_sheet", dark) {
        McpOAuthSheetLayer("Higgsfield", RemotePresets.HIGGSFIELD.url, McpxbFixtures.disconnected, onDismiss = {}, onConnect = {}, onDisconnect = {}, animate = false,
            behind = list(McpxbFixtures.ui(McpxbFixtures.disconnected, BlenderUi(on = false, host = null))))
    }

    @Test fun oauthConnected() = shot("${prefix}_mcpxb_oauth_connected", dark) {
        McpOAuthSheetLayer("Higgsfield", RemotePresets.HIGGSFIELD.url, McpxbFixtures.connected, onDismiss = {}, onConnect = {}, onDisconnect = {}, animate = false,
            behind = list(McpxbFixtures.ui(McpxbFixtures.connected, McpxbFixtures.blenderOn)))
    }
}

/** Tall viewport: the whole catalog (« Intégrés », « En ligne » incl. Higgsfield + Blender, « Mes serveurs ») and the whole Blender sheet. */
abstract class McpxbTallShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    @Test fun catalog() = shot("${prefix}_mcpxb_catalog", dark) {
        McpServersScreen(McpListState(servers = McpxbFixtures.servers), onBack = {}, onAdd = {}, onOpen = {}, onToggle = { _, _ -> }, onTest = {}, onRetry = {},
            builtins = McpxbFixtures.ui(McpxbFixtures.connected, McpxbFixtures.blenderOn))
    }

    @Test fun blenderSheet() = shot("${prefix}_mcpxb_blender_sheet", dark) {
        BlenderLanSheetLayer(McpxbFixtures.blenderOn, onDismiss = {}, onSave = { _, _ -> }, onTest = { _, _, _ -> }, animate = false, testResult = McpxbFixtures.blenderTools,
            behind = { McpServersScreen(McpListState(servers = McpxbFixtures.servers), onBack = {}, onAdd = {}, onOpen = {}, onToggle = { _, _ -> }, onTest = {}, onRetry = {},
                builtins = McpxbFixtures.ui(McpxbFixtures.connected, McpxbFixtures.blenderOn)) })
    }
}

/** font 1.5 (fr light): both sheets keep their text whole. */
abstract class McpxbFontShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    @Test fun blender() = shot("${prefix}_mcpxb_font150_blender", dark) {
        BlenderLanSheetLayer(McpxbFixtures.blenderOn, onDismiss = {}, onSave = { _, _ -> }, onTest = { _, _, _ -> }, animate = false, testResult = McpxbFixtures.blenderTools)
    }

    @Test fun oauth() = shot("${prefix}_mcpxb_font150_oauth", dark) {
        McpOAuthSheetLayer("Higgsfield", RemotePresets.HIGGSFIELD.url, McpxbFixtures.connected, onDismiss = {}, onConnect = {}, onDisconnect = {}, animate = false)
    }
}

@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-xhdpi")
class McpxbShotsFrLight : McpxbShots("fr_light", false)

@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class McpxbShotsFrDark : McpxbShots("fr_dark", true)

@Config(sdk = [33], qualifiers = "fr-w360dp-h1800dp-xhdpi")
class McpxbTallShotsFrLight : McpxbTallShots("fr_light", false)

@Config(sdk = [33], qualifiers = "fr-w360dp-h1800dp-night-xhdpi")
class McpxbTallShotsFrDark : McpxbTallShots("fr_dark", true)

@Config(sdk = [33], qualifiers = "fr-w360dp-h1800dp-xhdpi", fontScale = 1.5f)
class McpxbFontShotsFrLight : McpxbFontShots("fr_light", false)
