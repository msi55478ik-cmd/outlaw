package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.outlaw.smartui.SmartUi
import com.jarves.mh.ui.approval.SecureKeySavedLine
import com.jarves.mh.ui.approval.VaultCard
import com.jarves.mh.ui.approval.VaultCardActions
import com.jarves.mh.ui.smartui.SmartUiView
import com.jarves.mh.ui.theme.OutlawTheme
import org.junit.Test
import org.robolectric.annotation.Config

/** OUTLAW 0.2.2 goldens (fr light + fr dark prefixes; the Arabic RTL variants under the fr_dark prefix). */
internal val V022_GOLDEN_SHOTS = listOf("secure_cards", "live_steps")
    .flatMap { listOf("_v022_$it", "_v022_ar_$it") }.toSet()

internal fun ScreenshotBase.v022Golden(name: String) {
    if (V022_GOLDEN_SHOTS.any { s -> GOLDEN_PREFIXES.any { p -> name == p + s } }) compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
}

abstract class V022Shots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v022_$tag$s"
    private val ar get() = tag == "ar_"
    private fun golden(name: String, content: @Composable () -> Unit) { shot(name, dark, checkContrast = true, content = content); v022Golden(name) }
    private val noop = VaultCardActions(save = { _, v -> v.fill('\u0000') }, cancel = {})

    /** The agent's key form (Guest's NVIDIA one), the vault card, and the folded line once a key is saved. */
    @Test fun secureCards() = golden(n("secure_cards")) {
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SmartUiView(SmartUi.parse(if (ar) V022_NVIDIA_FORM_AR else V022_NVIDIA_FORM)!!, onAnswer = { true })
            VaultCard(
                if (ar) V022_KEY_REQUEST.copy(purpose = "لتشغيل نماذج NVIDIA من هذا المشروع.", label = "مفتاح API") else V022_KEY_REQUEST,
                noop, initialValue = "nvapi-0123456789",
            )
            Column {
                SecureKeySavedLine("NVIDIA", "a1b2", onEdit = {})
                com.jarves.mh.ui.approval.SecureKeyUsedByLine("Antigravity") {}
            }
        }
    }

    /** Item 1b + 3 (ChatGPT / Claude): the live line while it works, then « A travaillé › » and its plain step rows. */
    @Test fun liveSteps() = golden(n("live_steps")) {
        val items = listOf(
            "ls -la /workspace/quiet-lovelace/outlaw", "ls app", "ls app/src", "sed -n 1,80p /workspace/quiet-lovelace/app/Main.kt",
            "cat app/Auth.kt", "rg \"login\" app", "./gradlew testDebugUnitTest",
        ).map { com.jarves.mh.model.ActivityItem(title = "Bash", detail = it, isComplete = true, kind = com.jarves.mh.model.ActivityKind.TOOL, tool = "Bash") }
        val dot: @Composable (Modifier) -> Unit = { m -> androidx.compose.foundation.layout.Box(m.padding(3.dp).background(OutlawTheme.colors.accent, androidx.compose.foundation.shape.CircleShape)) }
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            com.jarves.mh.ui.v022.LiveStepLine(com.jarves.mh.ui.v022.LiveStatus.Step.READS_MANY, shape = dot)
            com.jarves.mh.ui.v022.LiveStepLine(com.jarves.mh.ui.v022.LiveStatus.Step.SEARCHES, shape = dot)
            com.jarves.mh.ui.v022.LiveStepLine(com.jarves.mh.ui.v022.LiveStatus.Step.WAITS, shape = dot)
            com.jarves.mh.ui.v021.turn.WorkedLine(
                com.jarves.mh.ui.v021.turn.TurnWorkGroup(0, listOf(0), 113_000L, 5, 1, 0, 0, failed = false, stopped = false), items = items,
            ) {}
            com.jarves.mh.ui.v022.StepSummary.rows(items).forEachIndexed { i, r -> com.jarves.mh.ui.v022.StepRow(r, key = "r$i", startOpen = i == 0) }
        }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022ShotsFrLight : V022Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V022ShotsFrDark : V022Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V022ShotsArDark : V022Shots("fr_dark", true, "ar_")
