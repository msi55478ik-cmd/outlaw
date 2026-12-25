package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.R
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.design.ios.OutlawSheetSurface
import com.jarves.mh.ui.engines.ExperimentalEnginesSection
import com.jarves.mh.ui.engines.ExperimentalEnginesUi
import com.jarves.mh.ui.engines.RakazoRefusal
import com.jarves.mh.ui.engines.RakazoScreen
import com.jarves.mh.ui.engines.RakazoSheetContent
import com.jarves.mh.ui.engines.RakazoTestResult
import com.jarves.mh.ui.engines.RakazoUi
import com.jarves.mh.ui.theme.OutlawTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** ENG-R goldens: the Rakazo row in « Moteurs expérimentaux », its sheet (idle, OK, refused) and the screen chrome. */
abstract class EngrShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private val saved = "https://rakazo.example.com"
    private val RESULT = "rakazo_result_slot"
    private fun golden(name: String, scrollTo: String? = null, content: @Composable () -> Unit) {
        val n = "${prefix}_engr_$name"
        shot(n, dark, content = content)
        // IH24 (DR-ENGR2 S-a): at 150 % the sheet's field + result slot sit below the frame, so the three sheet goldens
        // looked the same; scroll the scrolling sheet to the result slot so each one shows its own state.
        if (scrollTo != null && prefix.contains("font150")) {
            compose.onNodeWithTag(scrollTo).performScrollTo()
            compose.waitForIdle()
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/$n.png")
    }
    private fun sheet(ui: RakazoUi): @Composable () -> Unit = {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { OutlawSheetSurface { RakazoSheetContent(ui) } }
    }

    @Test fun rows() = golden("engines_rows") {
        LargeTitleScaffold(title = stringResource(R.string.engines_title), grouped = true, bottomBar = null) {
            item { ExperimentalEnginesSection(ExperimentalEnginesUi(rakazo = RakazoUi(enabled = true, savedUrl = saved))) }
        }
    }

    @Test fun sheetIdle() = golden("sheet_idle", RESULT, sheet(RakazoUi(enabled = true, draft = "rakazo.example.com")))

    @Test fun sheetOk() = golden("sheet_ok", RESULT, sheet(RakazoUi(enabled = true, savedUrl = saved, draft = saved, result = RakazoTestResult.Ok(200, login = false))))

    @Test fun sheetRefused() = golden("sheet_refused", RESULT, sheet(RakazoUi(enabled = true, draft = "https://192.168.1.20", result = RakazoTestResult.Refused(RakazoRefusal.PRIVATE))))

    @Test fun screen() = golden("screen") {
        RakazoScreen(host = "rakazo.example.com", onBack = {}) {
            Box(Modifier.fillMaxSize().background(OutlawTheme.colors.surface), contentAlignment = Alignment.Center) {
                Text("rakazo.example.com", color = OutlawTheme.colors.textSecondary)
            }
        }
    }

    /** IH24 (RV-ENGR2 SHOULD-1): Done on the address starts one test and lets go of the keyboard (the field loses focus). */
    @Test fun doneStartsOneTestAndDropsTheKeyboard() {
        var tests = 0
        shot("${prefix}_engr_done_probe", dark) { RakazoSheetContent(RakazoUi(enabled = true, draft = saved, onTest = { tests++ })) }
        compose.onNodeWithTag("rakazo_url").performScrollTo().performClick()
        compose.onNodeWithTag("rakazo_url").assertIsFocused()
        compose.onNodeWithTag("rakazo_url").performImeAction()
        compose.waitForIdle()
        assertEquals(1, tests)
        compose.onNodeWithTag("rakazo_url").assertIsNotFocused()
    }

    /** DBL-1 lesson: starting a test never shrinks the result slot (the buttons below stay under the finger), and « Tester » is disabled meanwhile. */
    @Test fun resultSlotKeepsHeightWhileTesting() {
        var ui by mutableStateOf(RakazoUi(enabled = true, draft = "https://192.168.1.20", result = RakazoTestResult.Refused(RakazoRefusal.PRIVATE)))
        var forgets = 0
        shot("${prefix}_engr_slot_probe", dark) { RakazoSheetContent(ui) }
        val before = compose.onNodeWithTag("rakazo_result_slot").fetchSemanticsNode().size.height
        ui = ui.copy(testing = true, result = null)
        compose.waitForIdle()
        val during = compose.onNodeWithTag("rakazo_result_slot").fetchSemanticsNode().size.height
        assertTrue("slot shrank from $before to $during px while testing", during >= before)
        compose.onNodeWithTag("rakazo_test").assertIsNotEnabled()
        ui = RakazoUi(enabled = true, savedUrl = saved, draft = saved, onForget = { forgets++ })
        compose.waitForIdle()
        compose.onNodeWithTag("rakazo_forget").performScrollTo().performClick() // at 150 % font the button sits below the fold of the scrolling sheet
        assertEquals(1, forgets)
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class EngrShotsFrLight : EngrShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class EngrShotsFrDark : EngrShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class EngrShotsFrLightLargeFont : EngrShots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class EngrShotsArLight : EngrShots("ar_light", false)
