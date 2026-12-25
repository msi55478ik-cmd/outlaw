package com.jarves.mh.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.design.ios.OutlawTab
import com.jarves.mh.ui.nav.TopTab
import com.jarves.mh.ui.nav.outlawTopLevelTabs
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * UxA P1 (DA #29/#65): the design-system goldens draw [outlawTopLevelTabs], so this pins what that list is — the
 * four tabs the shell really shows, in French, in order. (Red-first exemption: the function is new; the old golden
 * drew a hand-written mock-up « Poste / Missions / Logiciels / Réglages » that no code could be red against.)
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr")
class UxATopTabsTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()

    @Test
    fun theDesignSystemTabBarIsTheShippedOne() {
        var tabs: List<OutlawTab> = emptyList()
        compose.setContent { PocketTheme { tabs = outlawTopLevelTabs() } }
        compose.waitForIdle()
        // UXV1 (D-UXV1-1): Accueil (the chat-first home) · Projets · Agents (engines, agents, memory, MCP) · Réglages.
        // « Discussions » was cut to « Discussio » in the 360 dp bar.
        assertEquals(listOf("Accueil", "Projets", "Agents", "Réglages"), tabs.map { it.label })
        assertEquals(TopTab.entries.map { it.key }, tabs.map { it.key })
    }
}
