package com.jarves.mh.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.mcp.ProjectMcpRepository
import com.jarves.mh.tools.McpRepository
import com.jarves.mh.tools.McpTestResult
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 0.2.4 backlog 3, the real cause of S3SheetsFlowTest's 30 s timeout under full-suite load: a project's MCP page
 * started on an EMPTY list (loading = false, no servers) — « Ajouter un serveur » on screen — and only switched to its
 * skeleton once an IO thread picked up the first read. When IO is slow (the full suite, a busy phone) the person, or the
 * test, taps the empty-state button just as the skeleton replaces it: the tap lands on nothing and the form never
 * opens. The page must read « loading » from its first frame until the first read is done.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V024McpFirstLoadTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun repo(): ProjectMcpRepository {
        val root = Files.createTempDirectory("v024-mcp").toFile()
        val consent = File(Files.createTempDirectory("v024-mcp-c").toFile(), "c.txt")
        return ProjectMcpRepository(root, consent) { McpTestResult.Ok(emptyList(), 1) }
    }

    @Test fun aFreshProjectRepositoryIsLoadingNotEmpty() {
        assertTrue("first read not done yet = loading", repo().state.value.loading)
    }

    @Test fun theEmptyStateButtonOnlyAppearsOnceTheFirstReadIsDone() {
        val real = repo()
        val gate = CompletableDeferred<Unit>()
        // The IO hop of the first read, held back the way a loaded suite holds it.
        val slow = object : McpRepository by real {
            override suspend fun list() = gate.await().let { real.list() }
        }
        compose.setContent { ScreenshotFrame(false) { com.jarves.mh.ui.tools.McpRoute(slow, onBack = {}, projectName = "p") } }
        compose.waitForIdle()
        assertEquals("no empty-state button before the first read", 0, compose.onAllNodesWithText("Ajouter un serveur").fetchSemanticsNodes().size)
        gate.complete(Unit)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Ajouter un serveur").fetchSemanticsNodes().isNotEmpty() }
    }
}
