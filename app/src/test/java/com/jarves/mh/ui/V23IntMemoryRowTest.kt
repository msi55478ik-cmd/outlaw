package com.jarves.mh.ui

import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.agents.AgentsHubScreen
import com.jarves.mh.ui.agents.AgentsHubUi
import com.jarves.mh.ui.hermes.hermesProjectFor
import com.jarves.mh.ui.theme.PocketTheme
import java.io.File
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * v23-int (F1 merge note, critic F1 S6): with no project (or a free chat) the Agents hub's memory row opens F4's global
 * store, so it must not be titled « Mémoire du projet »; with a project it still is. The hub and the memory page decide
 * « global » the same way (hermesProjectFor on the same project id). Red before the fix: AgentsHubUi had no memoryGlobal.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V23IntMemoryRowTest {
    @Suppress("DEPRECATION")
    @get:Rule val rule = createComposeRule()

    private fun hub(global: Boolean) {
        rule.setContent { PocketTheme { AgentsHubScreen(AgentsHubUi(selfImproveOff = false, memoryGlobal = global, onBack = {})) } }
        rule.waitForIdle()
    }

    @Test fun withNoProjectTheRowNamesTheGlobalMemory() {
        hub(global = true)
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Mémoire globale"))
        rule.onNodeWithText("Mémoire globale").assertExists()
        rule.onNodeWithText("Mémoire du projet").assertDoesNotExist()
    }

    @Test fun withAProjectTheRowStaysTheProjectMemory() {
        hub(global = false)
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Mémoire du projet"))
        rule.onNodeWithText("Mémoire globale").assertDoesNotExist()
    }

    @Test fun noProjectAndAFreeChatBothMeanTheGlobalStore() {
        assertNull(hermesProjectFor(null) { false })
        assertNull(hermesProjectFor("free-1") { it == "free-1" })
        val app = File(listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }, "com/jarves/mh/ui/PocketDevApp.kt").readText()
        assertTrue("the hub reads « global » with the memory page's own rule", "memoryGlobal = com.jarves.mh.ui.hermes.hermesProjectFor(" in app)
    }
}
