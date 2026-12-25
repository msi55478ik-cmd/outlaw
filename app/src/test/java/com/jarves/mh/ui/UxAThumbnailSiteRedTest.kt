package com.jarves.mh.ui

import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * DR-UXA MUST 6 red-first guard (old API only): a web image tile names the site it comes from, so it never
 * reads like the missing-image tile. Fails on 3f049946 (no image tiles, and no site on the tile).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UxAThumbnailSiteRedTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()

    @Test
    fun aWebImageTileShowsItsSite() {
        compose.setContent { PocketTheme { MarkdownText("![Écran d’accueil](https://www.outlaw.sites.tab.bot/shots/home.png)") } }
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithText("outlaw.sites.tab.bot").fetchSemanticsNodes().size)
    }
}
