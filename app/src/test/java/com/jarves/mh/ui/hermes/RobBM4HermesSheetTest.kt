package com.jarves.mh.ui.hermes

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.hermes.MemoryTarget
import com.jarves.mh.ui.ScreenshotFrame
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * B-M4 (whole-app audit, design MUST): the Hermes memory edit sheet closes on system back (instead of the whole screen
 * going with the typed memory), its draft survives a rotation / process death, and it pads itself for the keyboard
 * and the navigation bar under edge-to-edge.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-xhdpi")
class RobBM4HermesSheetTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun systemBackClosesTheSheetNotTheScreen() {
        val state = hermesFixture(full = false)
        var dismissed = 0
        compose.setContent {
            ScreenshotFrame(dark = false) {
                HermesScreen(state, sheet = HermesSheet.Edit(MemoryTarget.USER, "brouillon"), onBack = {}, onDismissSheet = { dismissed++ })
            }
        }
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, dismissed)
        assertFalse(compose.activity.isFinishing)
    }

    @Test fun withNoSheetBackIsLeftToTheScreen() {
        val state = hermesFixture(full = false)
        var dismissed = 0
        compose.setContent { ScreenshotFrame(dark = false) { HermesScreen(state, onBack = {}, onDismissSheet = { dismissed++ }) } }
        compose.waitForIdle()
        compose.runOnUiThread { assertFalse(compose.activity.onBackPressedDispatcher.hasEnabledCallbacks()) }
        assertEquals(0, dismissed)
    }

    /** Robolectric draws no insets, so the paddings are read from the sheet's source (the goldens cannot show them). */
    @Test fun theSheetPadsForTheKeyboardAndTheNavigationBar() {
        val src = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
            .resolve("com/jarves/mh/ui/hermes/HermesScreens.kt").readText()
        val host = src.substringAfter("private fun HermesSheetHost(").substringBefore("is HermesSheet.Edit ->")
        assertTrue("navigationBarsPadding on the sheet", ".navigationBarsPadding()" in host)
        assertTrue("imePadding on the sheet", ".imePadding()" in host)
        assertTrue("nav bar consumed before the keyboard", host.indexOf(".navigationBarsPadding()") < host.indexOf(".imePadding()"))
    }
}
