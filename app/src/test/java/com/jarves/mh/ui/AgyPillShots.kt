package com.jarves.mh.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.ui.agy.AgyReportDialog
import com.jarves.mh.ui.agy.AgyReportState
import com.jarves.mh.ui.v2arch.TELEMETRY_GAUGE_TAG
import com.jarves.mh.ui.v2arch.TelemetryGauge
import com.jarves.mh.v2arch.telemetry.TelemetrySnapshot
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Guest 2026-10-26 (« le compteur … ne compte pas vraiment »): the chat pill's states, numbers only. Top to bottom: a
 * reported context with a measured rate; agy's own report (no rate, tappable: agy's /usage); a real report under 1 %;
 * a context past 80 % (amber). Then two snapshots with nothing reported draw nothing at all, and on Antigravity the
 * same « nothing yet » is a numbers-free gauge glyph whose tap opens agy's /usage.
 */
abstract class AgyPillShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    @Test fun pillStates() {
        compose.setContent {
            ScreenshotFrame(dark) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TelemetryGauge(TelemetrySnapshot("n", "claude-sonnet-4-6", 92_000, 1_250, tokensPerSecond = 38.4, contextWindow = 200_000, contextTokens = 93_250, estimated = false, running = true))
                    TelemetryGauge(TelemetrySnapshot("a", "gemini-3-pro", contextWindow = 1_048_576, contextTokens = 125_829, running = true), onClick = {}, onClickLabel = "usage")
                    TelemetryGauge(TelemetrySnapshot("b", "gemini-3-flash", contextWindow = 1_048_576, contextTokens = 6_000, running = true))
                    TelemetryGauge(TelemetrySnapshot("c", "claude-sonnet-4-6", 170_000, 2_000, tokensPerSecond = 6.2, contextWindow = 200_000, contextTokens = 172_000, estimated = false, running = true))
                    // Nothing reported (the 2026-10-26 « 0 % · 78 tok/s » case) and an unknown window: no pill.
                    TelemetryGauge(TelemetrySnapshot("x", "gemini-3-pro", 0, 4_000, contextWindow = 1_048_576, running = true))
                    TelemetryGauge(TelemetrySnapshot("y", "", contextTokens = 50_000, running = true))
                    // Antigravity with nothing reported yet: a numbers-free gauge glyph that opens agy's /usage.
                    TelemetryGauge(TelemetrySnapshot("z", "", running = true), onClick = {}, onClickLabel = "usage")
                }
            }
        }
        compose.waitForIdle()
        val pills = compose.onAllNodesWithTag(TELEMETRY_GAUGE_TAG)
        pills.assertCountEquals(5)
        pills[1].assertHasClickAction()
        pills[4].assertHasClickAction()
        listOf(0, 2, 3).forEach { pills[it].assertHasNoClickAction() }
        compose.onRoot().captureRoboImage("src/test/screenshots/${prefix}_ag_pill_states.png")
    }

    /** Critic R2 S1: a /usage tap during a turn with nothing cached shows one word, in the person's language, no agy run. */
    @Test fun usageTapDuringATurnShowsOneWord() {
        compose.setContent {
            ScreenshotFrame(dark) { AgyReportDialog("usage", AgyReportState.Waiting, onClose = {}) }
        }
        compose.waitForIdle()
        val word = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(com.jarves.mh.R.string.ag_report_waiting)
        compose.onNodeWithText(word).assertExists()
        org.junit.Assert.assertTrue("one short state, no sentence: « $word »", word.length <= 14 && !word.contains('.') && !word.contains('…'))
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class AgyPillShotsFrLight : AgyPillShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class AgyPillShotsFrDark : AgyPillShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-w360dp-h806dp-night-xhdpi")
class AgyPillShotsArDark : AgyPillShots("ar_dark", true)
