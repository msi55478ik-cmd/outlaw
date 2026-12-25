package com.jarves.mh.ui.nav

import com.jarves.mh.ui.design.OutlawIcons
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Settings as SettingsIcon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.jarves.mh.R
import com.jarves.mh.ui.design.ios.LocalTopLevelTabBar
import com.jarves.mh.ui.design.ios.OutlawTab
import com.jarves.mh.ui.design.ios.OutlawTabBar
import com.jarves.mh.ui.design.ios.TopLevelTabBar

/**
 * The app's four top-level tabs, in order. UXV1 (D-UXV1-1, replaces DSP-1's Projets · Moteurs · Hermes · Réglages):
 * chat first — Discussions (the home) · Projets · Agents (engines, Hermes, MCP and the rest live there) · Réglages.
 */
enum class TopTab(val key: String) { DISCUSSIONS("discussions"), PROJETS("projets"), AGENTS("agents"), REGLAGES("reglages") }

/** The pure rules between the tab bar and the back stack (unit-tested without Compose). */
object TopLevelNav {
    /** The tab a destination belongs to; null = a pushed page with no tab bar (the Mission chat owns the bottom edge). */
    fun tabOf(dest: NavDestination?): TopTab? = when {
        dest == null -> null
        dest.hasRoute<Poste>() -> TopTab.DISCUSSIONS
        dest.hasRoute<ProjectsTab>() -> TopTab.PROJETS
        // UXV1: the engines page and Hermes are pages of the Agents tab.
        dest.hasRoute<AgentsHub>() || dest.hasRoute<Agent>() || dest.hasRoute<HermesTab>() -> TopTab.AGENTS
        dest.hasRoute<Settings>() || dest.hasRoute<MemoryFromSettings>() -> TopTab.REGLAGES
        else -> null
    }

    /** Tabs are siblings above the home ([Poste]): selecting one replaces what is above Poste, so back goes home. */
    fun select(nav: NavHostController, tab: TopTab) {
        if (tab == TopTab.DISCUSSIONS) {
            nav.popBackStack<Poste>(inclusive = false)
            return
        }
        val route: Any = when (tab) {
            TopTab.PROJETS -> ProjectsTab
            TopTab.AGENTS -> AgentsHub
            else -> Settings()
        }
        nav.navigate(route) {
            popUpTo<Poste>()
            launchSingleTop = true
        }
    }
}

/**
 * The four top-level tabs exactly as the shell shows them (UxA P1: the design-system goldens draw this same list, so
 * the reviewed tab bar is the shipped one, not a mock-up).
 */
@Composable
fun outlawTopLevelTabs(): List<OutlawTab> = listOf(
    OutlawTab(TopTab.DISCUSSIONS.key, stringResource(R.string.uxv1_tab_discussions), Icons.Outlined.ChatBubbleOutline),
    OutlawTab(TopTab.PROJETS.key, stringResource(R.string.tab_projects), Icons.Outlined.Folder),
    OutlawTab(TopTab.AGENTS.key, stringResource(R.string.uxv1_tab_agents), OutlawIcons.Bot),
    OutlawTab(TopTab.REGLAGES.key, stringResource(R.string.n_settings_cd), Icons.Outlined.SettingsIcon),
)

/**
 * OBSIDIAN (spec v2.0.0 « no_bottom_tab_bar »): the top-level shell has NO tab bar any more. It hosts the 84 % slide-over
 * drawer ([com.jarves.mh.ui.obsidian.ObsidianDrawerHost]) that replaces the four tabs (sessions, projects, the bento
 * Moteurs · Linux · Hermes · Studio, Réglages); pages read [com.jarves.mh.ui.obsidian.LocalObsidianDrawer] for their ≡.
 * [LocalTopLevelTabBar] is provided as null, so a page that used to draw the glass tab bar draws nothing.
 */
@Composable
fun OutlawTopLevelShell(
    drawer: com.jarves.mh.ui.obsidian.ObsidianDrawerState,
    drawerContent: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalTopLevelTabBar provides null, com.jarves.mh.ui.obsidian.LocalObsidianDrawer provides drawer) {
        com.jarves.mh.ui.obsidian.ObsidianDrawerHost(drawer, drawerContent) { content() }
    }
}

const val TOP_LEVEL_TAB_BAR_TAG = "top-level-tab-bar"
