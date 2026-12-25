package com.jarves.mh.ui

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.theme.AppThemeMode
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * UxA DS-E E5/#63 + E4 (new API, not red-first: [activityDotAlpha] and [ACTIVITY_INDICATOR_TAG] are new; the red guards
 * are UxAOneActivityIndicatorRedTest and UxAStartupCalmRedTest). (1) The one indicator is still under reduced motion and
 * otherwise fades slowly between 0.35 and 1, never off. (2) The real startup screen shows it only after 1 s.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UxAActivityIndicatorTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()

    @Test fun stillUnderReducedMotionSlowFadeOtherwise() {
        val phases = (0..20).map { it / 20f }
        for (i in 0..2) {
            assertEquals(1, phases.map { activityDotAlpha(it, i, reduced = true) }.toSet().size)
            val moving = phases.map { activityDotAlpha(it, i, reduced = false) }
            assertTrue("dot $i fades", moving.toSet().size > 5)
            assertTrue("dot $i stays visible and within 1: $moving", moving.all { it in 0.35f..1f })
        }
    }

    @Test fun startupIndicatorOnlyAfterOneSecond() {
        compose.mainClock.autoAdvance = false
        compose.setContent { PocketTheme(themeMode = AppThemeMode.LIGHT) { StartupLoadingScreen(state = AppUiState()) } }
        compose.mainClock.advanceTimeBy(500)
        assertEquals(0, compose.onAllNodesWithTag(ACTIVITY_INDICATOR_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.mainClock.advanceTimeBy(STARTUP_INDICATOR_DELAY_MS)
        assertEquals(1, compose.onAllNodesWithTag(ACTIVITY_INDICATOR_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
