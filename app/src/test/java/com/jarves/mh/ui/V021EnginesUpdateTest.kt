package com.jarves.mh.ui

import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.AgentKind
import com.jarves.mh.runtime.AgentUpdateInfo
import com.jarves.mh.ui.engines.ENGINES_UPDATE_ALL_TAG
import com.jarves.mh.ui.engines.ENGINE_ROLLBACK_TAG
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.engines.EnginesScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** OUTLAW 0.2.1 (Guest « un système pour pouvoir mettre à jour les moteurs »): update all, and go back in one tap. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021EnginesUpdateTest {
    @get:Rule val compose = createComposeRule()

    private val installed = mapOf(AgentKind.ANTIGRAVITY to "1.4.12", AgentKind.CODEX to "2.5.0", AgentKind.CLAUDE_CODE to "2.1.0")

    private fun screen(state: AppUiState, open: EngineId? = null, onAll: () -> Unit = {}, onBack: (AgentKind) -> Unit = {}) {
        compose.setContent {
            ScreenshotFrame(false) {
                EnginesScreen(
                    state = state,
                    onSaveProvider = { _, _ -> },
                    onDiscoverModels = { _, _ -> error("unused") },
                    onValidateProvider = { _, _, _ -> error("unused") },
                    onPing = {},
                    getSavedApiKey = { "" },
                    getSavedApiKeys = { emptyList() },
                    onAddApiKey = { _, _, _ -> emptyList() },
                    onActivateApiKey = { _, _ -> emptyList() },
                    onRemoveApiKey = { _, _ -> emptyList() },
                    onSelectAgent = {},
                    onInstallAgent = {},
                    onUpdateAgent = {},
                    onRollbackAgent = onBack,
                    onUpdateAllAgents = onAll,
                    initialEngine = open,
                    initiallyOpen = open != null,
                )
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun twoUpdatesOfferOneTapForAll() {
        var all = 0
        screen(
            readyState(false).copy(
                installedAgentVersions = installed,
                agentUpdates = mapOf(
                    AgentKind.ANTIGRAVITY to AgentUpdateInfo("1.4.12", "1.5.0"),
                    AgentKind.CODEX to AgentUpdateInfo("2.5.0", "2.6.0"),
                ),
            ),
            onAll = { all++ },
        )
        compose.onNodeWithText("Tout mettre à jour").assertIsDisplayed().performClick()
        assertEquals(1, all)
    }

    @Test fun oneUpdateDoesNotShowTheAllButton() {
        screen(readyState(false).copy(installedAgentVersions = installed, agentUpdates = mapOf(AgentKind.CODEX to AgentUpdateInfo("2.5.0", "2.6.0"))))
        compose.onAllNodesWithTag(ENGINES_UPDATE_ALL_TAG).assertCountEquals(0)
    }

    @Test fun anEnginePageGoesBackToThePreviousVersionInOneTap() {
        var back: AgentKind? = null
        screen(readyState(false).copy(installedAgentVersions = installed, agentRollbacks = setOf(AgentKind.ANTIGRAVITY)), open = EngineId.ANTIGRAVITY, onBack = { back = it })
        // 0.2.2 n°3 (Guest's screenshot): the row moved under ⋯ in the top bar.
        compose.onNodeWithTag(com.jarves.mh.ui.engines.ENGINE_MORE_TAG).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        compose.onNodeWithText("Revenir à la version précédente").assertIsDisplayed().performClick()
        assertEquals(AgentKind.ANTIGRAVITY, back)
    }

    @Test fun noPreviousVersionNoRow() {
        screen(readyState(false).copy(installedAgentVersions = installed), open = EngineId.ANTIGRAVITY)
        compose.onAllNodesWithTag(ENGINE_ROLLBACK_TAG).assertCountEquals(0)
    }
}
