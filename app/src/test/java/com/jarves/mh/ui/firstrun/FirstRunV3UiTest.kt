package com.jarves.mh.ui.firstrun

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Onboarding V3 screens, behaviour (Guest 2026-10-26 11:27Z « il est confus »): one primary action on Bienvenue,
 * « Continuer » only once the AI choice can work, « Je verrai plus tard » always, the Ubuntu error names its reason and
 * offers « Réessayer », a running install offers « Continuer en arrière-plan ».
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class FirstRunV3UiTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val mb = 1_048_576L

    @Test fun welcomeIsOneButtonAndAQuietLanguageLink() {
        var started = 0
        compose.setContent { ScreenshotFrame(dark = true) { FirstRunWelcome("fr", {}, { started++ }) } }
        compose.onNodeWithText("Commencer").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, started)
        compose.onNodeWithText("Français").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag(ONB3_WELCOME_TAG).assertExists()
        // No jargon on the first screen.
        listOf("MCP", "PRoot", "ACP", "moteur").forEach { word ->
            assertTrue(word, compose.onAllNodesWithText(word, substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
        }
    }

    @Test fun continueWaitsForAWorkingChoiceAndLaterIsAlwaysThere() {
        var path by mutableStateOf(AiPath.KEY)
        var key by mutableStateOf("")
        var continued = 0
        var later = 0
        compose.setContent {
            ScreenshotFrame(dark = false) {
                FirstRunAiChoice(
                    path = path, onPath = { path = it }, key = key, onKey = { key = it },
                    detectedProvider = FirstRunKeys.kindFor(key)?.let(FirstRunKeys::brand),
                    account = FirstRunAccount.CLAUDE, onAccount = {}, onContinue = { continued++ }, onLater = { later++ }, onBack = {},
                )
            }
        }
        compose.onNodeWithText("Continuer").assertIsNotEnabled()
        compose.onNodeWithTag(ONB3_KEY_FIELD_TAG).performTextInput("sk-proj-" + "c".repeat(40))
        compose.onNodeWithText("Continuer").assertIsNotEnabled()
        compose.onNodeWithText("Ce n’est pas une clé", substring = true).assertExists()
        key = ""
        compose.onNodeWithTag(ONB3_KEY_FIELD_TAG).performTextInput("sk-ant-api03-" + "a".repeat(40))
        compose.onNodeWithText("Clé Anthropic reconnue").assertExists()
        compose.onNodeWithText("Continuer").assertIsEnabled().performClick()
        assertEquals(1, continued)
        compose.onNodeWithText("Me connecter avec un compte").performClick()
        assertEquals(AiPath.ACCOUNT, path)
        compose.onNodeWithText("Continuer").assertIsEnabled()
        compose.onNodeWithText("Je verrai plus tard").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, later)
    }

    // Round 2 (critic CRITIC_ONB_R1 M2): this test asserted the raw reason on screen (« disque plein »); the raw words
    // now sit behind « Détails » and the screen names the cause in plain words. Stricter, not looser.
    @Test fun ubuntuErrorNamesTheReasonAndRetries() {
        var retried = 0
        compose.setContent {
            ScreenshotFrame(dark = true) {
                FirstRunUbuntu(RuntimeDownloadUi(DownloadPhase.INTERRUPTED, 120 * mb, 212 * mb, 0.15f), Onb3Space(3_000 * mb, 212 * mb), "disque plein", false, { retried++ }, {}, {}, {})
            }
        }
        compose.onNodeWithText("L’installation s’est arrêtée").assertExists()
        compose.onNodeWithText("Un problème inattendu", substring = true).assertExists()
        assertTrue(compose.onAllNodesWithText("disque plein", substring = true).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("Réessayer").performClick()
        assertEquals(1, retried)
    }

    @Test fun ubuntuErrorIsPlainWordsAndTheRawTextOnlyBehindDetails() {
        val raw = "java.io.IOException: write failed: ENOSPC (No space left on device)"
        compose.setContent {
            ScreenshotFrame(dark = true) {
                FirstRunUbuntu(RuntimeDownloadUi(DownloadPhase.INTERRUPTED, 120 * mb, 212 * mb, 0.15f), Onb3Space(120 * mb, 212 * mb), raw, false, {}, {}, {}, {})
            }
        }
        // Critic R2-S4: a raw ENOSPC carries no sizes; the screen says the need it checks (4 × 212 Mo) beside what is free.
        compose.onNodeWithText("Pas assez de place\u00A0: il faut", substring = true).assertExists()
        compose.onNodeWithText("il reste 120", substring = true).assertExists()
        listOf("Raison", "ENOSPC", "IOException").forEach { word ->
            assertTrue(word, compose.onAllNodesWithText(word, substring = true).fetchSemanticsNodes().isEmpty())
        }
        compose.onNodeWithText("Détails").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag(ONB3_ERROR_RAW_TAG).assertTextEquals(raw)
        compose.onNodeWithText("Copier").assertHeightIsAtLeast(48.dp).performClick()
        val clip = ApplicationProvider.getApplicationContext<Context>().getSystemService(ClipboardManager::class.java).primaryClip
        assertEquals(raw, clip?.getItemAt(0)?.text?.toString())
        compose.onNodeWithText("Copié").assertExists()
    }

    @Test fun runtimeSentencesForPeopleShowAsTheyAreWithoutDetails() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val noSpace = ctx.getString(com.jarves.mh.R.string.rt_install_no_space, 410, 120)
        compose.setContent {
            ScreenshotFrame(dark = true) {
                FirstRunUbuntu(RuntimeDownloadUi(DownloadPhase.INTERRUPTED, 0L, 212 * mb, 0f), Onb3Space(120 * mb, 212 * mb), noSpace, false, {}, {}, {}, {})
            }
        }
        // The sizes the runtime measured, in the screen's own sentence (« il faut 410 Mo, il reste 120 Mo »).
        compose.onNodeWithText("il faut 410", substring = true).assertExists()
        assertTrue(compose.onAllNodesWithText("Détails").fetchSemanticsNodes().isEmpty())
    }

    @Test fun keyFieldPastesShowsAndHidesAndHelpsFindAKey() {
        var key by mutableStateOf("")
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("k", "  sk-or-v1-abc  "))
        compose.setContent {
            ScreenshotFrame(dark = false) {
                FirstRunAiChoice(
                    path = AiPath.KEY, onPath = {}, key = key, onKey = { key = it }, detectedProvider = null,
                    account = FirstRunAccount.CLAUDE, onAccount = {}, onContinue = {}, onLater = {}, onBack = {},
                )
            }
        }
        compose.onNodeWithText("Coller").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals("sk-or-v1-abc", key)
        compose.onNodeWithContentDescription("Afficher la clé").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithContentDescription("Masquer la clé").assertExists()
        compose.onNodeWithText("Où trouver une clé\u00A0?").assertHeightIsAtLeast(48.dp).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("console.anthropic.com", substring = true).assertExists()
        compose.onNodeWithText("openrouter.ai/keys", substring = true).assertExists()
    }

    @Test fun accountChipsAreBothChoicesWithACheckOnTheChosenOne() {
        var account by mutableStateOf(FirstRunAccount.CLAUDE)
        compose.setContent {
            ScreenshotFrame(dark = true) {
                FirstRunAiChoice(
                    path = AiPath.ACCOUNT, onPath = {}, key = "", onKey = {}, detectedProvider = null,
                    account = account, onAccount = { account = it }, onContinue = {}, onLater = {}, onBack = {},
                )
            }
        }
        listOf("Claude", "Google").forEach { compose.onNode(hasText(it) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton), useUnmergedTree = false).assertHeightIsAtLeast(48.dp) }
        compose.onNode(hasText("Claude") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).assertIsSelected()
        assertEquals(1, compose.onAllNodesWithTag(ONB3_CHIP_CHECK_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithText("Google").performClick()
        assertEquals(FirstRunAccount.GOOGLE, account)
        compose.onNode(hasText("Google") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).assertIsSelected()
        assertEquals(1, compose.onAllNodesWithTag(ONB3_CHIP_CHECK_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun stepDotsSayWhereYouAre() {
        compose.setContent {
            ScreenshotFrame(dark = true) {
                FirstRunAiChoice(AiPath.KEY, {}, "", {}, null, FirstRunAccount.CLAUDE, {}, {}, {}, {})
            }
        }
        compose.onNodeWithContentDescription("Étape 2 sur 3").assertExists()
    }

    @Test fun runningInstallOffersBackgroundAndShowsSizeAndProgress() {
        var background = 0
        compose.setContent {
            ScreenshotFrame(dark = true) {
                FirstRunUbuntu(RuntimeDownloadUi(DownloadPhase.DOWNLOADING, 88 * mb, 212 * mb, 0.41f), Onb3Space(3_000 * mb, 212 * mb), null, false, {}, { background++ }, {}, null)
            }
        }
        compose.onNodeWithText("Continuer en arrière-plan").performClick()
        assertEquals(1, background)
        compose.onNodeWithText("Mettre en pause").assertExists()
        // No back while a download runs (it would read as « cancel »).
        assertTrue(compose.onAllNodesWithText("Retour").fetchSemanticsNodes().isEmpty())
    }

    @Test fun ubuntuStartShowsSizeAndFreeSpaceBeforeAnythingDownloads() {
        compose.setContent {
            ScreenshotFrame(dark = false) {
                FirstRunUbuntu(RuntimeDownloadUi(DownloadPhase.NOT_STARTED), Onb3Space(3_000 * mb, 212 * mb), null, false, {}, {}, {}, {})
            }
        }
        compose.onNodeWithText("à télécharger", substring = true).assertExists()
        compose.onNodeWithText("libres sur ce téléphone", substring = true).assertExists()
        compose.onNodeWithText("Installer (", substring = true).assertExists()
        compose.onNodeWithText("Retour").assertExists()
    }

    @Test fun launchViewHasNoTextUntilTheWaitIsLong() {
        compose.setContent { ScreenshotFrame(dark = true) { FirstRunLaunch() } }
        compose.onNodeWithTag(ONB3_LAUNCH_TAG).assertExists()
        assertTrue(compose.onAllNodesWithText("Démarrage", substring = true).fetchSemanticsNodes().isEmpty())
    }
}
