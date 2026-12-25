package com.jarves.mh.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.R
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.engines.CodyncUi
import com.jarves.mh.ui.engines.ExperimentalEnginesSection
import com.jarves.mh.ui.engines.ExperimentalEnginesUi
import com.jarves.mh.ui.engines.RakazoUi
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** IH24 (1.2): « Moteurs expérimentaux » with all three engine rows at once, in a fixed order: MausBot, Codync, Rakazo. */
abstract class EnginesAllRowsShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    @Test fun allThreeRows() {
        val n = "${prefix}_engines_all_rows"
        shot(n, dark) {
            LargeTitleScaffold(title = stringResource(R.string.engines_title), grouped = true, bottomBar = null) {
                item {
                    ExperimentalEnginesSection(
                        ExperimentalEnginesUi(
                            codync = CodyncUi(enabled = true, installed = true, version = "2.20.0"),
                            rakazo = RakazoUi(enabled = true, savedUrl = "https://rakazo.example.com"),
                        ),
                    )
                }
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/$n.png")
        val tops = listOf("engine_MAUSBOT", "engine_CODYNC", "engine_RAKAZO").map { tag ->
            val b: Rect = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            b.top
        }
        assertTrue("rows out of order: $tops", tops[0] < tops[1] && tops[1] < tops[2])
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class EnginesAllRowsShotsFrLight : EnginesAllRowsShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class EnginesAllRowsShotsFrDark : EnginesAllRowsShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class EnginesAllRowsShotsFrLightLargeFont : EnginesAllRowsShots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class EnginesAllRowsShotsArLight : EnginesAllRowsShots("ar_light", false)
