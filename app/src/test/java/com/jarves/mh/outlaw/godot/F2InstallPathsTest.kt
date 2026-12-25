package com.jarves.mh.outlaw.godot

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F2 / audit C #2, #38 (P0): the Godot and Blender tool cards and the agent's own message sent the person to
 * « Réglages › Outils › Godot / Blender dans Outlaw », a page that does not exist, and told the agent not to retry
 * until the person said so. The real place is Réglages › Connecteurs › Godot / Blender (F2-A1), in the 7 locales, and
 * the agent may call the tool again (it works as soon as the install is done).
 */
class F2InstallPathsTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private val sources = main.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "xml") }.toList()

    @Test fun noCardOrAgentTextPointsAtTheGhostToolsPage() {
        val ghost = Regex("""(Outils|Tools|الأدوات|Herramientas|टूल|Инструменты|工具) › (Godot|Blender|«\s*Blender|Outlaw)""")
        val hits = sources.flatMap { f -> f.readLines().withIndex().filter { (_, l) -> ghost.containsMatchIn(l) && !l.trimStart().startsWith("*") && !l.trimStart().startsWith("//") }.map { "${f.name}:${it.index + 1}" } }
        assertTrue("still pointing at the old page: $hits", hits.isEmpty())
    }

    @Test fun theCardsNameConnecteursInEveryLocale() {
        val res = File(main, "res")
        for (d in listOf("values", "values-fr", "values-ar", "values-es", "values-hi", "values-ru", "values-zh")) {
            val all = File(res, d).listFiles()!!.filter { it.extension == "xml" }.joinToString("\n") { it.readText() }
            val connectors = Regex("""<string name="cb2_connectors_title">([^<]+)</string>""").find(all)!!.groupValues[1]
            for (k in listOf("godot_tool_not_installed", "blengine_tool_not_installed")) {
                val v = Regex("""<string name="$k">([^<]+)</string>""").find(all)!!.groupValues[1]
                assertTrue("$d $k names « $connectors »: $v", v.contains(connectors))
            }
        }
    }

    @Test fun theAgentMayTryAgainOnceInstalled() {
        val texts = listOf("outlaw/godot/GodotEngine.kt", "outlaw/tool/builtin/BlenderEngine.kt", "outlaw/tool/builtin/BlenderPhone.kt")
            .map { File(main, "java/com/jarves/mh/$it").readText() }
        texts.forEach { assertTrue("no « do not retry until they say so »", !it.contains("Do not retry until they")) }
        assertTrue(texts[0].contains("Réglages › Connecteurs › Godot"))
        assertTrue(texts[1].contains("Réglages › Connecteurs › Blender"))
    }
}
