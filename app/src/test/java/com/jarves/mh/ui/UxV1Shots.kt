package com.jarves.mh.ui

import com.jarves.mh.runtime.DshWebFailure
import com.jarves.mh.runtime.DshWebState
import com.jarves.mh.runtime.DshWebStatus
import com.jarves.mh.ui.agents.AgentsHubScreen
import com.jarves.mh.ui.agents.AgentsHubUi
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.engines.EngineInputs
import com.jarves.mh.ui.engines.buildEngineRows
import com.jarves.mh.ui.poste.PosteActions
import com.jarves.mh.ui.poste.PosteScreen
import com.jarves.mh.ui.poste.PosteUiState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Psychology
import org.junit.Test
import org.robolectric.annotation.Config

/** UXV1 goldens: the Agents tab, the home's « Découvrir » row, DeepSeek Harness's interface states. */
abstract class UxV1Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private val engines get() = buildEngineRows(EngineInputs(AppUiState()))

    @Test fun agentsHub() = shot("${prefix}_uxv1_agents_hub", dark) {
        AgentsHubScreen(AgentsHubUi(engines = engines, selfImproveOff = false, onBack = {}))
    }

    @Test fun runtimeDownloading() = shot("${prefix}_uxv1_runtime_downloading", dark) {
        com.jarves.mh.ui.firstrun.FirstRunRuntimeStep(
            com.jarves.mh.ui.firstrun.RuntimeDownloadUi(com.jarves.mh.ui.firstrun.DownloadPhase.DOWNLOADING, 88 * 1_048_576L, 212 * 1_048_576L, 0.4f, 1_258_291L),
            212 * 1_048_576L,
            {},
            onStop = {},
        )
    }

    @Test fun homeLoading() = shot("${prefix}_uxv1_home_loading", dark) {
        PosteScreen(state = PosteUiState(loading = true), actions = PosteActions())
    }

    @Test fun dshNotAuto() = shot("${prefix}_uxv1_dsh_not_auto", dark) {
        DshWebTab(DshWebState(DshWebStatus.FAILED, projectId = "p", failure = DshWebFailure.NOT_AUTO), "p", {}, {}, onOpenProjectMode = {})
    }

    @Test fun dshStarting() = shot("${prefix}_uxv1_dsh_starting", dark) {
        DshWebTab(DshWebState(DshWebStatus.STARTING, projectId = "p"), "p", {}, {})
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class UxV1ShotsFrLight : UxV1Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class UxV1ShotsFrDark : UxV1Shots("fr_dark", true)
