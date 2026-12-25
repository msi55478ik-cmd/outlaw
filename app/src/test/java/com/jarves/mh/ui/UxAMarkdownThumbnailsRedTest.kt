package com.jarves.mh.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * UxA A3, red-first on the old API (MarkdownText only): an image line of an answer is an image tile, not raw
 * Markdown. On 3f049946 « ![Capture](https://…) » was printed as text: no tile, nothing to tap.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr")
class UxAMarkdownThumbnailsRedTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()

    @Test
    fun aWebImageLineIsATileThatOpensOnTapAndNeverShowsRawMarkdown() {
        val opened = mutableListOf<String>()
        val handler = object : UriHandler { override fun openUri(uri: String) { opened += uri } }
        compose.setContent {
            PocketTheme {
                CompositionLocalProvider(LocalUriHandler provides handler) {
                    MarkdownText("Voici l’écran :\n\n![Capture de l’accueil](https://outlaw.sites.tab.bot/shot.png)")
                }
            }
        }
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodes(hasText("![", substring = true)).fetchSemanticsNodes().size)
        compose.onNodeWithContentDescription("Capture de l’accueil").performClick()
        compose.waitForIdle()
        assertEquals(listOf("https://outlaw.sites.tab.bot/shot.png"), opened)
        // 2.2 copy cut: the tile carries no « Touche pour l’ouvrir » line — the picture is the button.
        assertEquals(0, compose.onAllNodesWithText("Touche pour l’ouvrir").fetchSemanticsNodes().size)
    }
}
