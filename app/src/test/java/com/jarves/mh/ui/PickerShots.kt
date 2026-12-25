package com.jarves.mh.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.network.DiscoveredModel
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.ui.engines.EngineConnection
import com.jarves.mh.ui.picker.ModelPickerContent
import com.jarves.mh.ui.picker.PickerPage
import com.jarves.mh.ui.picker.PickerActions
import com.jarves.mh.ui.picker.PickerInputs
import com.jarves.mh.ui.picker.allPickerRows
import com.jarves.mh.ui.picker.buildPickerState
import com.jarves.mh.ui.picker.pickerKeysSample
import org.junit.Test
import org.robolectric.annotation.Config

/** Lane P: the « Moteur et modèle » picker, 7 engines (Claude Code in use with its catalog; Outlaw in use with its keys). */
abstract class PickerShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun golden(name: String, content: @Composable () -> Unit) {
        val n = "${prefix}_p_$name"
        shot(n, dark, content = content)
        compose.onRoot().captureRoboImage("src/test/screenshots/$n.png")
    }

    @Test fun claudeCode() = golden("picker_claude") {
        val state = buildPickerState(
            PickerInputs(
                allPickerRows(EngineId.CLAUDE_CODE), AgentKind.CLAUDE_CODE,
                provider = ProviderProfile(ProviderKind.ANTHROPIC, model = "claude-3-7-sonnet-20250219"),
                providerModels = listOf(
                    DiscoveredModel("claude-3-7-sonnet-20250219", "Claude 3.7 Sonnet (Hybrid)"),
                    DiscoveredModel("claude-3-5-haiku-20241022", "Claude 3.5 Haiku"),
                ),
            ),
        )
        ModelPickerContent(state, PickerActions()) {}
    }

    @Test fun outlaw() = golden("picker_outlaw") {
        ModelPickerContent(buildPickerState(PickerInputs(allPickerRows(EngineId.OUTLAW), AgentKind.OUTLAW, outlawKeys = pickerKeysSample)), PickerActions()) {}
    }

    // v2i: the Antigravity sheet as Guest opens it — compact « Moteur » row, « Modèle » row, Effort and Mode on ONE scroll.
    @Test fun antigravity() = golden("picker_agy") {
        ModelPickerContent(agyPickerState(), PickerActions()) { openModels ->
            ModelSheetContent(agySheet, {}, {}, {}, {}, onOpenModels = openModels)
        }
    }

    // v2i: the engine list, now a page of the sheet (back arrow; Installer / Se connecter kept).
    @Test fun enginesPage() = golden("picker_agy_engines") {
        ModelPickerContent(agyPickerState(), PickerActions(), initialPage = PickerPage.ENGINES) {}
    }

    // v2i: agy's model list, the « Modèle » page.
    @Test fun modelsPage() = golden("picker_agy_models") {
        ModelPickerContent(
            agyPickerState(), PickerActions(), initialPage = PickerPage.MODELS,
            antigravityModels = { close -> AgyModelList(agySheet, { close() }, {}) },
        ) {}
    }
}

private val agyShotModels = listOf(
    "gemini-4-argon-low", "gemini-4-argon-medium", "gemini-4-argon-high",
    "gemini-3.8-flash-low", "gemini-3.8-flash-medium", "gemini-3.8-flash-high",
    "claude-opus-5-5-low", "claude-opus-5-5-medium", "claude-opus-5-5-high",
    "claude-sonnet-5-5-low", "claude-sonnet-5-5-medium", "claude-sonnet-5-5-high", "gpt-oss-120b-medium",
)
private val agySheet = ModelSheetState(agyShotModels, "gemini-4-argon-medium", "medium", AgyMode.REVIEW, loading = false, error = null)
private fun agyPickerState() = buildPickerState(
    PickerInputs(
        allPickerRows(EngineId.ANTIGRAVITY).map { if (it.id == EngineId.ANTIGRAVITY) it.copy(connection = EngineConnection.CONNECTED) else it },
        AgentKind.ANTIGRAVITY, agyModels = agyShotModels, agyModel = "gemini-4-argon-medium",
    ),
)


@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class PickerShotsFrLight : PickerShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class PickerShotsFrDark : PickerShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class PickerShotsFrLightLargeFont : PickerShots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class PickerShotsArLight : PickerShots("ar_light", false)

/**
 * v2i: agy's content as it ships, inside « Moteur et modèle » (Antigravity in use), on the sheet's own background, for
 * the shots that used to show the standalone model sheet. [content] gets the model page opener.
 */
@Composable
internal fun AgyPickerShot(content: @Composable (openModels: () -> Unit) -> Unit) {
    androidx.compose.material3.Surface(color = com.jarves.mh.ui.design.ios.IosColors.groupedSheetBackground(com.jarves.mh.ui.theme.OutlawTheme.colors)) {
        ModelPickerContent(agyPickerState(), PickerActions(), antigravityContent = content)
    }
}
