package com.jarves.mh.ui

import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import com.jarves.mh.ui.settings.TEXT_SIZE_SLIDER_TAG
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * 0.2.0 ST5 (Stitch, Oct 31 10:47 and 16:02): Réglages scrolled to « Apparence » — the three thumbnails and their
 * « Auto / Clair / Sombre » captions crisp just above the search capsule (a 12 dp edge, no veil). fr light, fr dark, ar.
 */
abstract class Stitch020Shots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v020_$tag$s"

    @Test fun settingsScrolledToAppearance() {
        val name = n("st5_settings")
        compose.setContent {
            ScreenshotFrame(dark, true) {
                SettingsScreen(
                    state = readyState(dark),
                    onSaveProvider = { _, _ -> },
                    onDiscoverModels = { _, _ -> error("unused") },
                    onValidateProvider = { _, _, _ -> error("unused") },
                    onSetThemeMode = {},
                    onPing = {},
                    onClearTerminal = {},
                    getSavedApiKey = { "" },
                    getSavedApiKeys = { emptyList() },
                    onAddApiKey = { _, _, _ -> emptyList() },
                    onActivateApiKey = { _, _ -> emptyList() },
                    onRemoveApiKey = { _, _ -> emptyList() },
                )
            }
        }
        compose.waitForIdle()
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag(TEXT_SIZE_SLIDER_TAG))
        compose.waitForIdle()
        v020Golden(name)
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Stitch020ShotsFrLight : Stitch020Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class Stitch020ShotsFrDark : Stitch020Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class Stitch020ShotsArDark : Stitch020Shots("fr_dark", true, "ar_")
