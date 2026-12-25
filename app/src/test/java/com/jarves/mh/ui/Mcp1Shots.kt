package com.jarves.mh.ui

import com.jarves.mh.outlaw.tool.builtin.BuiltinMcp
import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import com.jarves.mh.outlaw.tool.builtin.SearchProvider
import com.jarves.mh.tools.McpListState
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpStatus
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.ui.tools.BuiltinMcpUi
import com.jarves.mh.ui.tools.Mcp1KeySheetLayer
import com.jarves.mh.ui.tools.McpServersScreen
import com.jarves.mh.ui.tools.RemoteMcpUi
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import org.junit.Test
import org.robolectric.annotation.Config

/** MCP1 « MCP préinstallés »: the global MCP list with « Intégrés » and « En ligne » above the person's servers. */
abstract class Mcp1Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private val ui = BuiltinMcpUi(
        builtins = BuiltinMcp.ids.map { it to (it != "sqlite") },
        remotes = listOf(
            RemoteMcpUi(RemotePresets.GITHUB.id, RemotePresets.GITHUB.url, on = true, takesKey = true, keyRequired = true, keySet = true),
            RemoteMcpUi(RemotePresets.CONTEXT7.id, RemotePresets.CONTEXT7.url, on = false, takesKey = true, keyRequired = false, keySet = false),
            RemoteMcpUi(RemotePresets.DEEPWIKI.id, RemotePresets.DEEPWIKI.url, on = false, takesKey = false, keyRequired = false, keySet = false),
        ),
        search = SearchProvider.BRAVE,
        searchKeySet = false,
        githubReadOnly = true,
    )
    private val servers = listOf(
        McpServer("supabase", "supabase", McpTransport.STDIO, command = "npx", args = listOf("-y", "@supabase/mcp-server"), status = McpStatus.CONNECTED, toolCount = 5),
    )

    @Test fun builtin() = shot("${prefix}_mcp1_builtin", dark) {
        McpServersScreen(McpListState(servers = servers), onBack = {}, onAdd = {}, onOpen = {}, onToggle = { _, _ -> }, onTest = {}, onRetry = {}, builtins = ui)
    }

    /** MCP1d (DR-MCP1 MUST 1b): the web-search sheet open over the list (engine group + key field + footnote), settled. */
    @Test fun sheet() = shot("${prefix}_mcp1_sheet", dark) {
        Mcp1KeySheetLayer(
            title = stringResource(R.string.mcp1_search), providers = true, initial = SearchProvider.BRAVE, keySet = false,
            onDismiss = {}, onSave = { _, _ -> }, onRemove = null, animate = false,
            behind = { McpServersScreen(McpListState(servers = servers), onBack = {}, onAdd = {}, onOpen = {}, onToggle = { _, _ -> }, onTest = {}, onRetry = {}, builtins = ui) },
        )
    }
    /** DSP-C2 (P14 ADD): the key sheet with a saved key — red « Supprimer la clé » shown. */
    @Test fun sheetSavedKey() = shot("${prefix}_mcp1_sheet_saved_key", dark) {
        Mcp1KeySheetLayer(
            title = stringResource(R.string.mcp1_search), providers = true, initial = SearchProvider.BRAVE, keySet = true,
            onDismiss = {}, onSave = { _, _ -> }, onRemove = {}, animate = false,
            behind = { McpServersScreen(McpListState(servers = servers), onBack = {}, onAdd = {}, onOpen = {}, onToggle = { _, _ -> }, onTest = {}, onRetry = {}, builtins = ui) },
        )
    }
}

/** MCP1d (DR-MCP1 MUST 1a): a tall viewport so « Intégrés », « En ligne » and « Mes serveurs » (with a Supabase row) are all in one golden. */
abstract class Mcp1TallShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private val ui = BuiltinMcpUi(
        builtins = BuiltinMcp.ids.map { it to (it != "sqlite") },
        remotes = listOf(
            RemoteMcpUi(RemotePresets.GITHUB.id, RemotePresets.GITHUB.url, on = true, takesKey = true, keyRequired = true, keySet = true),
            RemoteMcpUi(RemotePresets.CONTEXT7.id, RemotePresets.CONTEXT7.url, on = false, takesKey = true, keyRequired = false, keySet = false),
            RemoteMcpUi(RemotePresets.DEEPWIKI.id, RemotePresets.DEEPWIKI.url, on = false, takesKey = false, keyRequired = false, keySet = false),
        ),
        search = SearchProvider.BRAVE,
        searchKeySet = true,
        githubReadOnly = true,
    )
    private val servers = listOf(
        McpServer("supabase", "supabase", McpTransport.STDIO, command = "npx", args = listOf("-y", "@supabase/mcp-server"), status = McpStatus.CONNECTED, toolCount = 5),
        McpServer("linear", "linear", McpTransport.HTTP, url = "https://mcp.linear.app/sse", status = McpStatus.CONNECTED, toolCount = 12, enabled = false),
    )

    @Test fun all() = shot("${prefix}_mcp1_all", dark) {
        McpServersScreen(McpListState(servers = servers), onBack = {}, onAdd = {}, onOpen = {}, onToggle = { _, _ -> }, onTest = {}, onRetry = {}, builtins = ui)
    }
}

@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Mcp1ShotsFrLight : Mcp1Shots("fr_light", false)

@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class Mcp1ShotsFrDark : Mcp1Shots("fr_dark", true)

@Config(sdk = [33], qualifiers = "fr-w360dp-h1800dp-xhdpi")
class Mcp1TallShotsFrLight : Mcp1TallShots("fr_light", false)

@Config(sdk = [33], qualifiers = "fr-w360dp-h1800dp-night-xhdpi")
class Mcp1TallShotsFrDark : Mcp1TallShots("fr_dark", true)
