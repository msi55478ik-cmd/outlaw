package com.jarves.mh.ui.v021.plugins

import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.4 (GAPS B6, REPOS_023 MCP list): Postman's remote MCP server is a catalogue entry. Read from the box on Nov 6:
 * protected-resource → https://mcp.postman.com, authorization server with S256 and Dynamic Client Registration that
 * accepted `outlaw://oauth/callback` — the same bar as every other OAuth preset (no key to paste).
 */
class V024PostmanConnectorTest {
    private fun asset(): String = listOf(File("src/main/assets/v021p/plugins.json"), File("app/src/main/assets/v021p/plugins.json")).first { it.isFile }.readText()

    @Test fun postmanIsAnOAuthPresetAndAPluginInEveryLanguage() {
        val p = RemotePresets.all.firstOrNull { it.id == "postman" }
        assertNotNull("Postman preset", p)
        assertEquals("https://mcp.postman.com/mcp", p!!.url)
        assertEquals(RemotePresets.AuthKind.OAUTH, p.auth)
        assertEquals("Postman", PluginCatalog.KNOWN_IDS["postman"])
        for (lang in listOf("en", "fr", "es", "ar", "hi", "ru", "zh")) {
            val plugin = PluginCatalog.byId(PluginCatalog.parse(asset(), lang, PluginCatalog.appPresets()), "postman")
            assertNotNull(lang, plugin)
            assertTrue(lang, plugin!!.about.isNotBlank() && plugin.prompts.size >= 2)
        }
    }
}
