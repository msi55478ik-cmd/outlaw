package com.jarves.mh.ui.design

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * DRFIX12 (DR-DRFIX10 SHOULD 2 + 3, RV-DRFIX8 S4): the header « + » was the heavy 2 dp Material Add beside 1.5 dp Lucide
 * glyphs (MCP, Files, Projects, Hooks, Workspace), and the chat screen showed two copy glyphs (Material ContentCopy on the
 * code block, the long-press menu and the card log, Lucide on the message action). Reads the shipped sources: those
 * files use OutlawIcons.Plus / OutlawIcons.Copy only. RED on 3f049946 and d5924717.
 */
class UxAHeaderPlusCopyRedTest {
    private val ui = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }.resolve("com/jarves/mh/ui")

    private fun offenders(files: List<String>, names: String) = files.flatMap { f ->
        Regex("""Icons\.(?:AutoMirrored\.)?\w+\.($names)\b""").findAll(ui.resolve(f).readText()).map { "$f:${it.groupValues[1]}" }.toList()
    }

    @Test fun headerPlusIsTheStrokePlus() {
        val headers = listOf("tools/McpScreens.kt", "FilesScreen.kt", "tools/HooksScreens.kt", "WorkspaceScreen.kt")
        assertEquals(emptyList<String>(), offenders(headers, "Add"))
        val projects = ui.resolve("ProjectsScreen.kt").readText()
        assertEquals("Projects header « + »", true, Regex("""Icon\(OutlawIcons\.Plus, contentDescription = stringResource\(R\.string\.dspa_projects_add\)""").containsMatchIn(projects))
    }

    @Test fun chatCopyIsOneGlyph() {
        assertEquals(emptyList<String>(), offenders(listOf("MarkdownText.kt", "CardLog.kt", "ChatScreen.kt"), "ContentCopy|Check"))
    }
}
