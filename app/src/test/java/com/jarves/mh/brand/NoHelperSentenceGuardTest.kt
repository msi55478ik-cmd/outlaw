package com.jarves.mh.brand

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * beta-4 F3 sentence purge (Guest, 2026-10-27: helper sentences, intros, footers, captions, descriptive subtitles go;
 * titles, live values and errors stay). Two locks: no footer / footnote / tagline / intro string is shown by the UI any more,
 * and the sentences cut in this pass (onboarding intros, Outils et MCP footers, Blender / Godot / Antigravity cloud
 * captions, the Coffre's « (vault:…) » footer) are gone from the code and from all 7 locales.
 */
class NoHelperSentenceGuardTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    /** v23-int: strict again — F1's home and Agents page are merged, every file is held to this guard. */
    private val code by lazy { File(main, "java").walkTopDown().filter { it.extension == "kt" }.joinToString("\n") { it.readText() } }

    /** The Tailscale one is a field's format (« 100.x.y.z »), not a sentence. */
    // v025_key_footer: Guest's own order for the API-key card (ORDERS_025 item 2, Nov 7: footer « Sécurisé par Outlaw »,
    // spec CARTE_CLE_025 « le pied ») — a later decision than the Oct 27 purge, for this one line only.
    private val allowed = setOf("mcpxb_blender_address_footnote", "v025_key_footer")

    @Test fun `no footer, footnote, tagline or intro string is on screen`() {
        val shown = Regex("""R\.string\.([a-z0-9_]+)""").findAll(code).map { it.groupValues[1] }.toSet()
        val bad = shown.filter { Regex("""_(footer|footnote|tagline|intro)(_|$)""").containsMatchIn(it) } - allowed
        assertTrue("helper lines back on screen: $bad", bad.isEmpty())
    }

    @Test fun `the purged sentences are gone everywhere`() {
        val purged = listOf("blphone_desc", "blphone_footer", "blengine_footer", "blengine_tools_switch_sub", "blphone_code_footnote", "blphone_background", "blengine_guard", "godot_footer", "mcp1_builtin_footer", "mcp1_online_footer", "mcpxb_blender_desc", "s3_mcp_project_footer", "ac_body", "ac_apk_note", "onb3_welcome_line", "onb3_ai_body", "onb3_ai_key_sub", "onb3_ai_account_sub", "onb3_ubuntu_body", "onb3_ubuntu_background_note", "onb3_connect_body", "onb3_key_where_body", "mcpx_vault_footer", "engm_section_footer", "engine_b2_limits_title", "engine_b2_limit_hermes_asks", "engine_b2_limit_hermes_install", "engine_b2_limit_openclaw_asks", "engine_b2_limit_openclaw_gateway", "engine_b2_size_unpinned", "ag_tag_unverified", "f22k_state_ready")
        val inCode = purged.filter { Regex("""R\.string\.$it\b""").containsMatchIn(code) }
        assertTrue("still used: $inCode", inCode.isEmpty())
        for (dir in listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")) {
            val xml = File(main, "res/$dir").listFiles { f -> f.extension == "xml" }.orEmpty().joinToString("\n") { it.readText() }
            val left = purged.filter { "name=\"$it\"" in xml }
            assertTrue("$dir still has $left", left.isEmpty())
            assertTrue("$dir: a « vault:… » reference is shown", !Regex(""">[^<]*vault:…""").containsMatchIn(xml))
        }
    }

    /** AUDIT C #3: the build card's title was « Android Build Pipeline » in every locale. */
    @Test fun `the build card is titled in the person's language`() {
        for (dir in listOf("values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")) {
            val xml = File(main, "res/$dir/strings_obsidian.xml").readText()
            assertTrue("$dir", !xml.contains(">Android Build Pipeline<"))
        }
    }
}
