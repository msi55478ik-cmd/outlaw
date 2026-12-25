package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.run.ScheduleRepeat
import com.jarves.mh.outlaw.run.TaskSchedule
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.v021.plugins.AutomationCard
import com.jarves.mh.ui.v021.plugins.AutomationDraft
import com.jarves.mh.ui.v021.plugins.AutomationHost
import com.jarves.mh.ui.v021.plugins.AutomationResult
import com.jarves.mh.ui.v021.plugins.LocalV021PluginHost
import com.jarves.mh.ui.v021.plugins.PluginCatalog
import com.jarves.mh.ui.v021.plugins.PluginPage
import com.jarves.mh.ui.v021.plugins.PluginProposal
import com.jarves.mh.ui.v021.plugins.PluginProposalCard
import com.jarves.mh.ui.v021.plugins.PluginStatus
import com.jarves.mh.ui.v021.plugins.PluginsScreen
import com.jarves.mh.ui.v021.plugins.V021PluginHost
import org.junit.Test
import org.robolectric.annotation.Config

/** 0.2.1 lane P goldens (fr light, fr dark, Arabic RTL under the fr_dark prefix). */
internal val V021P_GOLDEN_SHOTS = setOf(
    "_v021p_plugins", "_v021p_plugin_page", "_v021p_plugin_accounts", "_v021p_cards",
    "_v021p_ar_plugins", "_v021p_ar_plugin_page", "_v021p_ar_plugin_accounts", "_v021p_ar_cards",
)

internal fun ScreenshotBase.v021pGolden(name: String) {
    if (V021P_GOLDEN_SHOTS.any { s -> GOLDEN_PREFIXES.any { p -> name == p + s } }) compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
}

/** The statuses the shots show: two plugins in, one switched off, the rest available. */
internal val SHOT_STATUS: (String) -> PluginStatus = { id ->
    when (id) {
        "notion" -> PluginStatus.ACTIVE
        "vercel" -> PluginStatus.ACTIVE
        "sentry" -> PluginStatus.DISABLED
        else -> PluginStatus.AVAILABLE
    }
}

abstract class V021PShots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v021p_$tag$s"
    private fun golden(name: String, content: @Composable () -> Unit) { shot(name, dark, checkContrast = false, content = content); v021pGolden(name) }

    @Test fun plugins() = golden(n("plugins")) {
        PluginsScreen(PluginCatalog.load(LocalContext.current), SHOT_STATUS, onOpen = {}, onAdd = {}, onBack = {}, backLabel = "Discussion")
    }

    @Test fun pluginPage() = golden(n("plugin_page")) {
        val p = PluginCatalog.byId(PluginCatalog.load(LocalContext.current), "linear")!!
        PluginPage(p, PluginStatus.AVAILABLE, {}, {}, {}, {}, {}, {}, {}, {}, backLabel = "Plugins")
    }

    @Test fun pluginAccounts() = golden(n("plugin_accounts")) {
        val p = PluginCatalog.byId(PluginCatalog.load(LocalContext.current), "notion")!!
        PluginPage(p, PluginStatus.ACTIVE, {}, {}, {}, {}, {}, {}, {}, {}, backLabel = "Plugins", initialAccounts = true)
    }

    @Test fun cards() = golden(n("cards")) {
        val plugins = PluginCatalog.load(LocalContext.current)
        val created = TaskSchedule(
            id = "s1", projectId = "p", chatId = "c", title = "Résumé des pull requests", prompt = "Résume mes PR ouvertes",
            mode = ProjectApprovalMode.DEMANDER, hour = 8, minute = 0, repeat = ScheduleRepeat.DAILY, origin = "m2:0",
        )
        val autos = AutomationHost(
            find = { o -> created.takeIf { o == "m2:0" } }, create = { _, _ -> AutomationResult.Failed }, runNow = { true },
            edit = {}, engineLabel = "Antigravity",
        )
        val host = V021PluginHost(plugins, SHOT_STATUS, add = {}, open = {}, automations = autos)
        CompositionLocalProvider(LocalV021PluginHost provides host) {
            Column(
                Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PluginProposalCard(PluginProposal("linear", "Pour lire tes tickets ouverts et les relier aux commits de cette semaine."), "m0:0", host)
                AutomationCard(
                    AutomationDraft("Tests du matin", "Lance la suite de tests et dis-moi ce qui a cassé depuis hier.", ScheduleRepeat.WEEKDAYS, 7, 30),
                    "m1:0", autos,
                )
                AutomationCard(AutomationDraft("Résumé des pull requests", "Résume mes PR ouvertes", ScheduleRepeat.DAILY, 8, 0), "m2:0", autos)
            }
        }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021PShotsFrLight : V021PShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V021PShotsFrDark : V021PShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V021PShotsArDark : V021PShots("fr_dark", true, "ar_")
