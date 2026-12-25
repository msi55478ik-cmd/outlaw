package com.jarves.mh.ui.obsidian

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.selfimprove.Proposal
import com.jarves.mh.ui.OutlawSelfImproveUi
import com.jarves.mh.ui.ScreenshotFrame
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Critic F4 S4: the Studio P0 was the UI wiring (each card's button called « Tester maintenant »). Tapping card B's
 * « Tester & appliquer » hands « b » to onTest and never runs the whole queue; the line a tap leaves is shown.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr-w360dp-h1400dp-xhdpi")
class StudioCardTapTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val two = listOf(Proposal("a", "Règle A", mapOf("rules/a.md" to "- a\n")), Proposal("b", "Règle B", mapOf("rules/b.md" to "- b\n")))

    @Test fun tappingCardBTestsBOnly() {
        val tested = mutableListOf<String>()
        var all = 0
        val ui = OutlawSelfImproveUi(loaded = true, off = false, pending = two, onTest = { tested += it }, onTestNow = { all++ })
        compose.setContent { ScreenshotFrame(dark = false) { SelfImproveReviewSheet(ui, onDismiss = {}) } }
        // Card B is the pager's second page: swipe to it, as a person does.
        compose.onNodeWithTag(STUDIO_TEST_TAG + "a", useUnmergedTree = true).performTouchInput { swipeLeft() }
        compose.waitForIdle()
        compose.onNodeWithTag(STUDIO_TEST_TAG + "b", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(listOf("b"), tested)
        assertEquals("the whole queue was not run", 0, all)
    }

    @Test fun theLineATapLeavesIsShown() {
        val ui = OutlawSelfImproveUi(loaded = true, off = true, pending = two, lastResults = listOf("Règle B : auto-amélioration coupée"))
        compose.setContent { ScreenshotFrame(dark = false) { SelfImproveReviewSheet(ui, onDismiss = {}) } }
        compose.onNodeWithText("Règle B : auto-amélioration coupée", useUnmergedTree = true).assertExists()
    }

    @Test fun theAppWiresTheCardToThatCard() {
        val src = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val app = File(src, "com/jarves/mh/ui/PocketDevApp.kt").readText()
        assertTrue("onTest = { ctl.test(it) }" in app)
        val studio = File(src, "com/jarves/mh/ui/obsidian/ObsidianStudio.kt").readText()
        assertTrue("{ ui.onTest(p.id) }" in studio)
    }
}
