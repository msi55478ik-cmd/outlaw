package com.jarves.mh.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.myagents.LocalChatAgent
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 0.2.4 backlog 2: the model sheet (Bot Mode in an agent's chat, and the main chat's) shows the model's human name, never
 * its raw id (« gemini-4-argon-medium ») under it. Raw ids belong to the engines list and each engine's page only.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V024NoRawModelIdTest {
    @get:Rule val compose = createComposeRule()
    private val state = ModelSheetState(listOf("gemini-4-argon-low", "gemini-4-argon-medium", "gemini-4-argon-high"), "gemini-4-argon-medium", "medium", com.jarves.mh.harness.AgyMode.REVIEW, loading = false, error = null)

    /** The raw id is drawn with zero-width breaks and read through its description: both are checked. */
    private fun noRawId() {
        compose.onNode(hasText("gemini-4-argon-medium", substring = true), useUnmergedTree = true).assertDoesNotExist()
        compose.onNode(androidx.compose.ui.test.hasContentDescription("gemini-4-argon-medium", substring = true), useUnmergedTree = true).assertDoesNotExist()
        compose.onNode(hasText("argon-medium", substring = true), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun botModeSheetShowsNoRawId() {
        compose.setContent { PocketTheme { CompositionLocalProvider(LocalChatAgent provides PersonalAgent(id = "a1", name = "Scout", role = "", mascot = AgentMascot.JULES.name)) {
            Column { ModelSheetContent(state, onSelectModel = {}, onSelectEffort = {}, onSetMode = {}, onRefresh = {}) }
        } } }
        compose.onAllNodes(hasText("Argon", substring = true), useUnmergedTree = true).fetchSemanticsNodes().let { nodes ->
            org.junit.Assert.assertTrue("the model's human name is there", nodes.isNotEmpty())
        }
        noRawId()
    }

    @Test fun mainChatSheetShowsNoRawIdEither() {
        compose.setContent { PocketTheme { Column { ModelSheetContent(state, onSelectModel = {}, onSelectEffort = {}, onSetMode = {}, onRefresh = {}) } } }
        noRawId()
    }
}
