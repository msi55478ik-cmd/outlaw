package com.jarves.mh.ui

import androidx.compose.runtime.Composable
import com.jarves.mh.ui.agents.AgentsHubScreen
import com.jarves.mh.ui.agents.AgentsHubUi
import com.jarves.mh.ui.engines.EngineInputs
import com.jarves.mh.ui.engines.buildEngineRows
import com.jarves.mh.ui.obsidian.ObsidianHeader
import com.jarves.mh.ui.obsidian.ObsidianIdleHero
import com.jarves.mh.ui.poste.PosteActions
import com.jarves.mh.ui.poste.PosteComposer
import com.jarves.mh.ui.poste.PosteScreen
import com.jarves.mh.ui.poste.PosteUiState
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The empty home as PocketDevApp's PosteRoute draws it (beta-4: no project pill, no Linux line, no suggestions; 0.2.0
 * audit A1: the engine pill « Opus 5.5 › », as in an open chat).
 */
@Composable
internal fun Beta4EmptyHome(onModel: () -> Unit = {}) {
    PosteScreen(
        PosteUiState(),
        PosteActions(),
        header = { ObsidianHeader(projectName = null, branch = null, onMenu = {}, onPill = {}, onNew = null, showMore = false, showPill = true, modelLabel = "Opus 5.5", onModel = onModel) },
        idle = { ObsidianIdleHero() },
        composer = { PosteComposer(null, { true }) },
    )
}

/** The engine « Agents » page with its own back link (beta-4: one top bar, no helper sentences, a real switch). */
@Composable
internal fun Beta4AgentsHub(selfImproveOff: Boolean? = false, onSetSelfImprove: (Boolean) -> Unit = {}) {
    AgentsHubScreen(
        AgentsHubUi(
            engines = buildEngineRows(EngineInputs(AppUiState())),
            selfImproveOff = selfImproveOff,
            onSetSelfImprove = onSetSelfImprove,
            onBack = {},
        ),
    )
}

/**
 * beta-4 F1 (Guest's beta-3 captures, 2026-10-27 01:34–01:42): the empty home and the engine « Agents » page, guarded in
 * fr light, fr dark and Arabic (fr_<theme>_b4_ar_<screen>, the appr pattern).
 */
abstract class Beta4HomeShots(private val variant: String, private val dark: Boolean, private val ar: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_b4_$ar$s"

    @Test fun home() = shot(n("home"), dark) { Beta4EmptyHome() }

    @Test fun agentsHub() = shot(n("agents_hub"), dark) { Beta4AgentsHub() }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Beta4HomeShotsFrLight : Beta4HomeShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class Beta4HomeShotsFrDark : Beta4HomeShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class Beta4HomeShotsArDark : Beta4HomeShots("fr_dark", true, "ar_")

/**
 * Critic F1 S5: the whole Agents page, down to « Mémoire du projet » and the Auto-amélioration switch (on), on a tall
 * screen so nothing sits below the fold (fr_<theme>_b4_agents_hub_full, fr_dark_b4_ar_agents_hub_full).
 */
abstract class Beta4AgentsHubFullShots(private val variant: String, private val dark: Boolean, private val ar: String = "") : ScreenshotBase() {
    @Test fun agentsHubFull() = shot("${variant}_b4_${ar}agents_hub_full", dark) { Beta4AgentsHub(selfImproveOff = false) }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h1400dp-xhdpi")
class Beta4AgentsHubFullShotsFrLight : Beta4AgentsHubFullShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h1400dp-night-xhdpi")
class Beta4AgentsHubFullShotsFrDark : Beta4AgentsHubFullShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h1400dp-night-xhdpi")
class Beta4AgentsHubFullShotsArDark : Beta4AgentsHubFullShots("fr_dark", true, "ar_")
