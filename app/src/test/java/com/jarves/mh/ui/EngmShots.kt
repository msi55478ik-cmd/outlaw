package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import com.jarves.mh.R
import com.jarves.mh.runtime.mausbot.MausBotFailure
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.runtime.mausbot.MausBotStatus
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.design.ios.OutlawSheetSurface
import com.jarves.mh.ui.engines.ExperimentalEnginesSection
import com.jarves.mh.ui.engines.ExperimentalEnginesUi
import com.jarves.mh.ui.engines.MausBotScreen
import com.jarves.mh.ui.engines.MausBotSheetContent
import com.jarves.mh.ui.theme.OutlawTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * ENG-M goldens: the « Moteurs expérimentaux » rows, the MausBot install sheet, the MausBot screen chrome.
 * ENG-M5 (DR-ENGM SHOULD-5): also the installed sheet, the install-failed sheet, the error screen, and Arabic RTL.
 * ENG-M5 (DR-ENGM MUST-1): the screen's « MausBot » title is laid out whole (never ellipsized) at every size.
 */
abstract class EngmShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun golden(name: String, content: @Composable () -> Unit) {
        val n = "${prefix}_engm_$name"
        shot(n, dark, content = content)
        compose.onRoot().captureRoboImage("src/test/screenshots/$n.png")
    }

    @Test fun rows() {
        golden("engines_rows") {
            // ENGM6-e (DR-ENGM2 NIT-2): the real localized title, so the ar_light golden shows the Arabic large title.
            LargeTitleScaffold(title = stringResource(R.string.engines_title), grouped = true, bottomBar = null) {
                item { ExperimentalEnginesSection(ExperimentalEnginesUi()) }
            }
        }
        assertTitleWhole()
    }

    @Test fun installSheet() = golden("install_sheet") {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            OutlawSheetSurface { MausBotSheetContent(ExperimentalEnginesUi(enabled = true, installing = true, progress = 0.42f)) }
        }
    }

    @Test fun screen() {
        golden("mausbot_screen") {
            MausBotScreen(MausBotStatus.RUNNING, null, onBack = {}, onStop = {}, onRetry = {}, onReinstall = {}, onUninstall = {}) {
                Box(Modifier.fillMaxSize().background(OutlawTheme.colors.surface), contentAlignment = Alignment.Center) {
                    Text("127.0.0.1:8799", color = OutlawTheme.colors.textSecondary)
                }
            }
        }
        assertTitleWhole()
    }

    @Test fun installedSheet() = golden("installed_sheet") {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            OutlawSheetSurface { MausBotSheetContent(ExperimentalEnginesUi(enabled = true, installed = true, version = "0.1.144")) }
        }
    }

    @Test fun installFailedSheet() {
        golden("install_failed_sheet") {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                OutlawSheetSurface { MausBotSheetContent(ExperimentalEnginesUi(enabled = true, installFailed = true)) }
            }
        }
        // ENGM6-c (DR-ENGM2 SHOULD-3): the failure line carries the warning glyph.
        compose.onNodeWithTag("mausbot_install_failed", useUnmergedTree = true).assertExists()
    }

    /**
     * ENGM6-a (DR-ENGM2 SHOULD-1): the pinned integrity check failed, so « Réessayer » (which only starts the same files
     * again) is not offered; « Réinstaller » and « Désinstaller » (Danger) are, under the warning glyph. On 44a6804 this
     * screen showed only « Réessayer » and the assertions below fail.
     */
    @Test fun errorScreen() {
        var reinstalls = 0
        var uninstalls = 0
        var retries = 0
        golden("mausbot_error") {
            MausBotScreen(
                MausBotStatus.FAILED, MausBotFailure.PATCH_MISMATCH,
                onBack = {}, onStop = {}, onRetry = { retries++ }, onReinstall = { reinstalls++ }, onUninstall = { uninstalls++ },
            ) {}
        }
        assertTitleWhole()
        compose.onNodeWithTag("mausbot_failure_icon", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("mausbot_retry").assertDoesNotExist()
        compose.onNodeWithTag("mausbot_reinstall").assertIsDisplayed().performClick()
        compose.onNodeWithTag("mausbot_uninstall").assertIsDisplayed().performClick()
        assertEquals("Réinstaller runs the reinstall", 1, reinstalls)
        assertEquals("Désinstaller runs the uninstall", 1, uninstalls)
        assertEquals("nothing starts the failed files again", 0, retries)
    }

    /** ENGM6-a: a transient failure (here a start timeout) still offers « Réessayer » and nothing destructive. */
    @Test fun transientErrorKeepsRetry() {
        var retries = 0
        shot("${prefix}_engm_review_mausbot_timeout", dark) {
            MausBotScreen(
                MausBotStatus.FAILED, MausBotFailure.TIMEOUT,
                onBack = {}, onStop = {}, onRetry = { retries++ }, onReinstall = {}, onUninstall = {},
            ) {}
        }
        compose.onNodeWithTag("mausbot_failure_icon", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("mausbot_reinstall").assertDoesNotExist()
        compose.onNodeWithTag("mausbot_uninstall").assertDoesNotExist()
        compose.onNodeWithTag("mausbot_retry").assertIsDisplayed().performClick()
        assertEquals(1, retries)
    }

    /**
     * MUST-1: « MausBot » is laid out whole on one line (font150 used to cut the screen title to « M… », and the row title
     * to « Maus / Bot »): the paragraph Compose drew has one line and no ellipsis, and the title's box is as wide as that
     * line. (TextLayoutResult.didOverflowWidth/hasVisualOverflow are not usable here: the semantics layout keeps the
     * paragraph at the max width while the Text box wraps its content, so they read « overflow » for any short title.)
     */
    private fun assertTitleWhole() {
        val node = compose.onNodeWithText("MausBot").fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        assertEquals("one text layout for the title", 1, layouts.size)
        val layout = layouts.single()
        assertEquals("title fits one line", 1, layout.lineCount)
        assertFalse("title is ellipsized", layout.isLineEllipsized(0))
        val lineWidth = layout.getLineRight(0) - layout.getLineLeft(0)
        assertTrue("title box (${node.size.width}px) narrower than its line ($lineWidth px)", node.size.width + 1 >= lineWidth)
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class EngmShotsFrLight : EngmShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class EngmShotsFrDark : EngmShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class EngmShotsFrLightLargeFont : EngmShots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class EngmShotsArLight : EngmShots("ar_light", false)
