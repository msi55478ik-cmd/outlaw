package com.jarves.mh.ui

import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.WorkspaceEntry
import com.jarves.mh.ui.sheets.OutlawSheetKind
import com.jarves.mh.ui.sheets.OutlawToolSheet
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * UXA DS-E #45 (DESIGN_AUDIT #45): the Fichiers sheet said « Fichiers » twice (sheet header + the files list's own bar).
 * Renders the real [OutlawToolSheet] holding the real [FilesTab] and counts the title. RED on 3f049946 (2).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class UxAFilesSheetTitleRedTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    @Test
    fun filesSheetSaysFichiersOnce() {
        compose.setContent {
            ScreenshotFrame(false) {
                OutlawToolSheet(OutlawSheetKind.FILES, onClose = {}, subtitle = "boutique-abidjan") {
                    FilesTab(
                        files = listOf(WorkspaceEntry("AGENTS.md", "AGENTS.md", isDirectory = false, depth = 0, sizeBytes = 1_840)),
                        loading = false, suggestedProjectRoot = null, onRefresh = {}, onLoadDirectory = {}, onOpenFile = {},
                        onUseSuggestedProjectRoot = {}, selectionMode = false, exportSelection = ExportSelection(), exportRunning = false,
                        exportEnabled = true, onEnterSelection = {}, onCancelSelection = {}, onToggleSelection = {}, onSelectAll = {},
                        onDownloadSelection = {}, fileOpsEnabled = true,
                    )
                }
            }
        }
        assertEquals(1, compose.onAllNodesWithText("Fichiers", useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
