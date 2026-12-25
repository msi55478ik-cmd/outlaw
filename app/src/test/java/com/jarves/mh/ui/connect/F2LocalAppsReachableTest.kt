package com.jarves.mh.ui.connect

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.engine.LocalEngineInstall
import com.jarves.mh.outlaw.tool.builtin.SearchProvider
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.tools.BuiltinMcpUi
import com.jarves.mh.ui.tools.McpSection
import com.jarves.mh.ui.tools.McpServersScreen
import com.jarves.mh.tools.McpListState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * F2 / audit B #10 (P0): since Connecteurs replaced the MCP screen, Godot and Blender could be installed from nowhere
 * and the web search settings were unreachable: Connecteurs › Applications locales was empty (the two registrations
 * were never done at the merge). Now Blender, Godot and the built-in tools are listed there, each opening its own
 * section of the old « Outils » page, whose install buttons reach the engines.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class F2LocalAppsReachableTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private fun count(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size

    @Test fun blenderGodotAndTheBuiltInToolsAreRegistered() {
        assertEquals(listOf("blender", "godot", LocalApps.BUILTIN), LocalApps.entries.map { it.id })
    }

    @Test fun connecteursListsThemAndATapOpensTheApp() {
        val opened = mutableListOf<String>()
        val local = LocalApps.entries.map { com.jarves.mh.outlaw.connect.ConnectCatalog.LocalApp(it.id, it.title.ifEmpty { "Outils intégrés" }, false) }
        compose.setContent {
            ScreenshotFrame(true) { ConnectorsScreen(ConnectorsUi(localApps = local), onOpen = {}, onBack = {}, onLocalApp = { opened += it }) }
        }
        compose.waitForIdle()
        for (id in listOf("blender", "godot", LocalApps.BUILTIN)) {
            scrollTo("local_$id")
            compose.onNode(hasTestTag("local_$id"), useUnmergedTree = true).performClick()
            compose.waitForIdle()
        }
        assertEquals(listOf("blender", "godot", LocalApps.BUILTIN), opened)
    }


    /** Scrolls whichever lazy list holds [tag] until it is composed (Connecteurs' rows are lazy). */
    private fun scrollTo(tag: String) {
        val lists = compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())
        val n = lists.fetchSemanticsNodes().size
        for (i in 0 until n) if (runCatching { lists[i].performScrollToNode(hasTestTag(tag)) }.isSuccess) break
        compose.waitForIdle()
    }

    /** Critic S4: an engine whose state is still being checked shows no « Installer » (it may well be installed). */
    @Test fun aCheckingEngineOffersNoInstall() {
        val local = listOf(com.jarves.mh.outlaw.connect.ConnectCatalog.LocalApp("godot", "Godot", installed = false, checking = true))
        compose.setContent { ScreenshotFrame(true) { ConnectorsScreen(ConnectorsUi(localApps = local), onOpen = {}, onBack = {}) } }
        compose.waitForIdle()
        scrollTo("local_godot")
        assertEquals(1, compose.onAllNodes(hasTestTag("local_godot"), useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodes(hasText("Installer"), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    private val ui = BuiltinMcpUi(builtins = listOf("time" to true), remotes = emptyList(), search = SearchProvider.DUCKDUCKGO, searchKeySet = false, githubReadOnly = true)

    @Test fun theBlenderPageInstallsBlender() {
        var installs = 0
        compose.setContent {
            ScreenshotFrame(true) {
                McpServersScreen(McpListState(), {}, {}, {}, { _, _ -> }, {}, {},
                    builtins = ui.copy(blenderEngine = LocalEngineInstall.NotInstalled(300, 900, 4_000), onBlenderEngineInstall = { installs++ }),
                    only = McpSection.BLENDER)
            }
        }
        compose.waitForIdle()
        compose.onNode(hasText("Installer"), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals("« Installer » reaches the Blender engine", 1, installs)
        assertEquals("only Blender on this page", 0, compose.onAllNodes(hasText("Recherche web"), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /** Audit C: the Blender (PC) and « Blender sur ce téléphone » switches lived on the dead page; both are on Blender's. */
    @Test fun theBlenderPageCarriesThePcAndPhoneTargets() {
        compose.setContent {
            ScreenshotFrame(true) {
                McpServersScreen(McpListState(), {}, {}, {}, { _, _ -> }, {}, {},
                    builtins = ui.copy(
                        blenderEngine = LocalEngineInstall.Installed("4.2"),
                        blenderPhone = com.jarves.mh.ui.tools.BlenderPhoneUi(on = false, codeSet = false),
                        blender = com.jarves.mh.ui.tools.BlenderUi(on = false, host = null),
                    ),
                    only = McpSection.BLENDER)
            }
        }
        compose.waitForIdle()
        for (t in listOf("Blender (PC)", "Blender sur ce téléphone")) {
            val lists = compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())
            for (i in 0 until lists.fetchSemanticsNodes().size) runCatching { lists[i].performScrollToNode(hasText(t)) }
            assertTrue("« $t » on the Blender page", compose.onAllNodes(hasText(t), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        }
    }

    @Test fun theGodotPageInstallsGodot() {
        var installs = 0
        compose.setContent {
            ScreenshotFrame(true) {
                McpServersScreen(McpListState(), {}, {}, {}, { _, _ -> }, {}, {},
                    builtins = ui.copy(godotEngine = LocalEngineInstall.NotInstalled(80, 200, 4_000), onGodotInstall = { installs++ }),
                    only = McpSection.GODOT)
            }
        }
        compose.waitForIdle()
        compose.onNode(hasText("Installer"), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(1, installs)
    }

    @Test fun theBuiltInPageCarriesTheWebSearchSettings() {
        compose.setContent {
            ScreenshotFrame(true) {
                McpServersScreen(McpListState(), {}, {}, {}, { _, _ -> }, {}, {},
                    builtins = ui.copy(builtins = listOf("time" to true, com.jarves.mh.outlaw.tool.builtin.KeyedSearchTool.ID to true)),
                    only = McpSection.BUILTIN)
            }
        }
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasText("Recherche web"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals("not the whole old page (no « En ligne »)", 0, compose.onAllNodes(hasText("En ligne"), useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
