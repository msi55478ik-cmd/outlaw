package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v22-mcp R4 (critic R3 N-2/N-3): the guard against a second door, back as a real test after the R2 source checks went.
 * Over every main Kotlin file (comments stripped):
 * - nothing opens the old « Serveurs MCP » page (no `Settings("MCP")`, no `page = SettingsPage.MCP`);
 * - Connecteurs is pushed (`Settings("CONNECTORS"…)`) from exactly three places, all in PocketDevApp: the drawer, the
 *   app-wide opener (LocalOpenConnectors: chat cards) and the agent page's opener (LocalOpenConnectorsFromAgent), which
 *   carries the agent's name; the settings route hands `fromAgent` and a popBackStack back to Réglages' screen.
 */
class V22ConnecteursDoorsGuardTest {
    private fun srcDir(): File = listOfNotNull(System.getenv("OUTLAW_SRC_MAIN")?.let(::File), File("src/main/java"), File("app/src/main/java"))
        .first { it.isDirectory }

    /** The file's code with `//` and block comments removed (string contents kept). */
    private fun code(f: File): String = f.readText()
        .replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), " ")
        .lines().joinToString("\n") { line ->
            val i = line.indexOf("//")
            if (i >= 0 && line.lastIndexOf('"', i) < 0) line.substring(0, i) else if (line.trimStart().startsWith("//")) "" else line
        }

    private val sources: Map<String, String> by lazy {
        val root = srcDir()
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.associate { it.relativeTo(root).path to code(it) }
    }

    @Test fun nothingOpensTheOldMcpPage() {
        val mcp = Regex("""\bSettings(Dest)?\(\s*(section\s*=\s*)?"MCP"""")
        val hits = sources.filterValues { mcp.containsMatchIn(it) || Regex("""page\s*=\s*SettingsPage\.MCP\b""").containsMatchIn(it) }.keys
        assertTrue("Settings(\"MCP\") is gone; Connecteurs is the one door: $hits", hits.isEmpty())
    }

    @Test fun connecteursIsPushedFromExactlyItsThreeDoors() {
        val push = Regex("""\bSettings(Dest)?\(\s*(section\s*=\s*)?"CONNECTORS"([^)]*)\)""")
        val hits = sources.flatMap { (path, text) -> push.findAll(text).map { path to it.groupValues[3] }.toList() }
        assertEquals("three pushes, all in PocketDevApp: $hits", 3, hits.size)
        assertTrue(hits.joinToString(), hits.all { it.first.endsWith("ui/PocketDevApp.kt") })
        assertEquals("one carries the agent page's name", 1, hits.count { it.second.contains("fromAgent") })

        val app = sources.entries.single { it.key.endsWith("ui/PocketDevApp.kt") }.value
        assertTrue("the drawer's door", Regex("""onConnectors\s*=\s*fromDrawer\s*\{\s*nav\.navigate\([^)]*"CONNECTORS"\)""").containsMatchIn(app))
        assertTrue("chat cards open it through LocalOpenConnectors", app.contains("LocalOpenConnectors provides openConnectors"))
        assertTrue("the agent page opens it through its own opener", app.contains("LocalOpenConnectorsFromAgent provides openConnectorsFromAgent"))
        assertTrue("the settings route hands the origin down", app.contains("connectorsFromAgent = route.fromAgent"))
        assertTrue("and back pops to where the person was", Regex("""onBack\s*=\s*\{\s*nav\.popBackStack\(\)\s*}""").containsMatchIn(app))

        val mail = sources.entries.single { it.key.endsWith("ui/connect/AgentMail.kt") }.value
        assertTrue("the agent's « Boîte mail » routes through the agent opener", mail.contains("LocalOpenConnectorsFromAgent.current"))
    }
}
