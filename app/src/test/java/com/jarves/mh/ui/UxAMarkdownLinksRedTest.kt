package com.jarves.mh.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * UxA A2, red-first on the old API (MarkdownText only): tapping a link in an answer opens it through the platform
 * URI handler. On 3f049946 a [texte](url) label was only coloured and a bare address was plain text: nothing opened.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr")
class UxAMarkdownLinksRedTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()

    private fun tapOpens(markdown: String, visible: String): List<String> {
        val opened = mutableListOf<String>()
        val handler = object : UriHandler { override fun openUri(uri: String) { opened += uri } }
        compose.setContent {
            PocketTheme { CompositionLocalProvider(LocalUriHandler provides handler) { MarkdownText(markdown) } }
        }
        compose.waitForIdle()
        // The paragraph fills the bubble width: tap on the first characters (the link), not the node centre.
        compose.onNodeWithText(visible).performTouchInput { click(centerLeft + Offset(12f, 0f)) }
        compose.waitForIdle()
        return opened
    }

    @Test
    fun tappingAMarkdownLinkOpensIt() {
        assertEquals(listOf("https://developer.android.com/guide"), tapOpens("[la doc Android](https://developer.android.com/guide)", "la doc Android"))
    }

    @Test
    fun tappingABareAddressOpensIt() {
        assertEquals(listOf("https://outlaw.sites.tab.bot/"), tapOpens("https://outlaw.sites.tab.bot/", "https://outlaw.sites.tab.bot/"))
    }
}
