package com.jarves.mh.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.design.SettingsFilter
import com.jarves.mh.ui.settings.SETTINGS_SEARCH_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 2.1 finesse (Guest's steer 15:54Z, ChatGPT's « Rechercher dans les paramètres »): Réglages has a search pinned at its
 * foot; typing filters the rows (accents and case ignored), the section titles step aside, and a query that matches
 * nothing says « Aucun résultat ».
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class FinesseSettingsSearchTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    /** Every visible word: text nodes and the labels of controls drawn without text (the theme previews). */
    private fun texts(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { n -> n.config[SemanticsProperties.Text].map { it.text } } +
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription), useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap { n -> n.config[SemanticsProperties.ContentDescription] }

    @Test fun matchingIgnoresCaseAndAccents() {
        val f = SettingsFilter("ecran")
        assertTrue(f.matches("Écran verrouillé", null))
        assertTrue(f.matches("Apparence", "Thème, écran"))
        assertFalse(f.matches("Coffre", "Tes clés"))
        assertTrue("Hindi and Arabic fold the same way on both sides", SettingsFilter("भाषा").matches("ऐप की भाषा", null))
        assertTrue("a blank query matches everything", SettingsFilter("  ").matches("Coffre", null))
        assertFalse(SettingsFilter("  ").active)
    }

    private fun settings() = compose.setContent {
        ScreenshotFrame(true) {
            SettingsScreen(
                state = readyState(true),
                onSaveProvider = { _, _ -> },
                onDiscoverModels = { _, _ -> error("unused") },
                onValidateProvider = { _, _, _ -> error("unused") },
                onSetThemeMode = {},
                onPing = {},
                onClearTerminal = {},
                getSavedApiKey = { "" },
                getSavedApiKeys = { emptyList() },
                onAddApiKey = { _, _, _ -> emptyList() },
                onActivateApiKey = { _, _ -> emptyList() },
                onRemoveApiKey = { _, _ -> emptyList() },
            )
        }
    }

    private val ctx get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun str(id: Int) = ctx.getString(id)

    @Test fun typingFiltersTheRows() {
        settings()
        compose.waitForIdle()
        val field = compose.onAllNodes(hasTestTag(SETTINGS_SEARCH_TAG), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals("one search field at the foot", 1, field.size)
        // The field itself is a 48 dp target (A11yAudit flagged an 18 dp one).
        assertTrue("search field ${field.single().size.height / 2f} dp tall ≥ 48", field.single().size.height / 2f >= 47.5f)
        val tools = str(com.jarves.mh.R.string.settings_tools)
        val light = str(com.jarves.mh.R.string.theme_light)
        val before = texts()
        assertTrue("the tools row is on screen first: $before", before.contains(tools))
        // Critic R1 M2: « Aucun résultat » never flashes above matching rows while the new query's rows register.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(SETTINGS_SEARCH_TAG, useUnmergedTree = true).performTextInput("langue")
        repeat(4) {
            compose.mainClock.advanceTimeByFrame()
            assertFalse("no « Aucun résultat » flash on frame $it: ${texts()}", texts().contains("Aucun résultat"))
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val shown = texts()
        assertTrue("the language row stays: $shown", shown.any { it.contains("Langue") })
        assertFalse("other rows step aside: $shown", shown.contains(tools))
        // Critic R1 M1: the controls that are not rows (theme picker, text size, glass) and the footnote step aside too.
        assertFalse("the theme picker steps aside: $shown", shown.contains(light))
        assertFalse("the text-size slider steps aside: $shown", shown.contains(str(com.jarves.mh.R.string.d6_st_text_size)))
        assertFalse("the identity steps aside: $shown", shown.contains("Outlaw"))
        assertFalse(shown.contains("Aucun résultat"))
    }

    @Test fun aControlIsFoundByItsOwnWords() {
        settings()
        compose.waitForIdle()
        compose.onNodeWithTag(SETTINGS_SEARCH_TAG, useUnmergedTree = true).performTextInput("taille")
        compose.waitForIdle()
        val shown = texts()
        assertTrue("« taille » finds the text-size slider: $shown", shown.contains(str(com.jarves.mh.R.string.d6_st_text_size)))
        assertFalse(shown.contains("Aucun résultat"))
    }

    @Test fun aQueryWithNoMatchSaysSo() {
        settings()
        compose.waitForIdle()
        compose.onNodeWithTag(SETTINGS_SEARCH_TAG, useUnmergedTree = true).performTextInput("zzqx")
        compose.waitForIdle()
        val shown = texts()
        assertTrue(shown.contains("Aucun résultat"))
        // Nothing else of the page is left under it (rows, controls, footnote), only the field and its hint-free text.
        listOf(com.jarves.mh.R.string.settings_tools, com.jarves.mh.R.string.theme_light, com.jarves.mh.R.string.d6_st_text_size)
            .forEach { assertFalse("« ${str(it)} » steps aside: $shown", shown.contains(str(it))) }
    }
}
