package com.jarves.mh.ui.v021.plugins

import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.4 (Guest 5 nov. 16:36, appllama.io; GAPS B9): Appllama's MCP (screens and flows of top-grossing apps) is a
 * catalogue entry. Read from the box on Nov 6: protected-resource → https://mcp.appllama.io/, S256, Dynamic Client
 * Registration accepted `outlaw://oauth/callback` — the bar every OAuth preset meets. Its page says it needs Pro.
 */
class V024AppllamaConnectorTest {
    private fun asset(): String = listOf(File("src/main/assets/v021p/plugins.json"), File("app/src/main/assets/v021p/plugins.json")).first { it.isFile }.readText()

    @Test fun appllamaIsAnOAuthPresetAndAPluginInEveryLanguage() {
        val p = RemotePresets.all.firstOrNull { it.id == "appllama" }
        assertNotNull("Appllama preset", p)
        assertEquals("https://mcp.appllama.io/mcp", p!!.url)
        assertEquals(RemotePresets.AuthKind.OAUTH, p.auth)
        assertEquals("Appllama", PluginCatalog.KNOWN_IDS["appllama"])
        for (lang in listOf("en", "fr", "es", "ar", "hi", "ru", "zh")) {
            val plugin = PluginCatalog.byId(PluginCatalog.parse(asset(), lang, PluginCatalog.appPresets()), "appllama")
            assertNotNull(lang, plugin)
            assertTrue(lang, plugin!!.about.isNotBlank() && plugin.prompts.size >= 2)
        }
    }
}
