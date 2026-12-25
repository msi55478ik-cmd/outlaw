package com.jarves.mh.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.jarves.mh.atelier.AtelierStore
import com.jarves.mh.atelier.DesignTokens
import com.jarves.mh.atelier.FontChoice
import com.jarves.mh.atelier.SpacingDensity
import com.jarves.mh.atelier.StudioLogs
import com.jarves.mh.ui.atelier.AtelierCardUi
import com.jarves.mh.ui.atelier.AtelierChangeCard
import com.jarves.mh.ui.atelier.AtelierHistoryScreen
import com.jarves.mh.ui.atelier.AtelierHistoryUi
import com.jarves.mh.ui.atelier.StudioFileScreen
import com.jarves.mh.ui.atelier.StudioLogCard
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.SecondaryButton
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.AtelierTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.After
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Outlaw Studio (Atelier level 1): a design-token change applied live (the same screen before / after), the chat card
 * « Changement appliqué · Annuler », the Studio history opened from the menu’s Studio sheet (files + history), a
 * live long-task log, and one Studio file.
 */
abstract class AtelierShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private val t0 = 1_761_300_000_000L
    private val theme = AtelierStore.Change(4, t0 + 240_000, "agent:antigravity", "set", "Accent bleu nuit, coins plus ronds", "theme.json", null, "{}", null)
    private val changes = listOf(
        theme,
        AtelierStore.Change(3, t0 + 180_000, "person", "undo", "Annuler : 60 étapes au plus", "loop.json", null, null, 2),
        AtelierStore.Change(2, t0 + 120_000, "agent:outlaw", "set", "60 étapes au plus", "loop.json", null, "{}", null),
        AtelierStore.Change(1, t0 + 60_000, "agent:antigravity", "set", "Prompt Gemini plus bref", "prompts/gemini.md", null, "x", null),
        AtelierStore.Change(0, t0, "system", "factory", "Atelier d’origine", "*", null, null, null),
    )
    private val applied = DesignTokens(
        darkColors = mapOf("accent" to 0xFF60A5FAL, "primary" to 0xFF60A5FAL, "onPrimary" to 0xFF0B1220L, "accentText" to 0xFF93C5FDL),
        lightColors = mapOf("accent" to 0xFF1D4ED8L, "primary" to 0xFF1D4ED8L, "onPrimary" to 0xFFFFFFFFL, "accentText" to 0xFF1D4ED8L),
        fontScale = 1.1f,
        fontFamily = FontChoice.SERIF,
        radiusScale = 1.8f,
        density = SpacingDensity.COMFORTABLE,
    )

    @After fun resetTokens() { AtelierTheme.active = DesignTokens.DEFAULT }

    @Composable private fun Sample() {
        Column(Modifier.padding(Space.s4), verticalArrangement = Arrangement.spacedBy(Space.s3)) {
            AtelierChangeCard(AtelierCardUi(theme, undone = false), onUndo = {})
            PrimaryButton("Envoyer", onClick = {})
            SecondaryButton("Revenir à cette version", onClick = {})
        }
    }

    /** The golden pair: the same screen with the shipped tokens, then with a token change applied (no restart). */
    @Test fun tokensDefault() = shot("${prefix}_atelier_tokens_default", dark) { Sample() }

    @Test fun tokensApplied() {
        AtelierTheme.active = applied
        shot("${prefix}_atelier_tokens_applied", dark) { Sample() }
    }

    @Test fun card() = shot("${prefix}_atelier_card", dark) {
        Column(Modifier.padding(Space.s4)) { AtelierChangeCard(AtelierCardUi(theme, undone = false), onUndo = {}) }
    }

    @Test fun cardUndone() = shot("${prefix}_atelier_card_undone", dark) {
        Column(Modifier.padding(Space.s4)) { AtelierChangeCard(AtelierCardUi(theme, undone = true), onUndo = {}) }
    }

    @Test fun history() = shot("${prefix}_atelier_history", dark) {
        AtelierHistoryScreen(
            AtelierHistoryUi(
                changes, current = 4, timeLabel = { "${20 + (it - t0) / 60_000} oct." },
                files = linkedMapOf("theme.json" to "{}", "loop.json" to "{}", "prompts/gemini.md" to "x", "prompts/claude.md" to "y"),
                modified = setOf("theme.json", "prompts/gemini.md"),
            ),
            onBack = {}, onRevert = {},
        )
    }

    /** 2.2 (Guest 11:26): no button under each row — a tap opens the version's sheet, which carries « Revenir à cette version ». */
    @Test fun historyRowOpensItsSheet() {
        compose.setContent {
            ScreenshotFrame(dark, true) {
                AtelierHistoryScreen(AtelierHistoryUi(changes, current = 4, timeLabel = { "24 oct." }), onBack = {}, onRevert = {})
            }
        }
        compose.onAllNodesWithText("Revenir à cette version").assertCountEquals(0)
        compose.onNodeWithText("Gemini").assertExists()  // no version number on screen (ca6ddb05, Guest « Enlève le numéro de version partout »)
        compose.onNodeWithTag("atelier-current-check", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("atelier-version-1").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("atelier-version-text", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("atelier-revert-1", useUnmergedTree = true).assertExists()
    }

    @Test fun liveLog() = shot("${prefix}_studio_log", dark) {
        Column(Modifier.padding(Space.s4), verticalArrangement = Arrangement.spacedBy(Space.s3)) {
            StudioLogCard(StudioLogs.LiveLog("build", listOf("> Task :app:compileOnlineDebugKotlin", "> Task :app:mergeOnlineDebugResources", "> Task :app:packageOnlineDebug"), 4096, t0, null))
            StudioLogCard(StudioLogs.LiveLog("tests", listOf("412 tests completed, 0 failed", "BUILD SUCCESSFUL in 3m 12s"), 2048, t0, 0))
        }
    }

    @Test fun file() = shot("${prefix}_studio_file", dark) {
        StudioFileScreen("loop.json", "{\n  \"schema\": 1,\n  \"maxSteps\": 60,\n  \"retries\": 3,\n  \"tools\": {\n    \"deny\": [],\n    \"ask\": [\"web_fetch\"]\n  }\n}\n", onBack = {})
    }
}

@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-xhdpi")
class AtelierShotsFrLight : AtelierShots("fr_light", false)

@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class AtelierShotsFrDark : AtelierShots("fr_dark", true)
