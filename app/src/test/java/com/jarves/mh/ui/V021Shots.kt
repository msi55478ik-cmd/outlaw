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
import com.jarves.mh.hooks.ApprovalChoice
import com.jarves.mh.model.AgentKind
import com.jarves.mh.runtime.AgentUpdateInfo
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.v021.AutoModeChip
import com.jarves.mh.ui.v021.AutoModeState
import com.jarves.mh.ui.v021.BtwSheetContent
import com.jarves.mh.ui.v021.BtwState
import com.jarves.mh.ui.v021.RunningDrawer
import com.jarves.mh.ui.v021.RunningItem
import org.junit.Test
import org.robolectric.annotation.Config

/** 0.2.1 goldens of the main lane (fr light, fr dark, Arabic RTL under the fr_dark prefix). */
internal val V021_GOLDEN_SHOTS = setOf(
    "_v021_engines_update", "_v021_engine_rollback", "_v021_composer_chips", "_v021_btw",
    "_v021_ar_engines_update", "_v021_ar_engine_rollback", "_v021_ar_composer_chips", "_v021_ar_btw",
)

internal fun ScreenshotBase.v021Golden(name: String) {
    if (V021_GOLDEN_SHOTS.any { s -> GOLDEN_PREFIXES.any { p -> name == p + s } }) compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
}

abstract class V021Shots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v021_$tag$s"
    private fun golden(name: String, content: @Composable () -> Unit) { shot(name, dark, checkContrast = false, content = content); v021Golden(name) }

    private val installed = mapOf(AgentKind.ANTIGRAVITY to "1.4.12", AgentKind.CODEX to "2.5.0", AgentKind.CLAUDE_CODE to "2.1.0")

    @Test fun enginesUpdate() = golden(n("engines_update")) {
        EnginesUnderTest(
            readyState(dark).copy(
                installedAgentVersions = installed,
                agentUpdates = mapOf(AgentKind.ANTIGRAVITY to AgentUpdateInfo("1.4.12", "1.5.0"), AgentKind.CODEX to AgentUpdateInfo("2.5.0", "2.6.0")),
            ),
            initiallyOpen = false,
        )
    }

    @Test fun engineRollback() = golden(n("engine_rollback")) {
        EnginesUnderTest(
            readyState(dark).copy(installedAgentVersions = installed, agentKind = AgentKind.ANTIGRAVITY, agentRollbacks = setOf(AgentKind.ANTIGRAVITY)),
            initiallyOpen = true,
        )
    }

    @Test fun composerChips() = golden(n("composer_chips")) {
        Column(
            Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RunningDrawer(listOf(RunningItem("a", "Sous-agent « Tests » : lance la suite", {}), RunningItem("b", "npm run dev", {})))
            AutoModeChip(AutoModeState(ApprovalChoice.AUTO) {})
            AutoModeChip(AutoModeState(ApprovalChoice.PRUDENT) {})
        }
    }

    @Test fun btw() = golden(n("btw")) {
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background)) {
            BtwSheetContent(
                BtwState.Answered(
                    "C’est quoi le fichier vite.config.ts ?",
                    "C’est la configuration de Vite, l’outil qui lance le serveur de développement et construit l’app. Ici il active React et ouvre le port 5173.",
                ),
            ) {}
        }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021ShotsFrLight : V021Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V021ShotsFrDark : V021Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V021ShotsArDark : V021Shots("fr_dark", true, "ar_")
