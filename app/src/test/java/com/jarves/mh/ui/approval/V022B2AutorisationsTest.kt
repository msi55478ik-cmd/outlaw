package com.jarves.mh.ui.approval

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.hooks.ApprovalHistory
import com.jarves.mh.hooks.ApprovalHistory.Outcome
import com.jarves.mh.ui.ScreenshotFrame
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.2 B2 item 2 (Top 20 n°4, Hark): an agent's « Autorisations » — revoke each « Toujours », recently blocked, history. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022B2AutorisationsTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val day = 24L * 3600 * 1000
    private val now = 1_800_000_000_000L

    @Test fun theRecordKeepsAnswersPerAgentAndBlockedSkipsWhatWasAllowedSince() {
        val dir = Files.createTempDirectory("hist").toFile()
        ApprovalHistory.record(dir, ApprovalHistory.Entry(now - 5 * day, "jules", "Installer lodash ?", Outcome.ALLOWED))
        ApprovalHistory.record(dir, ApprovalHistory.Entry(now - 2 * day, "jules", "Envoyer un e-mail à lea@example.com ?", Outcome.REFUSED))
        ApprovalHistory.record(dir, ApprovalHistory.Entry(now - 3 * day, "jules", "Pousser sur GitHub ?", Outcome.EXPIRED))
        ApprovalHistory.record(dir, ApprovalHistory.Entry(now - 1 * day, "jules", "Pousser sur GitHub ?", Outcome.ALLOWED))
        ApprovalHistory.record(dir, ApprovalHistory.Entry(now - 1 * day, "nova", "Supprimer notes.txt ?", Outcome.REFUSED))
        ApprovalHistory.record(dir, ApprovalHistory.Entry(now - 9 * day, "jules", "Lancer make deploy ?", Outcome.REFUSED))
        val jules = ApprovalHistory.recent(dir, "jules")
        assertEquals(5, jules.size)
        assertEquals("newest first", "Pousser sur GitHub ?", jules.first().what)
        assertEquals(listOf("Envoyer un e-mail à lea@example.com ?"), ApprovalHistory.blocked(jules, now).map { it.what })
    }

    @Test fun switchesRevokeAndRetryOnlyWhenTheCallerCan() {
        val revoked = mutableListOf<String>()
        val retried = mutableListOf<String>()
        val history = listOf(
            ApprovalHistory.Entry(now - 2 * day, "jules", "Envoyer un e-mail à lea@example.com ?", Outcome.REFUSED),
            ApprovalHistory.Entry(now - 5 * day, "jules", "Installer lodash ?", Outcome.ALLOWED),
        )
        compose.setContent {
            ScreenshotFrame(false) {
                AutorisationsSections(listOf("npm test" to 6), history, now, onRevoke = { revoked += it }, onAllowRetry = { retried += it.what })
            }
        }
        compose.onNodeWithText("Toujours autorisé").assertIsDisplayed()
        compose.onNodeWithText("Récemment bloqué").assertIsDisplayed()
        compose.onNodeWithText("Historique").assertIsDisplayed()
        compose.onNodeWithText("Autorisé", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(AUTORISATIONS_RETRY_TAG).performClick()
        assertEquals(listOf("Envoyer un e-mail à lea@example.com ?"), retried)
        compose.onNodeWithText("npm test", substring = true, useUnmergedTree = true).assertIsDisplayed()
        assertTrue(compose.onAllNodesWithTag(AUTORISATIONS_HISTORY_TAG).fetchSemanticsNodes().size == 2)
    }

    @Test fun noRetryButtonWithoutARetryPath() {
        val history = listOf(ApprovalHistory.Entry(now - day, "jules", "Pousser sur GitHub ?", Outcome.REFUSED))
        compose.setContent { ScreenshotFrame(false) { AutorisationsSections(emptyList(), history, now, onRevoke = {}, onAllowRetry = null) } }
        compose.onNodeWithTag(AUTORISATIONS_RETRY_TAG).assertDoesNotExist()
    }
}
