package com.jarves.mh.ui.poste

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * UXA A4 (UX_CHAT #10): the home screen had its own gear button although the « Réglages » tab is always there.
 * RUNS the real PosteScreen: no « Réglages » button in its top bar, the search button stays. RED on 3f049946.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class UxAPosteNoGearRedTest {
    @Suppress("DEPRECATION") // same as the other compose tests here: v1 rule (immediate dispatcher)
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun homeHasNoSettingsGearButKeepsSearch() {
        compose.setContent { ScreenshotFrame(false) { PosteScreen(PosteUiState(), PosteActions()) } }
        compose.waitForIdle()
        val gear = compose.activity.getString(R.string.n_settings_cd)
        val search = compose.activity.getString(R.string.n_search_cd)
        assertEquals(0, compose.onAllNodesWithContentDescription(gear).fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithContentDescription(search).fetchSemanticsNodes().size)
    }
}
