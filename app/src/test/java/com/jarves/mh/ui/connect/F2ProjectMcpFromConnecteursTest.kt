package com.jarves.mh.ui.connect

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.tools.FakeMcpRepository
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.tools.LocalToolsBackends
import com.jarves.mh.ui.tools.ToolsBackends
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * F2 item 5: since Connecteurs replaced the old MCP screen, a project's own servers (`.outlaw/mcp.json`) could no longer
 * be edited in the app. Chosen: the smaller honest option that keeps editing — one Connecteurs row, shown when it was
 * opened from a project's workspace menu, that opens that project's existing server list (list, add, edit, remove).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class F2ProjectMcpFromConnecteursTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private val ctx7 = McpServer(id = "p1", name = "context7-projet", transport = McpTransport.STDIO, command = "npx", scope = McpScope.PROJECT)

    private fun route(project: Pair<String, String?>?, repos: MutableList<String>) {
        compose.setContent {
            ScreenshotFrame(true) {
                CompositionLocalProvider(LocalToolsBackends provides ToolsBackends(projectMcp = { path -> repos += path; FakeMcpRepository(listOf(ctx7)) })) {
                    ConnectorsRoute(onBack = {}, mcp = null, project = project)
                }
            }
        }
        compose.waitForIdle()
    }

    /** Scrolls whichever lazy list holds [tag] until it is composed (Connecteurs' rows are lazy). */
    private fun scrollTo(tag: String) {
        val lists = compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())
        val n = lists.fetchSemanticsNodes().size
        for (i in 0 until n) if (runCatching { lists[i].performScrollToNode(hasTestTag(tag)) }.isSuccess) break
        compose.waitForIdle()
    }

    @Test fun fromAProjectTheRowOpensItsOwnServerList() {
        val repos = mutableListOf<String>()
        route("/data/projets/boutique" to "boutique", repos)
        scrollTo(PROJECT_MCP_TAG)
        compose.onNode(hasTestTag(PROJECT_MCP_TAG), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals("that project's list, not agy's global one", listOf("/data/projets/boutique"), repos.distinct())
        assertTrue("its server is listed (the editor: add, open, remove)", compose.onAllNodes(hasText("context7-projet"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun fromRéglagesThereIsNoProjectRow() {
        route(null, mutableListOf())
        scrollTo(PROJECT_MCP_TAG)
        assertEquals(0, compose.onAllNodes(hasTestTag(PROJECT_MCP_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
