package com.jarves.mh.ui

import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.engines.EngineInputs
import com.jarves.mh.ui.engines.buildEngineRows
import com.jarves.mh.ui.firstrun.DownloadPhase
import com.jarves.mh.ui.firstrun.FirstRunEngineStep
import com.jarves.mh.ui.firstrun.FirstRunLanguageStep
import com.jarves.mh.ui.firstrun.FirstRunRuntimeStep
import com.jarves.mh.ui.firstrun.RuntimeDownloadUi
import com.jarves.mh.ui.projects.ProjectDraft
import com.jarves.mh.ui.projects.ProjectSheet
import com.jarves.mh.ui.projects.ProjectSource
import org.junit.Test
import org.robolectric.annotation.Config

/** S2 goldens: every first-run step, light/dark, font 1.5 and Arabic RTL ([variant] goes inside the golden name). */
abstract class FirstRunShots(private val prefix: String, private val variant: String, private val dark: Boolean) : ScreenshotBase() {
    private fun name(id: String) = "${prefix}_s2_$variant$id"
    private val mb = 1_048_576L
    private val rows get() = buildEngineRows(EngineInputs(AppUiState())).filter { it.id.agent != null }

    @Test fun language() = shot(name("language"), dark) { FirstRunLanguageStep("fr", {}, {}) }
    @Test fun engine() = shot(name("engine"), dark) { FirstRunEngineStep(rows, EngineId.OUTLAW, {}, {}) }
    @Test fun runtimeStart() = shot(name("runtime_start"), dark) { FirstRunRuntimeStep(RuntimeDownloadUi(DownloadPhase.NOT_STARTED), 212 * mb, {}) }
    @Test fun runtimeDownloading() = shot(name("runtime_downloading"), dark) {
        FirstRunRuntimeStep(RuntimeDownloadUi(DownloadPhase.DOWNLOADING, 88 * mb, 212 * mb, 0.1f), 212 * mb, {})
    }
    @Test fun runtimeWeak() = shot(name("runtime_weak"), dark) {
        FirstRunRuntimeStep(RuntimeDownloadUi(DownloadPhase.WEAK_NETWORK, 88 * mb, 212 * mb, 0.1f), 212 * mb, {})
    }
    @Test fun runtimeInterrupted() = shot(name("runtime_interrupted"), dark) {
        FirstRunRuntimeStep(RuntimeDownloadUi(DownloadPhase.INTERRUPTED, 120 * mb, 212 * mb, 0.15f), 212 * mb, {})
    }
    @Test fun projectSheet() = shot(name("project_sheet"), dark) {
        ProjectSheet(ProjectDraft(name = "Mon site"), emptySet(), false, null, {}, {}, {}, {}, {})
    }
    @Test fun projectSheetGit() = shot(name("project_git"), dark) {
        ProjectSheet(ProjectDraft(source = ProjectSource.GIT, gitUrl = "https://github.com/outlaw/demo.git"), emptySet(), false, null, {}, {}, {}, {}, {})
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class FirstRunShotsFrLight : FirstRunShots("fr_light", "", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class FirstRunShotsFrDark : FirstRunShots("fr_dark", "", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class FirstRunShotsFrLightLargeFont : FirstRunShots("fr_light", "font150_", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class FirstRunShotsFrDarkLargeFont : FirstRunShots("fr_dark", "font150_", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class FirstRunShotsArDark : FirstRunShots("fr_dark", "ar_", true)
