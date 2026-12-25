package com.jarves.mh.ui.tools

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.tools.GitPanelState
import com.jarves.mh.tools.GitStatus
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * UXA DS-E #40 (DESIGN_AUDIT #40, fr_*_d6_git_conflict): « Récupérer · 3 » broke onto 2 lines in the Git panel. Renders
 * the real [GitPanelScreen] (3 behind, 2 ahead, French, 360 dp) and checks each sync label is on ONE line with its
 * count as a separate pill. RED on 3f049946.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class UxAGitActionRowRedTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private fun lines(label: String): Int {
        val node = compose.onAllNodesWithText(label, substring = true, useUnmergedTree = true).fetchSemanticsNodes()
            .first { n -> n.config.contains(SemanticsActions.GetTextLayoutResult) }
        val out = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.first().lineCount
    }

    @Test
    fun syncLabelsStayOnOneLineWithACountPill() {
        compose.setContent {
            ScreenshotFrame(false) {
                GitPanelScreen(
                    GitPanelState(status = GitStatus("main", "origin/main", ahead = 2, behind = 3)),
                    onBack = {}, onRefresh = {}, onToggleStaged = {}, onStageAll = {}, onUnstageAll = {}, onOpenDiff = {},
                    onCommit = {}, onPull = {}, onPush = {}, onDismissError = {}, projectName = "boutique-abidjan", now = 0L,
                )
            }
        }
        assertEquals("« Récupérer » must fit on one line", 1, lines("Récupérer"))
        assertEquals("« Envoyer » must fit on one line", 1, lines("Envoyer"))
        assertTrue("the 3 behind must be its own pill", compose.onAllNodesWithText("3", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("the 2 ahead must be its own pill", compose.onAllNodesWithText("2", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }
}
