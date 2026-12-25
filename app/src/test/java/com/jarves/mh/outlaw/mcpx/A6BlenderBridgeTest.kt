package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.tool.builtin.BlenderLan
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A6 (2.1 security audit): the Blender recipe never tells the person to open the unauthenticated mcp-proxy to the
 * network (`--host 0.0.0.0`): the bridge listens on the PC's loopback and is reached through Tailscale only, and the
 * warning says so in all 7 locales.
 */
class A6BlenderBridgeTest {
    @Test fun theBridgeListensOnLoopbackOnly() {
        val c = BlenderLan.PROXY_COMMAND
        assertFalse(c, "0.0.0.0" in c)
        assertTrue(c, "--host 127.0.0.1 " in c)
        assertTrue(c.startsWith("BLENDER_MCP_SAFE_MODE=1 "))
        val t = BlenderLan.TAILSCALE_COMMAND
        assertTrue(t, t.startsWith("tailscale serve "))
        assertTrue(t, t.endsWith("tcp://127.0.0.1:${BlenderLan.DEFAULT_PORT}"))
        assertTrue(t, "--tcp=${BlenderLan.DEFAULT_PORT}" in t)
    }

    @Test fun theWarningAndStepsAreInEveryLocale() {
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val locales = listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")
        for (d in locales) {
            val xml = File(res, "$d/strings_mcpxb.xml").readText()
            fun s(name: String) = Regex("<string name=\"$name\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)
            val warn = s("mcpxb_blender_safe_mode") ?: error("$d: no warning")
            assertTrue("$d warns against 0.0.0.0", "0.0.0.0" in warn)
            assertTrue("$d points to Tailscale", "Tailscale" in warn)
            assertTrue("$d has the Tailscale step", s("mcpxb_blender_step_tailscale")?.contains("Tailscale") == true)
            assertTrue("$d footnote names the Tailscale address", s("mcpxb_blender_address_footnote")?.contains("100.x.y.z") == true)
            if (d == "values-fr") {
                assertFalse("tutoiement", Regex("\\bvous\\b").containsMatchIn(warn))
                assertFalse("curly apostrophes", "'" in warn.replace("\\'", ""))
                assertEquals("no straight apostrophe in fr", false, "\\'" in xml.substringAfter("mcpxb_blender_safe_mode").substringBefore("</string>"))
            }
        }
    }
}
