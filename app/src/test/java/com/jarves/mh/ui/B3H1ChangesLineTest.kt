package com.jarves.mh.ui

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.FileDecision
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnFileChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Hotfix beta 3.1 (Guest 27 Oct): a turn's changed files are ONE small line, « 1 fichier modifié +16 · Annuler »;
 * « Annuler » is the old « Tout défaire » (revert of every file), then the line reads « Annulé ». No card, no « Tout
 * garder », no « Appliqué · à valider ». TurnChangesLine does not exist on 7e937c75.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class B3H1ChangesLineTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private val reverts = mutableListOf<Pair<String, String?>>()
    private val actions = TurnChangeActions({ _, _ -> }, { m, p -> reverts += m to p }, { _, _ -> }, { _, _ -> emptyList() })

    private fun file(path: String, decision: FileDecision = FileDecision.PENDING) =
        TurnFileChange(path, FileChangeKind.MODIFIED, 16, 0, "a", "b", decision = decision)

    private fun show(vararg files: TurnFileChange) {
        compose.setContent {
            ScreenshotFrame(true) { androidx.compose.foundation.layout.Column { TurnChangesLine("m1", TurnChanges("cp1", "cp1b", AgyMode.REVIEW, files.toList()), actions) } }
        }
        compose.waitForIdle()
    }

    private fun count(text: String) = compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().size

    @Test fun oneFileReadsSingular() {
        show(file(".agents/hooks.json"))
        assertEquals(1, count("1 fichier modifié"))
        assertEquals(1, count("Annuler"))
        assertEquals(1, count("+16"))
        listOf("Tout garder", "Tout défaire", "Appliqué", "à valider", "déjà modifiés").forEach { assertEquals("« $it »", 0, count(it)) }
    }

    @Test fun threeFilesReadPlural() {
        show(file("a.ts"), file("b.ts"), file("c.ts"))
        assertEquals(1, count("3 fichiers modifiés"))
    }

    @Test fun annulerUndoesEveryFileOfTheTurn() {
        show(file("a.ts"), file("b.ts"))
        compose.onNode(hasTestTag(TURN_CHANGES_UNDO_TAG), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(listOf("m1" to null), reverts)
    }

    @Test fun undoneReadsAnnule() {
        show(file("a.ts", FileDecision.REVERTED))
        assertEquals(1, count("Annulé"))
        assertEquals(0, compose.onAllNodes(hasTestTag(TURN_CHANGES_UNDO_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun itIsALineNotACard() {
        show(file("a.ts"), file("b.ts"))
        val line = compose.onNode(hasTestTag(TURN_CHANGES_LINE_TAG), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val undo = compose.onNode(hasTestTag(TURN_CHANGES_UNDO_TAG), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val density = compose.density.density
        assertTrue("one line tall (${line.height / density} dp)", line.height / density <= 56f)
        assertTrue("« Annuler » is a 48 dp target", undo.height / density >= 47.5f && undo.width / density >= 47.5f)
        assertTrue("starts inside its frame", line.left >= 0f)
    }
}
