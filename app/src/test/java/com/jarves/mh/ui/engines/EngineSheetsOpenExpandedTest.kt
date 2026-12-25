package com.jarves.mh.ui.engines

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * IH25 (DEV12-M1, real phone S24): the Codync and Rakazo sheets opened at half height, so their last row sat under the
 * navigation bar until dragged up. Opened from the « Moteurs » rows on a phone-sized screen, each sheet's LAST row is on
 * screen at once (no drag, no scroll). IH26: MausBot too.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w384dp-h832dp-xhdpi")
class EngineSheetsOpenExpandedTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun host(ui: ExperimentalEnginesUi) {
        compose.setContent { ScreenshotFrame(dark = false) { ExperimentalEnginesSection(ui) } }
        compose.waitForIdle()
    }

    // The Codync sheet is ~400 dp tall: on an 832 dp screen even the half detent shows all of it, so this case runs on a
    // 640 dp-tall screen, where the half detent (320 dp) hides « Installer » — as the nav bar did on the S24.
    @Config(sdk = [35], qualifiers = "fr-w384dp-h640dp-xhdpi")
    @Test fun codyncSheetShowsItsInstallButtonWithoutDragging() {
        host(ExperimentalEnginesUi(codync = CodyncUi()))
        compose.onNodeWithTag("engine_CODYNC").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("codync_install").assertIsDisplayed()
    }

    // IH26 (RV-IH25 NIT-1): the MausBot sheet changed to the full-height detent too; same 640 dp-tall screen, where the
    // half detent hides its « Installer » button.
    @Config(sdk = [35], qualifiers = "fr-w384dp-h640dp-xhdpi")
    @Test fun mausBotSheetShowsItsInstallButtonWithoutDragging() {
        host(ExperimentalEnginesUi())
        compose.onNodeWithTag("engine_MAUSBOT").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("mausbot_install").assertIsDisplayed()
    }

    @Test fun rakazoSheetShowsItsLastRowWithoutDragging() {
        host(ExperimentalEnginesUi(rakazo = RakazoUi()))
        compose.onNodeWithTag("engine_RAKAZO").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("rakazo_docs").assertIsDisplayed()
    }
}
