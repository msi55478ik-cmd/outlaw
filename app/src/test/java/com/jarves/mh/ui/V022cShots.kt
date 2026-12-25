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

/** OUTLAW 0.2.2 builder #3 goldens (lane v021): fr light, fr dark, and Arabic RTL under the fr_dark prefix. */
internal val V022C_GOLDEN_SHOTS = listOf("steps_sheet", "search_card")
    .flatMap { listOf("_v022c_$it", "_v022c_ar_$it") }.toSet()

internal fun ScreenshotBase.v022cGolden(name: String) {
    if (V022C_GOLDEN_SHOTS.any { s -> GOLDEN_PREFIXES.any { p -> name == p + s } }) compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
}

abstract class V022cShots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v022c_$tag$s"
    private fun golden(name: String, content: @Composable () -> Unit) { shot(name, dark, checkContrast = true, content = content); v022cGolden(name) }
    private fun t(tool: String, detail: String = "", output: String? = null, failed: Boolean = false, command: Boolean = false) =
        com.jarves.mh.model.ActivityItem(title = tool, detail = detail, kind = com.jarves.mh.model.ActivityKind.TOOL, tool = tool, output = output, failed = failed, isCommand = command)

    /** Item 1 (ChatGPT trace + Grok rows): reads faded, results with ✓, an external tool by name, chips, a failure with Réessayer. */
    @Test fun stepsSheet() = golden(n("steps_sheet")) {
        val items = listOf(
            t("Bash", "ls -la /workspace/quiet-lovelace/app"),
            t("Bash", "sed -n 1,2000p /workspace/quiet-lovelace/app/main.py", output = (1..1331).joinToString("\n")),
            t("Bash", "rg \"login\" app"),
            t("Task", "Vérifier les traductions"),
            t("Write", "/workspace/quiet-lovelace/app/ThemeToggle.tsx"),
            t("mcp__github__create_issue", "{\"title\":\"Bug\"}"),
            t("Write", "/workspace/quiet-lovelace/.outlaw/memory/notes.md"),
            t("Bash", "./gradlew testDebugUnitTest", output = "error: exit code 1", failed = true, command = true),
        )
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(top = 8.dp)) {
            com.jarves.mh.ui.v022.StepsList(com.jarves.mh.ui.v022.StepSummary.rows(items), androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.v021t_worked, formatDuration(113)), onRetry = {})
        }
    }

    /** Item 2 (Muse's browser card + Hark's research line): running card, then the folded line, then the line opened. */
    @Test fun searchCard() = golden(n("search_card")) {
        val out = "[Météo Abidjan - Le Monde](https://www.lemonde.fr/meteo/abidjan)\n{\"title\":\"Prévisions à 10 jours\",\"url\":\"https://meteo.fr/ci/abidjan\"}\n[Abidjan weather](https://weather.com/abidjan)\n[Pluie à Abidjan](https://www.rfi.fr/pluie)\n[Abidjan](https://fr.wikipedia.org/wiki/Abidjan)"
        val running = com.jarves.mh.ui.v022.SearchSources.Search("météo Abidjan cette semaine", com.jarves.mh.ui.v022.SearchSources.parse(out), running = true)
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            com.jarves.mh.ui.v022.SearchCard(running)
            com.jarves.mh.ui.v022.SearchDoneLine(running.copy(running = false))
            com.jarves.mh.ui.v022.SearchCard(running.copy(running = false, sources = running.sources.take(2)))
        }
    }
}


@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022cShotsFrLight : V022cShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V022cShotsFrDark : V022cShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V022cShotsArDark : V022cShots("fr_dark", true, "ar_")
