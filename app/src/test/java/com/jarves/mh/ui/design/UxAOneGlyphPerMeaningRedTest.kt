package com.jarves.mh.ui.design

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * DRFIX14 (RV-DRFIX12 SHOULD 3, DR-DRFIX12 NIT 1 + NIT 2): one glyph per meaning app-wide. No Material copy glyph is
 * drawn anywhere under ui/ (OutlawIcons.Copy only), the Poste composer sends with the same arrow as the chat composer,
 * and every « + » that sets a tint uses the secondary text colour (grey), like MCP, Files and the composer. A source
 * scan: a red marker, not wiring proof (the goldens and UxAOneStrokeSurfacesTest are that). RED on 3f049946 and 3fb96db1.
 */
class UxAOneGlyphPerMeaningRedTest {
    private val ui = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }.resolve("com/jarves/mh/ui")
    private fun code(f: File) = f.readLines().withIndex().filter { (_, l) -> !l.trimStart().startsWith("import ") && !l.trimStart().startsWith("//") && !l.trimStart().startsWith("*") }
    private fun kt() = ui.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.sortedBy { it.path }

    @Test fun noMaterialCopyGlyphIsDrawn() {
        val hits = kt().flatMap { f -> code(f).filter { (_, l) -> Regex("""Icons\.\w+\.ContentCopy""").containsMatchIn(l) }.map { (i, l) -> "${f.name}:${i + 1}: ${l.trim()}" } }.toList()
        assertEquals(emptyList<String>(), hits)
    }

    @Test fun posteSendsWithTheChatArrow() {
        val src = ui.resolve("poste/PosteComposer.kt").readText()
        assertEquals("no Material send arrow in Poste", false, Regex("""Icons\.\w+\.ArrowUpward""").containsMatchIn(src))
        // Guest 2026-10-24 « one identical composer »: Poste may BE the chat's Composer — then the chat's send disc must
        // draw OutlawIcons.ArrowUp (and no Material arrow), which is the same guarantee one file further.
        val delegates = "com.jarves.mh.ui.Composer(" in src
        val chat = ui.resolve("ChatScreen.kt").readText()
        val sendDisc = chat.substringAfter("private fun SendStopButton(", "").substringBefore("\n}\n")
        if (delegates) {
            assertEquals("the chat send disc draws OutlawIcons.ArrowUp", true, "OutlawIcons.ArrowUp" in sendDisc)
            assertEquals("no Material send arrow in the chat send disc", false, Regex("""Icons\.\w+\.ArrowUpward""").containsMatchIn(sendDisc))
        } else {
            assertEquals("Poste sends with OutlawIcons.ArrowUp", true, "OutlawIcons.ArrowUp" in src)
        }
    }

    @Test fun everyTintedPlusIsGrey() {
        val hits = kt().flatMap { f ->
            code(f).filter { (_, l) -> "OutlawIcons.Plus" in l && "tint = " in l && "tint = c.textSecondary" !in l && "tint = colors.textSecondary" !in l }
                .map { (i, l) -> "${f.name}:${i + 1}: ${l.trim()}" }
        }.toList()
        assertEquals(emptyList<String>(), hits)
        // Anchors (so the scan cannot pass vacuously): the three « + » DR-DRFIX12 NIT 1 named draw OutlawIcons.Plus in grey.
        val named = mapOf(
            "ProjectsScreen.kt" to "dspa_projects_add",
            "tools/HooksScreens.kt" to "OutlawIcons.Plus",
            "glass/GlassSettingsContent.kt" to "OutlawIcons.Plus",
        )
        val missing = named.filter { (path, key) ->
            ui.resolve(path).readLines().none { l -> "OutlawIcons.Plus" in l && key in l && "tint = c.textSecondary" in l }
        }.keys
        assertEquals("grey OutlawIcons.Plus missing at", emptySet<String>(), missing)
    }
}
