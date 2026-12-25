package com.jarves.mh.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.poste.PosteComposer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Outlaw 0.1.1 (Guest's phone test 2026-10-31, capture 175740: three words a line next to « + ✋ 🎤 ↑ »). Once the text
 * runs past one line, it takes the capsule's whole width on top and the buttons move to a second row under it, inside the
 * same capsule (ChatGPT / Claude). Cleared, the composer is one slim row again. RED on fee097c7.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Outlaw011ComposerTwoRowsTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private fun bounds(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().single().boundsInRoot
    private fun editable() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText), useUnmergedTree = true)

    @Test fun aLongMessageTakesTheWholeWidth_andTheButtonsGoUnder() {
        compose.setContent { ScreenshotFrame(false) { PosteComposer("outlaw-web", { true }) } }
        compose.waitForIdle()
        val composer = bounds(OBSIDIAN_COMPOSER_TAG)
        val plus = bounds(COMPOSER_PLUS_TAG)
        val narrow = bounds(COMPOSER_FIELD_TAG)
        assertTrue("one row: the field sits beside « + »", narrow.left >= plus.right - 1f)
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText), useUnmergedTree = true)
            .performTextInput("Ajoute une page panier avec le total, les quantités modifiables et un bouton pour payer avec Wave")
        compose.waitForIdle()
        assertEquals("two rows", 1, compose.onAllNodes(hasTestTag(COMPOSER_TWO_ROWS_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        val field = bounds(COMPOSER_FIELD_TAG)
        val plusNow = bounds(COMPOSER_PLUS_TAG)
        assertTrue("the text takes (almost) the whole capsule: ${field.width} of ${composer.width}", field.width >= composer.width * 0.82f)
        assertTrue("« + » sits under the text", plusNow.top >= field.bottom - 1f)
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText), useUnmergedTree = true).performTextClearance()
        compose.waitForIdle()
        assertEquals("cleared: one row again", 0, compose.onAllNodes(hasTestTag(COMPOSER_TWO_ROWS_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        assertTrue(editable().fetchSemanticsNodes().isNotEmpty())
    }
}
