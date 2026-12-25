package com.jarves.mh.outlaw.agent

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F2 / audit C #39 (P1): error cards sent the person to « Réglages › Agent de code » (the engine keys are in
 * Réglages › Moteurs › Outlaw) and to « Réglages › Serveurs MCP » / « Réglages › Agent › Serveurs MCP » (now
 * Connecteurs). No user-facing text in any locale names those pages any more.
 */
class F2ErrorCardPathsTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }

    private val ghosts = listOf(
        "Réglages › Agent de code", "Settings › Coding agent", "الإعدادات › وكيل البرمجة", "Ajustes › Agente de código",
        "सेटिंग्स › कोडिंग एजेंट", "Настройки › Агент кода", "设置 › 编程助手",
        "Réglages › Serveurs MCP", "Settings › MCP servers", "الإعدادات › خوادم MCP", "Ajustes › Servidores MCP",
        "सेटिंग्स › MCP सर्वर", "Настройки › MCP-серверы", "设置 › MCP 服务器",
        "Réglages › Agent › Serveurs MCP", "Settings › Agent › MCP servers", "Ajustes › Agente › Servidores MCP",
        "Настройки › Агент › Серверы MCP", "设置 › 智能体 › MCP 服务器",
        // Critic S5: Arabic paths now use F1's « ‏←‏ » (RLM-flanked, no-break spaces); the old pages under that arrow too.
        "الإعدادات\u00A0\u200F←\u200F\u00A0وكيل البرمجة", "الإعدادات\u00A0\u200F←\u200F\u00A0خوادم MCP",
    )

    @Test fun noUserFacingTextNamesThePagesThatAreGone() {
        val hits = main.walkTopDown().filter { it.isFile && (it.extension == "xml" || it.extension == "kt") }.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) ->
                val t = l.trimStart()
                !t.startsWith("*") && !t.startsWith("//") && !t.startsWith("/**") && ghosts.any { l.contains(it) }
            }.map { "${f.name}:${it.index + 1}" }
        }.toList()
        assertTrue("still naming a page that is gone: $hits", hits.isEmpty())
    }

    /** Critic S5: the Arabic lines F2 rewrote use F1's RTL arrow, never « › » (drawn backwards in RTL). */
    @Test fun theArabicPathsF2WroteUseTheRtlArrow() {
        val arrow = "\u00A0\u200F←\u200F\u00A0"
        val want = mapOf(
            "strings_outlaw_engine.xml" to listOf("outlaw_engine_no_key", "outlaw_engine_refused_key"),
            "strings_godot.xml" to listOf("godot_tool_not_installed"),
            "strings_blender.xml" to listOf("blengine_tool_not_installed"),
            "strings_mcpx.xml" to listOf("sec12_vault_card_oauth_unavailable"),
            // v23-int: cb2_help_mcp left with F3's copy cut (the help lines are gone in every locale).
        )
        for ((file, keys) in want) {
            val ar = File(main, "res/values-ar/$file").readText()
            for (k in keys) {
                val v = Regex("""<string name="$k">([^<]+)</string>""").find(ar)!!.groupValues[1]
                assertTrue("$k: $v", v.contains(arrow) && !v.contains('›'))
            }
        }
    }

    @Test fun theOutlawEngineCardsNameMoteursOutlaw() {
        val fr = File(main, "res/values-fr/strings_outlaw_engine.xml").readText()
        for (k in listOf("outlaw_engine_no_key", "outlaw_engine_refused_key")) {
            val v = Regex("""<string name="$k">([^<]+)</string>""").find(fr)!!.groupValues[1]
            assertTrue(v, v.contains("Réglages › Moteurs › Outlaw"))
        }
    }
}
