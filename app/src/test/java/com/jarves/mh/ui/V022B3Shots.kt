package com.jarves.mh.ui

import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.outlaw.connect.ConnectorId
import com.jarves.mh.outlaw.connect.ConnectorStatus
import com.jarves.mh.outlaw.connect.PluginGuide
import com.jarves.mh.ui.connect.ConnectorsUi
import org.junit.Test
import org.robolectric.annotation.Config

/** OUTLAW 0.2.2 builder B3 goldens (fr light + fr dark; Arabic RTL under the fr_dark prefix). */
internal val V022B3_GOLDEN_SHOTS = listOf("plugins", "plugins_connected", "plugin_page", "plugin_builtin", "computer_idle", "computer_running", "takeover")
    .flatMap { listOf("_v022b3_$it", "_v022b3_ar_$it") }.toSet()

abstract class V022B3Shots(private val variant: String, private val dark: Boolean, protected val tag: String = "") : ScreenshotBase() {
    protected fun n(s: String) = "${variant}_v022b3_$tag$s"
    protected fun golden(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        shot(name, dark, checkContrast = true, content = content)
        if (V022B3_GOLDEN_SHOTS.any { s -> GOLDEN_PREFIXES.any { p -> name == p + s } }) compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    private val plugins = ConnectorsUi(statuses = mapOf(ConnectorId.GITHUB to ConnectorStatus(true, "guest-dev", 1L)))

    /** Hark « Connecteurs » / ChatGPT « Plugins »: search, Disponible / Connectés, sections, logo + name + one line + Connecter. */
    @Test fun plugins() = golden(n("plugins")) { com.jarves.mh.ui.connect.ConnectorsScreen(plugins, onOpen = {}, onBack = {}) }

    @Test fun pluginsConnected() = golden(n("plugins_connected")) {
        com.jarves.mh.ui.connect.ConnectorsScreen(plugins, onOpen = {}, onBack = {}, initialChip = com.jarves.mh.outlaw.connect.ConnectCatalog.Chip.Connected)
    }

    /** A plugin's page before connecting: what it does, the « access once » line, the form, the prompts to try. */
    @Test fun pluginPage() = golden(n("plugin_page")) {
        com.jarves.mh.ui.connect.ConnectorDetailScreen(ConnectorId.GITHUB, null, ConnectorsUi(), com.jarves.mh.ui.connect.ConnectorActions.None, onBack = {})
    }

    private val astra = com.jarves.mh.outlaw.agents.PersonalAgent("a3", "Astra", "Écrit et lance les tests.", mascot = com.jarves.mh.outlaw.agents.AgentMascot.ASTRA.name)
    private val lines = listOf("$ ./gradlew test", "> Task :app:testDebugUnitTest", "BUILD SUCCESSFUL in 41s", "$ git status --short", " M app/src/main/Main.kt")
    private fun text(id: Int, vararg a: Any) = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(id, *a)

    /** Grok-06 + Hark video 2: a dot + « Au repos · prêt », the last action, the dark live screen, quiet stats, one actions card. */
    @Test fun computerIdle() {
        golden(n("computer_idle")) {
            com.jarves.mh.ui.myagents.AgentComputerScreen(
                astra, running = false, onBack = {}, onOpenTerminal = {}, feed = com.jarves.mh.ui.myagents.AgentComputerFeed(preview = lines),
                onOpenFiles = {}, onStopAll = {},
            )
        }
        compose.onNode(androidx.compose.ui.test.hasText(text(com.jarves.mh.R.string.b3c_idle))).assertExists()
        compose.onNode(androidx.compose.ui.test.hasText(text(com.jarves.mh.R.string.b3c_last, "git status --short"))).assertExists()
        compose.onNode(androidx.compose.ui.test.hasText(text(com.jarves.mh.R.string.f22k_local))).assertDoesNotExist()
        compose.onNode(androidx.compose.ui.test.hasTestTag(com.jarves.mh.ui.myagents.AGENT_COMPUTER_FILES_TAG), useUnmergedTree = true).assertExists()
        // « Arrêter tout » only while something runs.
        compose.onNode(androidx.compose.ui.test.hasTestTag(com.jarves.mh.ui.myagents.AGENT_COMPUTER_STOP_ALL_TAG), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun computerRunning() {
        var stops = 0
        golden(n("computer_running")) {
            com.jarves.mh.ui.myagents.AgentComputerScreen(
                astra, running = true, onBack = {}, onOpenTerminal = {}, feed = com.jarves.mh.ui.myagents.AgentComputerFeed(preview = lines),
                onOpenFiles = {}, onStopAll = { stops++ },
            )
        }
        compose.onNode(androidx.compose.ui.test.hasText(text(com.jarves.mh.R.string.b3c_working))).assertExists()
        compose.onNode(androidx.compose.ui.test.hasTestTag(com.jarves.mh.ui.myagents.AGENT_COMPUTER_STOP_ALL_TAG), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        org.junit.Assert.assertEquals(1, stops)
    }

    /** Hark video 2: « C'est vous qui décidez », the floating bar, « Arrêter la tâche » at the bottom start. */
    @Test fun takeover() {
        var stopped = 0
        com.jarves.mh.outlaw.devtools.TakeOver.take()
        try {
            golden(n("takeover")) { com.jarves.mh.ui.chat.LiveBrowserScreen("Astra", onBack = {}, onStop = { stopped++ }) }
            compose.onNode(androidx.compose.ui.test.hasText(text(com.jarves.mh.R.string.b3c_take_title))).assertExists()
            compose.onNode(androidx.compose.ui.test.hasTestTag(com.jarves.mh.ui.chat.LIVE_SCREEN_BAR_TAG), useUnmergedTree = true).assertExists()
            compose.onNode(androidx.compose.ui.test.hasTestTag(com.jarves.mh.ui.chat.LIVE_SCREEN_STOP_TAG), useUnmergedTree = true).performClick()
            compose.waitForIdle()
            org.junit.Assert.assertEquals(1, stopped)
        } finally {
            com.jarves.mh.outlaw.devtools.TakeOver.giveBack()
        }
    }

    @Test fun pluginBuiltin() = golden(n("plugin_builtin")) { com.jarves.mh.ui.connect.PluginBuiltinPage(PluginGuide.Builtin.WEATHER, onBack = {}) }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022B3ShotsFrLight : V022B3Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V022B3ShotsFrDark : V022B3Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V022B3ShotsArDark : V022B3Shots("fr_dark", true, "ar_")
