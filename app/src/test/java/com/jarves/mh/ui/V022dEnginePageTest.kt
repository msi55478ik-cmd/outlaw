package com.jarves.mh.ui

import android.os.Looper
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.AgentKind
import com.jarves.mh.runtime.AgentUpdateInfo
import com.jarves.mh.ui.agy.AgyCloudActions
import com.jarves.mh.ui.agy.AgyCloudCard
import com.jarves.mh.ui.agy.AgyCloudUi
import com.jarves.mh.ui.engines.ENGINE_MORE_TAG
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.engines.EnginesScreen
import com.jarves.mh.ui.engines.engineCheckIsStale
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * OUTLAW 0.2.2 n°3 (Guest's screenshot of Moteurs › Antigravity): the engine page opens on its version — « Version 1.4.12 ·
 * À jour », or an emerald « Mettre à jour » with « 1.4.12 → 1.5.0 » — « Vérifier » when the last check is old, « Revenir à la
 * version précédente » under ⋯, ONE top bar, no raw model id, and « Ajouter ma clé » instead of a sentence about the Coffre.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022dEnginePageTest {
    @get:Rule val compose = createComposeRule()

    private val installed = mapOf(AgentKind.ANTIGRAVITY to "1.4.12")

    private fun screen(
        state: AppUiState,
        onUpdate: (AgentKind) -> Unit = {},
        onCheck: () -> Unit = {},
        onRollback: (AgentKind) -> Unit = {},
    ) {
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
                    onUpdateAgent = onUpdate,
                    onCheckAgentUpdates = onCheck,
                    onRollbackAgent = onRollback,
                    initialEngine = EngineId.ANTIGRAVITY,
                    initiallyOpen = true,
                    onBack = {},
                )
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun aRecentCheckSaysUpToDate() {
        screen(readyState(false).copy(installedAgentVersions = installed, agentUpdatesCheckedAt = System.currentTimeMillis()))
        compose.onNodeWithText("1.4.12", substring = true).assertIsDisplayed()
        compose.onNodeWithText("À jour", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("Vérifier").assertCountEquals(0)
    }

    @Test fun anOldCheckOffersVerifier() {
        var checks = 0
        screen(readyState(false).copy(installedAgentVersions = installed), onCheck = { checks++ })
        compose.onNodeWithText("Vérifier").assertIsDisplayed().performClick()
        assertEquals(1, checks)
        compose.onAllNodesWithText("À jour", substring = true).assertCountEquals(0)
    }

    @Test fun anUpdateShowsBothNumbersAndOneEmeraldButton() {
        var updated: AgentKind? = null
        screen(
            readyState(false).copy(
                installedAgentVersions = installed,
                agentUpdates = mapOf(AgentKind.ANTIGRAVITY to AgentUpdateInfo("1.4.12", "1.5.0")),
                agentUpdatesCheckedAt = System.currentTimeMillis(),
            ),
            onUpdate = { updated = it },
        )
        compose.onNodeWithText("1.5.0", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Mettre à jour").assertIsDisplayed().performClick()
        assertEquals(AgentKind.ANTIGRAVITY, updated)
    }

    @Test fun thePreviousVersionLivesUnderTheMoreMenu() {
        var back: AgentKind? = null
        screen(readyState(false).copy(installedAgentVersions = installed, agentRollbacks = setOf(AgentKind.ANTIGRAVITY)), onRollback = { back = it })
        compose.onAllNodesWithText("Revenir à la version précédente").assertCountEquals(0)
        compose.onNodeWithTag(ENGINE_MORE_TAG).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        compose.onNodeWithText("Revenir à la version précédente").performClick()
        assertEquals(AgentKind.ANTIGRAVITY, back)
    }

    @Test fun oneTopBarOnTheEnginePage() {
        screen(readyState(false).copy(installedAgentVersions = installed))
        compose.onAllNodesWithText("Retour").assertCountEquals(0)
        compose.onNodeWithText("Moteurs", substring = true).assertIsDisplayed()
    }

    @Test fun staleMeansNeverOrOverADay() {
        val now = 10L * 86_400_000L
        assertTrue(engineCheckIsStale(null, now))
        assertTrue(engineCheckIsStale(now - 86_400_001L, now))
        assertFalse(engineCheckIsStale(now - 3_600_000L, now))
    }

    @Test fun noKeyIsAButtonNotASentenceAboutTheCoffre() {
        var opened = 0
        compose.setContent { ScreenshotFrame(false) { AgyCloudCard(AgyCloudUi(hasKey = false), AgyCloudActions(), onAddKey = { opened++ }) } }
        compose.onNodeWithText("Ajouter ma clé").assertIsDisplayed().performClick()
        assertEquals(1, opened)
        compose.onAllNodesWithText("Coffre", substring = true).assertCountEquals(0)
    }

    @Test fun theModelRowShowsNoRawModelId() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val src = File(main, "java/com/jarves/mh/ui/engines/AntigravityEngineSection.kt").readText()
        assertFalse("raw model id under its name", src.contains("FontFamily.Monospace"))
    }
}
