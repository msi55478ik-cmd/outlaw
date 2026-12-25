package com.jarves.mh.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.R
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.design.ios.OutlawSheetSurface
import com.jarves.mh.ui.engines.CodyncSheetContent
import com.jarves.mh.ui.engines.CodyncUi
import com.jarves.mh.ui.engines.ExperimentalEnginesSection
import com.jarves.mh.ui.engines.ExperimentalEnginesUi
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * ENG-C goldens: the « Moteurs expérimentaux » rows with the Codync row (off, installed), and the Codync sheet
 * (off, installed with « Ouvrir Codync », remove confirmation, install failed). Recorded intentionally (ENG-C2).
 */
abstract class CodyncShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun golden(name: String, content: @Composable () -> Unit) {
        val n = "${prefix}_engc_$name"
        shot(n, dark, content = content)
        compose.onRoot().captureRoboImage("src/test/screenshots/$n.png")
    }

    @Composable private fun rows(cd: CodyncUi) {
        LargeTitleScaffold(title = stringResource(R.string.engines_title), grouped = true, bottomBar = null) {
            item { ExperimentalEnginesSection(ExperimentalEnginesUi(codync = cd)) }
        }
    }

    @Composable private fun sheet(content: @Composable () -> Unit) =
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { OutlawSheetSurface { content() } }

    @Test fun rowsOff() = golden("rows_off") { rows(CodyncUi()) }

    @Test fun rowsInstalled() = golden("rows_installed") { rows(CodyncUi(enabled = true, installed = true, version = "2.20.0")) }

    @Test fun sheetOff() = golden("sheet_off") { sheet { CodyncSheetContent(CodyncUi()) } }

    @Test fun sheetInstalled() {
        golden("sheet_installed") { sheet { CodyncSheetContent(CodyncUi(enabled = true, installed = true, version = "2.20.0")) } }
        compose.onNodeWithTag("codync_open", useUnmergedTree = true).assertExists()
    }

    @Test fun sheetRemoveConfirm() {
        golden("sheet_remove_confirm") {
            sheet { CodyncSheetContent(CodyncUi(enabled = true, installed = true, version = "2.20.0"), initiallyConfirmingRemove = true) }
        }
        compose.onNodeWithTag("codync_remove_confirm", useUnmergedTree = true).assertExists()
    }

    @Test fun sheetInstallFailed() {
        golden("sheet_install_failed") { sheet { CodyncSheetContent(CodyncUi(enabled = true, installFailed = true)) } }
        compose.onNodeWithTag("codync_install_failed", useUnmergedTree = true).assertExists()
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class CodyncShotsFrLight : CodyncShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class CodyncShotsFrDark : CodyncShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class CodyncShotsFrLightLargeFont : CodyncShots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class CodyncShotsArLight : CodyncShots("ar_light", false)
