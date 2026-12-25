package com.jarves.mh.ui.agy

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Outlaw 0.2 (Guest 2026-10-31 10:34 « Oui »): no « Boost / Objectif » chips above the composer. RED on fee097c7. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Outlaw02NoBoostGoalTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theComposerHasNoBoostOrGoalChips() {
        compose.setContent { ScreenshotFrame(false) { AgyComposerSection(prompt = "", onPromptChange = {}, onReport = {}, skills = emptyList()) } }
        compose.waitForIdle()
        for (word in listOf("Boost", "Objectif")) {
            assertEquals(word, 0, compose.onAllNodes(hasText(word), useUnmergedTree = true).fetchSemanticsNodes().size)
        }
    }
}
