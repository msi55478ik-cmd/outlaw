package com.jarves.mh.ui

import androidx.compose.runtime.remember
import com.jarves.mh.ui.obsidian.DrawerActions
import com.jarves.mh.ui.obsidian.DrawerUi
import com.jarves.mh.ui.obsidian.ObsidianDrawerContent
import com.jarves.mh.ui.obsidian.ObsidianDrawerState
import com.jarves.mh.ui.obsidian.ObsidianHeader
import com.jarves.mh.ui.obsidian.ObsidianIdleHero
import com.jarves.mh.ui.poste.PosteActions
import com.jarves.mh.ui.poste.PosteComposer
import com.jarves.mh.ui.poste.PosteScreen
import com.jarves.mh.ui.poste.PosteUiState
import com.jarves.mh.ui.poste.ProjectChip
import org.junit.Rule
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * 2.1 « finesse » review shots (Guest 2026-10-25 15:47Z / 15:51Z, ChatGPT as the reference): the home, a chat with a
 * few messages, the drawer and Réglages, in fr light, fr dark, Arabic RTL dark and fr at 150 % text. Review only, under
 * build/outputs/roborazzi as fin_<variant>_<screen>.png (the before / after montages are built from them); the legibility
 * gate and the a11y survey run on each.
 */
abstract class FinesseShots(private val variant: String, private val dark: Boolean) : ScreenshotBase() {
    @get:Rule val middayClock = MiddayTimeZone()
    private fun n(s: String) = "fin_${variant}_$s"

    @Test fun home() = shot(n("home"), dark) {
        val web = ProjectChip("p1", "outlaw-web", 4)
        PosteScreen(
            PosteUiState(projects = listOf(web, ProjectChip("p2", "ttf", 2)), project = web),
            PosteActions(),
            header = { ObsidianHeader(projectName = "outlaw-web", branch = "main", onMenu = {}, onPill = {}, onNew = null, showMore = false, showPill = false) },
            idle = { ObsidianIdleHero() },
            composer = { PosteComposer("outlaw-web", { true }) },
        )
    }

    @Test fun chat() = shot(n("chat"), dark) {
        val drawer = remember { ObsidianDrawerState() }
        com.jarves.mh.ui.nav.OutlawTopLevelShell(drawer, drawerContent = {}) {
            WorkspaceScreen(state = workspaceState().copy(themeMode = if (dark) com.jarves.mh.ui.theme.AppThemeMode.DARK else com.jarves.mh.ui.theme.AppThemeMode.LIGHT))
        }
    }

    private val now = 1_792_920_600_000L
    private fun row(id: String, title: String, project: String, age: ChatAge, minutesAgo: Long, tone: com.jarves.mh.ui.poste.RowTone = com.jarves.mh.ui.poste.RowTone.Neutral) =
        com.jarves.mh.ui.poste.PosteRow(
            missionId = id, projectId = "p1", title = title, status = com.jarves.mh.ui.poste.RowStatus.Stopped, tone = tone, age = age,
            projectName = project, engine = "Antigravity", updatedAt = now - minutesAgo * 60_000L,
        )

    @Test fun drawer() = shot(n("drawer"), dark, checkContrast = false) {
        ObsidianDrawerContent(
            DrawerUi(
                groups = listOf(
                    com.jarves.mh.ui.poste.RecentGroup(null, listOf(row("m0", tr("Panier hors ligne", "Offline cart", "سلة دون اتصال"), "boutique", ChatAge.TODAY, 50).copy(pinned = true))),
                    com.jarves.mh.ui.poste.RecentGroup(ChatAge.TODAY, listOf(
                        row("m1", tr("Salut", "Hi", "مرحبا"), "ttf", ChatAge.TODAY, 5, com.jarves.mh.ui.poste.RowTone.Running),
                        row("m2", tr("Écran de démarrage", "Splash screen", "شاشة البداية"), "outlaw-web", ChatAge.TODAY, 95),
                    )),
                    com.jarves.mh.ui.poste.RecentGroup(ChatAge.YESTERDAY, listOf(row("m3", tr("Tests du formulaire", "Form tests", "اختبارات النموذج"), "ttf", ChatAge.YESTERDAY, 60 * 26))),
                ),
                proposals = 2, linuxReady = true, engineLogo = com.jarves.mh.ui.engines.BrandLogo.ANTIGRAVITY, agentCount = 6, now = now,
            ),
            DrawerActions(onDeleteSession = { _, _ -> true }, onPinSession = { _, _, _ -> }),
        )
    }

    @Test fun settings() = shot(n("settings"), dark, checkContrast = false) {
        SettingsScreen(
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
        )
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class FinesseShotsFrLight : FinesseShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class FinesseShotsFrDark : FinesseShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class FinesseShotsArDark : FinesseShots("ar_dark", true)

/** 2.2.0-beta2: the Arabic light review panel of the montages (MONTAGE.md). */
@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class FinesseShotsArLight : FinesseShots("ar_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class FinesseShotsFrDarkFont150 : FinesseShots("fr_dark_font150", true)
