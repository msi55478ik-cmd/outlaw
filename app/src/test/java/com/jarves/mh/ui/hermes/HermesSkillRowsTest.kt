package com.jarves.mh.ui.hermes

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * F4 (audit B #43, steer 4): a skill row opens the skill (it had no onClick), the sheet edits and asks before deleting,
 * and « N utilisations » follows the plural rules (« 1 utilisations » before).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-xhdpi")
class HermesSkillRowsTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun aSkillRowOpensThatSkill() {
        val opened = mutableListOf<String>()
        compose.setContent { ScreenshotFrame(dark = false) { HermesScreen(hermesFixture(full = false), onBack = {}, onOpenSkill = { opened += it }) } }
        compose.onNodeWithTag("hm_skill_revue-pr").performClick()
        compose.waitForIdle()
        assertEquals(listOf("revue-pr"), opened)
    }

    @Test fun theSkillSheetSavesAndAsksBeforeDeleting() {
        var saved = 0
        var askedDelete = 0
        compose.setContent {
            ScreenshotFrame(dark = false) {
                HermesScreen(hermesFixture(full = false), sheet = HermesSheet.Skill("revue-pr", "Relire."), onBack = {},
                    onSave = { saved++ }, onDeleteSkill = { askedDelete++ })
            }
        }
        compose.onNodeWithTag("hm_skill_save").performClick()
        compose.onNodeWithTag("hm_skill_delete").performClick()
        compose.waitForIdle()
        assertEquals(1, saved)
        assertEquals(1, askedDelete)
    }

    @Test fun theDeleteQuestionNamesTheSkill() {
        var confirmed = 0
        compose.setContent {
            ScreenshotFrame(dark = false) {
                HermesScreen(hermesFixture(full = false), sheet = HermesSheet.Skill("revue-pr", "Relire.", confirmDelete = true), onBack = {}, onConfirm = { confirmed++ })
            }
        }
        compose.onNodeWithText("Supprimer le skill «\u00a0revue-pr\u00a0»\u00a0?").assertIsDisplayed()
        compose.onNodeWithTag("hm_skill_delete_yes").performClick()
        compose.waitForIdle()
        assertEquals(1, confirmed)
    }

    @Test fun usesFollowThePluralRules() {
        val state = hermesFixture(full = false).copy(skills = listOf(HermesSkillUi("un", "", agentMade = false, uses = 1), HermesSkillUi("deux", "", agentMade = false, uses = 2)))
        compose.setContent { ScreenshotFrame(dark = false) { HermesScreen(state, onBack = {}) } }
        compose.onNodeWithText("1 utilisation").assertIsDisplayed()
        compose.onNodeWithText("2 utilisations").assertIsDisplayed()
    }
}
