package com.jarves.mh.ui.poste

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** N3 (RV-N MUST 5): system back during Poste search closes the search; it never leaves the app. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class PosteBackTest {
    @Suppress("DEPRECATION") // same as the other compose tests here: v1 rule (immediate dispatcher)
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun backDuringSearchClosesTheSearchAndStaysOnPoste() {
        var ui by mutableStateOf(PosteUiState(search = PosteSearch("stripe", emptyList())))
        val calls = mutableListOf<String?>()
        compose.setContent {
            ScreenshotFrame(false) {
                PosteScreen(ui, PosteActions(search = { q -> calls += q; ui = ui.copy(search = q?.let { PosteSearch(it, emptyList()) }) }))
            }
        }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(listOf<String?>(null), calls)
        assertNull(ui.search)
        assertFalse("still on Poste", compose.activity.isFinishing)
        // No search: Poste no longer intercepts back (the system handles it as for any start screen).
        assertFalse(compose.activity.onBackPressedDispatcher.hasEnabledCallbacks())
    }
}
