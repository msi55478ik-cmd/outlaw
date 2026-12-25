package com.jarves.mh.ui

import com.jarves.mh.ui.engines.*

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.github.takahirom.roborazzi.provideRoborazziContext
import com.jarves.mh.R
import com.jarves.mh.model.AgentKind
import org.junit.Test
import org.robolectric.annotation.Config

/** Lane D 0.4 chunk D8: the opt-in Ubuntu 24.04 card (L6's LinuxUpgradeState) in Settings, on Agent, and each phase. */
abstract class D8Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun n(name: String) = "${prefix}_d8_$name"

    @Composable private fun offer(): LinuxUpgradeState = LinuxUpgradeState(
        baseLabel = stringResource(R.string.l04_linux_env_label, "Ubuntu 20.04 LTS"),
        upgradeAvailable = true,
        downloadLabel = Formatter.formatShortFileSize(LocalContext.current, 73_500_000L),
    )

    @Composable private fun after(phase: LinuxUpgradePhase, available: Boolean = false, base: String = "Ubuntu 24.04 LTS") =
        offer().copy(baseLabel = stringResource(R.string.l04_linux_env_label, base), upgradeAvailable = available, phase = phase)

    @Composable private fun running(): LinuxUpgradePhase = LinuxUpgradePhase.Running(
        message = stringResource(R.string.rt_install_downloading_named, "Ubuntu 24.04"),
        progress = 0.42f,
        indeterminate = false,
        downloadedBytes = 30_870_000L,
        totalBytes = 73_500_000L,
    )

    @Composable private fun Cards(vararg states: LinuxUpgradeState) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            states.forEach { LinuxUpgradeCard(it, onUpgrade = {}, onDismissResult = {}) }
        }
    }

    @Composable private fun Settings(state: LinuxUpgradeState) = SettingsScreen(
        state = readyState(dark),
        onSaveProvider = { _, _ -> },
        onDiscoverModels = { _, _ -> error("unused") },
        onValidateProvider = { _, _, _ -> error("unused") },
        onSetThemeMode = {},
        onPing = {},
        onClearTerminal = {},
        getSavedApiKey = { "" },
        getSavedApiKeys = { emptyList() },
        onAddApiKey = { _, _, _ -> emptyList() },
        onActivateApiKey = { _, _ -> emptyList() },
        onRemoveApiKey = { _, _ -> emptyList() },
        linuxSizeBytes = 1_288_490_188L,
        linuxUpgrade = state,
        initialFirstItem = SettingsItems.LINUX,
    )

    @Test fun settingsOffer() = shot(n("settings_linux_offer"), dark) { Settings(offer()) }
    @Test fun settingsUpgraded() = shot(n("settings_linux_current"), dark) { Settings(after(LinuxUpgradePhase.Idle)) }
    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun confirm() {
        // The dialog is its own window: the root capture (and its contrast probe) cannot see it.
        shot(n("linux_confirm_tmp"), dark, checkContrast = false) {
            Column(Modifier.padding(16.dp)) { LinuxUpgradeCard(offer(), onUpgrade = {}, onDismissResult = {}, initialConfirm = true) }
        }
        val type = if (provideRoborazziContext().options.taskType.isEnabled()) RoborazziTaskType.Record else RoborazziTaskType.None
        captureScreenRoboImage("build/outputs/roborazzi/${n("linux_confirm")}.png", RoborazziOptions(taskType = type))
    }
    @Test fun runningDone() = shot(n("linux_running_done"), dark) {
        Cards(
            after(running(), base = "Ubuntu 20.04 LTS"),
            after(LinuxUpgradePhase.Done(stringResource(R.string.l04_linux_upgrade_done, "Ubuntu 24.04 LTS"))),
        )
    }
    @Test fun rolledBackFailed() = shot(n("linux_rollback_failed"), dark) {
        Cards(
            after(LinuxUpgradePhase.RolledBack(stringResource(R.string.l04_linux_upgrade_rolled_back, "agy --version : code 127")), base = "Ubuntu 20.04 LTS"),
            after(
                LinuxUpgradePhase.Failed(stringResource(R.string.l04_linux_upgrade_no_space, "1,2 Go", "640 Mo")),
                available = true,
                base = "Ubuntu 20.04 LTS",
            ),
        )
    }
    @Test fun agentOffer() = shot(n("agent_linux_offer"), dark) {
        EnginesScreen(
            state = readyState(dark).copy(agentKind = AgentKind.ANTIGRAVITY, installedAgentVersions = mapOf(AgentKind.ANTIGRAVITY to "1.3.4")),
            onSaveProvider = { _, _ -> },
            onDiscoverModels = { _, _ -> error("unused") },
            onValidateProvider = { _, _, _ -> error("unused") },
            onPing = {},
            getSavedApiKey = { "" },
            getSavedApiKeys = { emptyList() },
            onAddApiKey = { _, _, _ -> emptyList() },
            onActivateApiKey = { _, _ -> emptyList() },
            onRemoveApiKey = { _, _ -> emptyList() },
            linuxUpgrade = offer(),
        )
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class D8ShotsFrLight : D8Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class D8ShotsFrDark : D8Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class D8ShotsEnLight : D8Shots("en_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class D8ShotsEnDark : D8Shots("en_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class D8ShotsFrLightLargeFont : D8Shots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class D8ShotsFrDarkLargeFont : D8Shots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class D8ShotsArLight : D8Shots("ar_light", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class D8ShotsArDark : D8Shots("ar_dark", true)
