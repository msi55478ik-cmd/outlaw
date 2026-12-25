package com.jarves.mh.ui.hermes

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Critic F4 S6: inside a project the page shows a « Global » row to the global memory and skills its agent also reads;
 * the global page itself has none; Réglages › Mémoire (app-wide) always opens the global store.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-xhdpi")
class HermesGlobalRowTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun aProjectPageOpensTheGlobalStore() {
        var opened = 0
        compose.setContent { ScreenshotFrame(dark = false) { HermesScreen(hermesFixture(full = false), onBack = {}, onOpenGlobal = { opened++ }) } }
        compose.onNodeWithTag(HERMES_GLOBAL_ROW_TAG, useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(1, opened)
    }

    /** The row as Guest sees it (fr, dark): no heading of its own, a chevron (critic F4 R3 N-3). */
    @Test fun projectPageGlobalRowShot() {
        compose.setContent { ScreenshotFrame(dark = true) { HermesScreen(hermesFixture(full = false), onBack = {}, onOpenGlobal = {}) } }
        compose.onRoot().captureRoboImage("src/test/screenshots/f4_hermes_global_row_fr_dark.png")
    }

    @Test fun theGlobalPageHasNoGlobalRow() {
        compose.setContent { ScreenshotFrame(dark = false) { HermesScreen(hermesFixture(full = false), onBack = {}, global = true, onOpenGlobal = {}) } }
        compose.onNodeWithTag(HERMES_GLOBAL_ROW_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun reglagesOpensTheGlobalStore() {
        val src = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val host = File(src, "com/jarves/mh/ui/nav/OutlawNavHost.kt").readText()
        assertTrue("composable<MemoryFromSettings> { memoryFromSettings() }" in host)
        val app = File(src, "com/jarves/mh/ui/PocketDevApp.kt").readText()
        assertTrue(Regex("""memoryFromSettings = \{\s*TabOrPushedFrame\(nav\) \{ HermesTabRoute\(projectId = null, .*global = true\)""").containsMatchIn(app))
        assertEquals(null, hermesProjectFor(null) { false })
    }
}
