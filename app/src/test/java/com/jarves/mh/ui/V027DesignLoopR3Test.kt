package com.jarves.mh.ui

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Design loop round 3 (judge r2; Guest Nov 9 « tant que tout n'est pas parfait il reprend »). Each test pins one flaw the
 * judge saw, and fails on the code it was seen on (aafef9790).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V027DesignLoopR3Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun nodes(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()

    /** Judge r2 (agent chat): « Lit un fichier… », « lance les tests… » are the tools' actions — machinery in the thread. */
    @Test fun theLiveWordsNeverNameAFileACommandOrTests() {
        val machine = Regex("(?i)fichier|commande|tests?\\b|file|command|running tests")
        com.jarves.mh.ui.v022.LiveStatus.Step.values().forEach { step ->
            val words = ctx.getString(com.jarves.mh.ui.v022.LiveStatus.label(step))
            assertFalse("$step: « $words »", machine.containsMatchIn(words))
        }
    }

    /** Judges r1 + r2 (approval, RTL): a French question keeps « ? » at its end in an Arabic UI; French takes its space. */
    @Test fun aQuestionTakesTheMarkOfItsOwnWords() {
        assertEquals("Installer ffmpeg dans le projet?", asQuestion("Installer ffmpeg dans le projet", "ar"))
        assertEquals("Installer ffmpeg dans le projet\u00A0?", asQuestion("Installer ffmpeg dans le projet", "fr"))
        assertEquals("ثبّت ffmpeg؟", asQuestion("ثبّت ffmpeg", "fr"))
    }

    /** Judge r2 (room): « 👍 Approuvé » — a colour emoji as a status in the chrome. A quiet Lucide check instead. */
    @Test fun anAnsweredGoAheadIsAQuietMarkNotAnEmoji() {
        val gate = com.jarves.mh.outlaw.agents.BuzzGates.Gate(action = "Publier la bêta 0.2.5 sur le site", kind = com.jarves.mh.outlaw.agents.BuzzGates.kindOf("Publier la bêta 0.2.5 sur le site"))
        compose.setContent { ScreenshotFrame(false) { com.jarves.mh.ui.buzz.GateCard(gate, com.jarves.mh.outlaw.agents.BuzzGates.Decision.APPROVED, null) } }
        compose.waitForIdle()
        assertEquals(1, nodes(com.jarves.mh.ui.buzz.GATE_DONE_ICON_TAG).size)
        assertTrue("no 👍 in the row", compose.onAllNodes(hasText("👍", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    /** Judge r2 (welcome): 204 dp of nothing above « Commencer », the block stuck at the top. It sits mid-way in the space. */
    @Test fun theWelcomeBlockSitsInTheMiddleOfItsSpace() {
        compose.setContent { ScreenshotFrame(false) { com.jarves.mh.ui.firstrun.FirstRunWelcome("fr", {}, {}) } }
        compose.waitForIdle()
        val title = compose.onAllNodes(hasText(ctx.getString(com.jarves.mh.R.string.onb3_welcome_title)), useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot
        val root = compose.onAllNodes(hasTestTag(com.jarves.mh.ui.firstrun.ONB3_WELCOME_TAG), useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot
        val dp = ctx.resources.displayMetrics.density
        assertTrue("the title is below the top third (top ${title.top / dp} dp of ${root.height / dp})", title.top > root.height * 0.25f)
    }
}
