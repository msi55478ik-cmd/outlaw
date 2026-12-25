package com.jarves.mh.ui.connect

import com.jarves.mh.outlaw.connect.ConnectCatalog
import com.jarves.mh.outlaw.connect.ConnectorId
import com.jarves.mh.outlaw.connect.KeyDetector
import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import com.jarves.mh.outlaw.tool.builtin.SearchProvider
import com.jarves.mh.outlaw.tool.builtin.WebSearchKeys
import com.jarves.mh.tools.McpTestResult
import com.jarves.mh.tools.ToolError
import com.jarves.mh.tools.ToolErrorKind
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V22ConnecteursPageTest {
    private fun rows() = ConnectCatalog.items(
        ConnectCatalog.apiRows { false }, { it == ConnectorId.GITHUB }, { it.brand },
        listOf(
            ConnectCatalog.Remote("linear", "Linear", RemotePresets.AuthKind.OAUTH, ConnectCatalog.RemoteState.OFF),
            ConnectCatalog.Remote("github", "GitHub MCP", RemotePresets.AuthKind.KEY, ConnectCatalog.RemoteState.OFF, keyRequired = true),
            ConnectCatalog.Remote("higgsfield", "Higgsfield", RemotePresets.AuthKind.OAUTH, ConnectCatalog.RemoteState.ERROR, "offline"),
        ),
        listOf("Own" to false), setOf("Own"), listOf("My API"),
        listOf(ConnectCatalog.LocalApp("blender", "Blender", false), ConnectCatalog.LocalApp("godot", "Godot", true)),
    )

    @Test fun catalogHasOneUrlEntryAndNoUnusableRows() {
        val rows = rows()
        assertFalse(rows.any { it.key == ConnectorId.MCP_SERVER.name || it.key == "github" && it.kind == ConnectCatalog.Kind.REMOTE })
        assertFalse(rows.any { it.key in setOf("gdrive", "hubspot", "box", "figma", "slack") && it.kind == ConnectCatalog.Kind.REMOTE })
        assertTrue(rows.any { it.kind == ConnectCatalog.Kind.API && it.key == "GITHUB" }) // real token fallback
        assertEquals(setOf("blender", "godot"), rows.filter { it.kind == ConnectCatalog.Kind.LOCAL }.map { it.key }.toSet())
        assertEquals(1, rows.count { it.kind == ConnectCatalog.Kind.CUSTOM })
    }

    @Test fun chipsSearchAndStatusUseTheSameRows() {
        val rows = rows()
        assertTrue(ConnectCatalog.filter(rows, ConnectCatalog.Chip.Connected).any { it.key == "higgsfield" && it.error })
        assertFalse(ConnectCatalog.filter(rows, ConnectCatalog.Chip.Of(ConnectCatalog.Shelf.COMMERCE)).any())
        assertTrue(ConnectCatalog.shelves(rows).contains(ConnectCatalog.Shelf.CREATIVE))
        assertEquals(listOf("blender"), ConnectCatalog.searchItems("BLËN", rows).map { it.key })
        assertTrue(ConnectCatalog.searchItems("https://example.com/mcp", rows).isEmpty())
        assertEquals(1, ConnectCatalog.searchable(listOf(ConnectCatalog.Remote("github", "GitHub", RemotePresets.AuthKind.KEY, ConnectCatalog.RemoteState.CONNECTED, keyRequired = true))).size)
    }

    @Test fun ownServerIsErreurOnlyWhenItFailed_andTheBridgeNameIsReserved() {
        val rows = ConnectCatalog.items(emptyList(), { false }, { it.brand }, emptyList(), listOf("off" to false, "ok" to true, "bad" to false), setOf("bad"), emptyList(), emptyList())
            .associateBy { it.key }
        assertFalse(rows.getValue("off").error || rows.getValue("off").connected)
        assertTrue(rows.getValue("ok").connected && !rows.getValue("ok").error)
        assertTrue(rows.getValue("bad").error)
        listOf("outlaw", "Outlaw", "outlaw_x").forEach { assertTrue(it, com.jarves.mh.mcp.AgentToolSet.reservedName(it)) }
        listOf("outlaw-github", "echo", "outlawx").forEach { assertFalse(it, com.jarves.mh.mcp.AgentToolSet.reservedName(it)) }
    }

    @Test fun urlProbeRoutesWithoutPuttingSecretsInSearch() {
        assertEquals(AddedUrl.MCP_KEY, routeForProbe(McpTestResult.Ok(listOf("echo"), 10)))
        assertEquals(AddedUrl.MCP_KEY, routeForProbe(McpTestResult.Failed(ToolError(ToolErrorKind.AUTH_REQUIRED))))
        assertEquals(AddedUrl.API_KEY, routeForProbe(null))
    }

    @Test fun webSearchUsesCoffreThenLegacyThenFreeSearch() {
        assertEquals(SearchProvider.TAVILY to "vault-key", WebSearchKeys.resolve({ if (it == "api.tavily.com") "vault-key" else null }, { SearchProvider.BRAVE to "legacy-key" }))
        assertEquals(SearchProvider.BRAVE to "legacy-key", WebSearchKeys.resolve({ null }, { SearchProvider.BRAVE to "legacy-key" }))
        assertEquals(SearchProvider.DUCKDUCKGO to null, WebSearchKeys.resolve({ null }, { SearchProvider.BRAVE to null }))
        assertEquals("api.tavily.com", KeyDetector.find("tvly-12345678901234567890").single().kind.domain)
    }

    @Test fun backFromTheDrawerNamesTheChatNotReglages() {
        // v22-mcp R2: the drawer is the only entry (Guest 12:55) and back pops to the chat it slid over. The screens
        // themselves are checked by V22ConnecteursBackLabelComposeTest (R3, critic R2 S-6).
        assertEquals(ConnectorsEntry.BackTo.CHAT, ConnectorsEntry.backTo(openedDirect = true))
        assertEquals(ConnectorsEntry.BackTo.SETTINGS, ConnectorsEntry.backTo(openedDirect = false))
    }

    @Test fun oneEntryPlacementAndOneLinersAcrossLocales() {
        assertTrue(ConnectorsEntry.inSettings.xor(ConnectorsEntry.inDrawer))
        // Guest 12:55: in the menu (drawer); Réglages shows no Connecteurs/MCP row.
        assertEquals(ConnectorsEntry.Place.DRAWER, ConnectorsEntry.PLACE)
        val settings = File("src/main/java/com/jarves/mh/ui/SettingsScreen.kt").readText()
        assertTrue(settings.contains("if (com.jarves.mh.ui.connect.ConnectorsEntry.inSettings)"))
        assertFalse(settings.contains("page = SettingsPage.MCP"))
        // Copy cut (Guest: descriptive subtitles go; 52422581): a connector row is its icon, its name and its action — the
        // 3–6 word lines are gone in every locale and no row draws one.
        val res = File("src/main/res")
        for (dir in listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")) {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$dir/strings_v22mcp.xml"))
            val nodes = doc.getElementsByTagName("string")
            val lines = (0 until nodes.length).map { nodes.item(it).attributes.getNamedItem("name").nodeValue }.filter { it.startsWith("v22mcp_line_") }
            assertTrue("$dir keeps no one-liner: $lines", lines.isEmpty())
        }
        val screen = File("src/main/java/com/jarves/mh/ui/connect/ConnectorsScreen.kt").readText()
        assertFalse("no row draws a one-liner", screen.contains("oneLiner(") || screen.contains("R.string.v22mcp_line_"))
    }
}
