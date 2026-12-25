package com.jarves.mh.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.model.AgentKind
import com.jarves.mh.runtime.AgentUpdateInfo
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.engines.EnginesScreen
import org.junit.Test
import org.robolectric.annotation.Config

/** OUTLAW 0.2.2 builder #4 goldens (lane v021): fr light, fr dark, and Arabic RTL under the fr_dark prefix. */
internal val V022D_GOLDEN_SHOTS = listOf("engine_page", "engine_page_current")
    .flatMap { listOf("_v022d_$it", "_v022d_ar_$it") }.toSet()

internal fun ScreenshotBase.v022dGolden(name: String) {
    if (V022D_GOLDEN_SHOTS.any { s -> GOLDEN_PREFIXES.any { p -> name == p + s } }) compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
}

abstract class V022dShots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v022d_$tag$s"
    private fun golden(name: String, content: @Composable () -> Unit) { shot(name, dark, checkContrast = true, content = content); v022dGolden(name) }

    @Composable
    private fun engines(state: AppUiState) = EnginesScreen(
        state = state,
        onSaveProvider = { _, _ -> },
        onDiscoverModels = { _, _ -> error("unused") },
        onValidateProvider = { _, _, _ -> error("unused") },
        onPing = {},
        getSavedApiKey = { "" },
        getSavedApiKeys = { emptyList() },
        onAddApiKey = { _, _, _ -> emptyList() },
        onActivateApiKey = { _, _ -> emptyList() },
        onRemoveApiKey = { _, _ -> emptyList() },
        onSelectAgent = {},
        onInstallAgent = {},
        initialEngine = EngineId.ANTIGRAVITY,
        initiallyOpen = true,
        onBack = {},
    )

    /** n°3 (Guest's screenshot of Moteurs › Antigravity): one top bar, « Version 1.4.12 », « 1.4.12 → 1.5.0 », emerald « Mettre à jour », ⋯. */
    @Test fun enginePage() = golden(n("engine_page")) {
        engines(
            readyState(dark).copy(
                installedAgentVersions = mapOf(AgentKind.ANTIGRAVITY to "1.4.12"),
                agentUpdates = mapOf(AgentKind.ANTIGRAVITY to AgentUpdateInfo("1.4.12", "1.5.0")),
                agentRollbacks = setOf(AgentKind.ANTIGRAVITY),
                agentUpdatesCheckedAt = System.currentTimeMillis(),
            ),
        )
    }

    /** n°3: up to date after a recent check — « Version 1.4.12 · À jour », nothing to tap. */
    @Test fun enginePageCurrent() = golden(n("engine_page_current")) {
        engines(
            readyState(dark).copy(
                installedAgentVersions = mapOf(AgentKind.ANTIGRAVITY to "1.4.12"),
                agentUpdatesCheckedAt = System.currentTimeMillis(),
            ),
        )
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022dShotsFrLight : V022dShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V022dShotsFrDark : V022dShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V022dShotsArDark : V022dShots("fr_dark", true, "ar_")
