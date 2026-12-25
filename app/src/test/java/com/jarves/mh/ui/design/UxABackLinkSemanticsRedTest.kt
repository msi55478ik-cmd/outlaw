package com.jarves.mh.ui.design

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX10 (RV-DRFIX8 SHOULD 1–3): the shared back link must still say « Retour » to TalkBack (onClickLabel d6_back),
 * its spoken name must contain the visible word, the chat header must not claim « Retour au Poste » from a tool tab,
 * and the approvals mode picker must name ITS parent (the Approvals list), not Réglages. Reads the shipped sources.
 * RED on 3f049946 and 8fdd995e.
 */
class UxABackLinkSemanticsRedTest {
    private val ui = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }.resolve("com/jarves/mh/ui")

    @Test fun theBackLinkAnnouncesRetourAndKeepsTheVisibleWord() {
        val row = ui.resolve("engines/EngineRow.kt").readText()
        val link = row.substringAfter("internal fun IosBackLink(", "").substringBefore("\n}")
        assertTrue("IosBackLink exists", link.isNotEmpty())
        assertTrue("onClickLabel = d6_back", "onClickLabel = backAction" in link && "stringResource(R.string.d6_back)" in link)
        assertTrue("the spoken name starts with the label", "R.string.back_link_name_format, label" in link)
    }

    @Test fun theChatHeaderSaysRetourAuPosteOnlyOnTheChatTab() {
        val ws = ui.resolve("WorkspaceScreen.kt").readText()
        assertTrue("description scoped to the chat tab", "description = backLabel.takeIf { selectedTab == WorkspaceTab.CHAT }" in ws)
    }

    @Test fun theModePickerNamesTheApprovalsListAndTheEditorNamesTheFile() {
        val pa = ui.resolve("settings/ProjectsApprovalsScreen.kt").readText()
        assertTrue("picker parent = Approvals list", "PageBack(stringResource(R.string.s4_approvals_page_title), onBack)" in pa)
        val files = ui.resolve("FilesScreen.kt").readText()
        assertTrue("edit mode names the file", "IosBackLink(file.path.substringAfterLast('/'), onBack = ::leaveEditor)" in files)
        assertEquals("no « ‹ Fichiers » that leaves the editor", 0, Regex("""IosBackLink\(stringResource\(R\.string\.tab_files\)[^\n]*leaveEditor""").findAll(files).count())
    }
}
