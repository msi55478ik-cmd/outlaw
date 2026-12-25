package com.jarves.mh.ui

import org.junit.Assert.assertTrue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.github.takahirom.roborazzi.provideRoborazziContext
import com.jarves.mh.cloud.CloudJobs
import com.jarves.mh.cloud.CloudError
import com.jarves.mh.cloud.CloudVmState
import com.jarves.mh.runtime.AgyBundledSkills
import com.jarves.mh.runtime.AgySlash
import com.jarves.mh.ui.agy.AgyCloudActions
import com.jarves.mh.ui.agy.AgyCloudCard
import com.jarves.mh.ui.agy.AgyCloudUi
import com.jarves.mh.ui.agy.AgyComposerSection
import com.jarves.mh.ui.agy.AC_SUMMARY_SEND_TAG
import com.jarves.mh.ui.agy.PendingUpload
import org.junit.Test
import org.robolectric.annotation.Config

/** v22-ag goldens (fr light, fr dark, ar dark): « Ordinateur cloud » card (asleep, with an error), its dead ends, the upload summary and the « / » palette. */
abstract class AgyV22Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    /** The two honest dead ends: no Gemini key (points to the Coffre), no project open. */
    @Test fun cloudCardStates() {
        compose.setContent {
            ScreenshotFrame(dark) {
                Column(Modifier.padding(16.dp)) {
                    AgyCloudCard(AgyCloudUi(hasKey = false), AgyCloudActions())
                    Spacer(Modifier.height(12.dp))
                    AgyCloudCard(AgyCloudUi(hasKey = true, hasProject = false), AgyCloudActions())
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/${prefix}_ag_cloud_states.png")
    }

    /** The pre-upload summary (a dialog: review image under build/outputs, like the repo's other dialog shots). */
    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun uploadSummary() {
        val plan = CloudJobs.UploadPlan(files = 214, bytes = 18_400_000L, excluded = listOf(".env", "app/release.jks", "local.properties", "notes/keys.txt"), unscanned = 3)
        compose.setContent {
            ScreenshotFrame(dark) {
                Column(Modifier.padding(16.dp)) {
                    AgyCloudCard(AgyCloudUi(hasKey = true, hasProject = true, vm = CloudVmState.NONE, pending = PendingUpload(plan, apk = false)), AgyCloudActions())
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(AC_SUMMARY_SEND_TAG).assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("\u2022 \u2066app/release.jks\u2069").assertIsDisplayed()
        captureScreenRoboImage("build/outputs/roborazzi/${prefix}_ag_upload_summary.png", reviewOnly())
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun reviewOnly(): RoborazziOptions {
        val type = if (provideRoborazziContext().options.taskType.isEnabled()) RoborazziTaskType.Record else RoborazziTaskType.None
        return RoborazziOptions(taskType = type)
    }

    @Test fun slashPalette() {
        compose.setContent {
            ScreenshotFrame(dark) {
                Column(Modifier.padding(16.dp)) {
                    AgyComposerSection("/", {}, {}, listOf(
                        AgySlash.Skill("blender", AgyBundledSkills.BLENDER.description),
                        AgySlash.Skill("godot", AgyBundledSkills.GODOT.description),
                    ))
                }
            }
        }
        compose.waitForIdle()
        // S2-r4: each command is an LTR island in every locale. 0.2.2 B·G (Guest): the paid /boost left the « / » list.
        assertTrue("an LTR command island", compose.onAllNodes(androidx.compose.ui.test.hasText("\u2066/", substring = true)).fetchSemanticsNodes().isNotEmpty())
        assertTrue("no /boost", compose.onAllNodes(androidx.compose.ui.test.hasText("/boost", substring = true)).fetchSemanticsNodes().isEmpty())
        compose.onRoot().captureRoboImage("src/test/screenshots/${prefix}_ag_slash_palette.png")
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class AgyV22ShotsFrLight : AgyV22Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class AgyV22ShotsFrDark : AgyV22Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-w360dp-h806dp-night-xhdpi")
class AgyV22ShotsArDark : AgyV22Shots("ar_dark", true)

/** The full « Ordinateur cloud » card is taller than a phone screen (it scrolls in settings): its golden uses a tall frame. */
abstract class AgyV22CardShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    @Test fun cloudCard() {
        compose.setContent {
            ScreenshotFrame(dark) {
                Column(Modifier.padding(16.dp)) {
                    AgyCloudCard(
                        AgyCloudUi(hasKey = true, hasProject = true, vm = CloudVmState.SLEEPING, envShort = "426de79f", budget = 300_000L,
                            error = CloudError.QUOTA, lastFile = "cloud/app-debug.apk"),
                        AgyCloudActions(),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(com.jarves.mh.ui.agy.AC_APK_TAG).assertIsDisplayed()
        compose.onRoot().captureRoboImage("src/test/screenshots/${prefix}_ag_cloud_card.png")
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h1100dp-xhdpi")
class AgyV22CardShotsFrLight : AgyV22CardShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h1100dp-night-xhdpi")
class AgyV22CardShotsFrDark : AgyV22CardShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-w360dp-h1100dp-night-xhdpi")
class AgyV22CardShotsArDark : AgyV22CardShots("ar_dark", true)
