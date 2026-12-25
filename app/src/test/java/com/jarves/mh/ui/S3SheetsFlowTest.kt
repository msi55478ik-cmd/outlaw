package com.jarves.mh.ui

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import com.jarves.mh.mcp.McpEngineServers
import com.jarves.mh.outlaw.tool.mcp.ProjectMcpConsent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.mcp.ProjectMcpRepository
import com.jarves.mh.tools.McpTestResult
import com.jarves.mh.ui.sheets.SHEET_TAG
import com.jarves.mh.ui.tools.LocalToolsBackends
import com.jarves.mh.ui.tools.ToolsBackends
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// ChatGPT iOS (Guest 2026-10-24): the header's centre pill carries the engine's name only (the chat title moved to the
// « ⋯ » menu), so « the same mission is shown » is read on the mission's own first brief in the Fil.
private const val MISSION_BRIEF = "Ajoute une page panier avec le total en FCFA"

/**
 * Lane S3 « Feuilles »: the mission's tools open as Outlaw sheets OVER the Fil (the Fil stays composed underneath),
 * close with « Fermer », a scrim tap or system back; the project's own MCP servers are added from the app
 * (written to `<project>/.outlaw/mcp.json`, the person's consent recorded for that exact command) and stay editable.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class S3SheetsFlowTest {
    @Suppress("DEPRECATION") // same rule as NothingLostTest (immediate dispatch); v2 migration is a test-wide lane
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun openTool(label: String) {
        // DSP-A2 (LAYOUT_PLAN §3, approved redesign): the mission tools live in the ONE « … » menu of the chat header.
        compose.onNodeWithContentDescription("Plus d’options").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Outils de la mission").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(label).performClick()
        compose.waitForIdle()
    }

    private fun sheets() = compose.onAllNodesWithTag(SHEET_TAG).fetchSemanticsNodes().size
    private fun heading(text: String) = compose.onAllNodes(hasText(text) and isHeading()).fetchSemanticsNodes().size

    @Test fun filesTerminalAndWebAreSheetsOverTheFil() {
        var back = 0
        compose.setContent { ScreenshotFrame(false) { WorkspaceScreen(state = workspaceState(), onBack = { back++ }) } }
        assertEquals(0, sheets())

        openTool("Fichiers")
        compose.onNodeWithTag(SHEET_TAG).assertIsDisplayed()
        assertTrue("the Fichiers sheet has its header", heading("Fichiers") >= 1)
        // The Fil is covered like behind a modal: TalkBack reads only the sheet…
        assertEquals(0, compose.onAllNodesWithText(MISSION_BRIEF, substring = true).fetchSemanticsNodes().size)
        compose.onAllNodesWithContentDescription("Fermer").onFirst().performClick()
        compose.waitForIdle()
        assertEquals(0, sheets())
        // …and it was never replaced: closing the sheet shows the same mission again.
        assertTrue(compose.onAllNodesWithText(MISSION_BRIEF, substring = true).fetchSemanticsNodes().isNotEmpty())

        openTool("Terminal")
        compose.onNodeWithTag(SHEET_TAG).assertIsDisplayed()
        assertTrue(heading("Terminal du projet") >= 1)
        compose.onAllNodesWithContentDescription("Fermer").onFirst().performClick()
        compose.waitForIdle()
        assertEquals(0, sheets())

        openTool("Aperçu")
        assertTrue(heading("Aperçu") >= 1)
        compose.onNodeWithText("OpenCode").performClick()
        compose.waitForIdle()
        assertTrue("switching to OpenCode retitles the sheet", heading("OpenCode web") >= 1)
        compose.onAllNodesWithContentDescription("Fermer").onFirst().performClick()
        compose.waitForIdle()
        assertEquals(0, sheets())

        // With no sheet open the arrow goes back to Poste.
        compose.onNodeWithContentDescription("Retour au Poste", substring = true).performClick()
        assertEquals(1, back)
    }

    @Test fun systemBackClosesTheSheetFirst() {
        var back = 0
        compose.setContent { ScreenshotFrame(false) { WorkspaceScreen(state = workspaceState(), onBack = { back++ }) } }
        openTool("Fichiers")
        assertEquals(1, sheets())
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(0, sheets())
        assertEquals(0, back)
    }

    @Test fun webEntryOpensTheOpenCodeSheet() {
        compose.setContent { ScreenshotFrame(false) { WorkspaceScreen(state = workspaceState(), initialTab = "web") } }
        compose.onNodeWithTag(SHEET_TAG).assertIsDisplayed()
        assertTrue(heading("OpenCode web") >= 1)
    }

    /**
     * The merge with beta 3 (5875e3cb) kept beta 3's version of this test, which opened a « Connecteurs » entry in the
     * mission tools; the copy cut it merged (c8dc7053, DUPLICATES #13) removed that entry — Connecteurs lives in the drawer
     * only (v22-mcp, Guest 12:55). The project's servers page and its consent rule are unchanged, so they are driven directly.
     */
    @Test fun projectMcpServersAreAddedWithConsentAndNotFromTheMissionTools() {
        val root = Files.createTempDirectory("s3-mcp-project").toFile()
        val consent = File(Files.createTempDirectory("s3-mcp-consent").toFile(), "project-consent.txt")
        val repo = ProjectMcpRepository(root, consent) { McpTestResult.Ok(listOf("lire_note", "ecrire_note"), 12) }
        // 2.2 (DUPLICATES #13): the chat's « Outils » sheet no longer carries an MCP entry — Connecteurs is the one entry
        // (v22-mcp lane). The project's servers page and its consent rule are unchanged, so they are tested directly.
        val page = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            ScreenshotFrame(false) {
                if (page.value) {
                    com.jarves.mh.ui.tools.McpRoute(repo, onBack = {}, projectName = "boutique-abidjan")
                } else {
                    CompositionLocalProvider(LocalToolsBackends provides ToolsBackends(projectMcp = { repo })) {
                        WorkspaceScreen(state = workspaceState())
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("Plus d’options").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Outils de la mission").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Serveurs MCP").assertDoesNotExist()
        // Guest 12:55 (8a9c007c) and DUPLICATES #13: Connecteurs' one entry is the drawer, so the mission tools carry none.
        compose.onNodeWithText("Connecteurs").assertDoesNotExist()
        compose.runOnIdle { page.value = true }
        compose.waitForIdle()
        assertTrue(heading("Serveurs MCP") >= 1)
        assertTrue("the page names the project", compose.onAllNodesWithText("boutique-abidjan").fetchSemanticsNodes().isNotEmpty())

        // The project's list loads off the main thread: wait for it (in the full suite it can land after waitForIdle).
        // 0.2.4 backlog 3 (V024McpFirstLoadTest): the page now reads « loading » until its first read, so the button found
        // here is the loaded page's and is not replaced mid-tap; the 30 s waits of v23-int are back to 5 s.
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Ajouter un serveur").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Ajouter un serveur").onFirst().performClick()
        compose.waitForIdle()
        // The add form opens on the tap; its « Nom » field, same assertion after.
        compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction() and hasText("Nom")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction() and hasText("Nom")).performTextInput("notes")
        compose.onNode(hasSetTextAction() and hasText("Commande")).performTextInput("node tools/notes-mcp.js --dir notes")
        compose.onNodeWithText("Enregistrer").performClick()
        val file = File(root, ".outlaw/mcp.json")
        compose.waitUntil(5_000) { file.isFile && file.readText().contains("notes-mcp.js") }
        // Saving from the app is the person's consent for that exact command: the external engines (Claude Code,
        // Cursor, Copilot) get exactly the consented project servers, through the same resolver the app uses.
        fun handed() = McpEngineServers.resolve(null, root) { ProjectMcpConsent.rememberedIn(consent, root, it) }
        compose.waitUntil(5_000) { handed().isNotEmpty() }
        val handed = handed()
        assertEquals(listOf("notes"), handed.map { it.name })
        assertEquals("node", handed.single().command)
        assertEquals(listOf("tools/notes-mcp.js", "--dir", "notes"), handed.single().args)

        // The project's servers stay editable from the sheet (they were read-only rows in Réglages › MCP).
        compose.waitUntil(5_000) { compose.onAllNodesWithText("notes").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("notes").onFirst().performClick()
        compose.waitForIdle()
        // DSP-C2 §7 (approved redesign): a row opens the server's page; its « Modifier » row opens the edit sheet.
        compose.onNodeWithText("Modifier").performClick()
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("Modifier notes").fetchSemanticsNodes().isNotEmpty())
        root.deleteRecursively(); consent.parentFile?.deleteRecursively()
    }
}
