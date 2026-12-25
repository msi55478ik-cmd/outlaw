package com.jarves.mh.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertCountEquals
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.ui.v022.SearchSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 0.2.2 item 2 (Muse + Hark): the search card while it runs, its sources, and « A cherché · N sources › » after. */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022SearchCardTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun search(q: String, out: String?, done: Boolean = true) =
        ActivityItem(title = "Search web", detail = q, kind = ActivityKind.TOOL, tool = "Search web", output = out, isComplete = done)

    private val five = """
        [Météo Abidjan - Le Monde](https://www.lemonde.fr/meteo/abidjan)
        {"title":"Prévisions 10 jours","url":"https://meteo.fr/ci/abidjan"}
        Abidjan weather today
        https://weather.com/fr-CI/abidjan
        - Title: Pluie à Abidjan https://www.rfi.fr/fr/afrique/pluie
        [Wikipédia](https://fr.wikipedia.org/wiki/Abidjan) [Le Monde bis](https://www.lemonde.fr/autre)
    """.trimIndent()

    @Test fun sourcesAreParsedOnePerSiteWithTheirTitles() {
        val s = SearchSources.parse(five)
        assertEquals(listOf("lemonde.fr", "meteo.fr", "weather.com", "rfi.fr", "fr.wikipedia.org"), s.map { it.host })
        assertEquals("Météo Abidjan - Le Monde", s[0].title)
        assertEquals("Prévisions 10 jours", s[1].title)
        assertEquals("Abidjan weather today", s[2].title)
        assertEquals("Pluie à Abidjan", s[3].title)
        assertEquals("wikipedia.org", com.jarves.mh.ui.v022.siteName("fr.wikipedia.org"))
        assertTrue(SearchSources.parse("").isEmpty())
    }

    @Test fun theTurnFoldsItsSearchesIntoOne() {
        val items = listOf(search("météo Abidjan", five), ActivityItem(title = "Bash", detail = "ls", kind = ActivityKind.TOOL, tool = "Bash"), search("pluie demain Abidjan", null, done = false))
        val s = SearchSources.of(items)!!
        assertEquals("pluie demain Abidjan", s.query)
        assertEquals(5, s.sources.size)
        assertTrue(s.running)
        assertNull(SearchSources.of(items.subList(1, 2)))
    }

    @Test fun theCardShowsThreeSourcesPlusTheRestAndNoUrl() {
        val s = SearchSources.of(listOf(search("météo Abidjan", five, done = false)))!!
        compose.setContent { ScreenshotFrame(false) { com.jarves.mh.ui.v022.SearchCard(s) } }
        compose.onNodeWithText("Recherche…").assertIsDisplayed()
        compose.onNodeWithText("« météo Abidjan »").assertIsDisplayed()
        compose.onAllNodesWithTag(com.jarves.mh.ui.v022.V022_SEARCH_SOURCE_TAG).assertCountEquals(3)
        compose.onNodeWithText("+2 sources").assertIsDisplayed()
        compose.onNodeWithText("http", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Search web", substring = true).assertDoesNotExist()
    }

    @Test fun afterTheTurnItFoldsToOneLine() {
        val s = SearchSources.of(listOf(search("météo Abidjan", five)))!!
        assertFalse(s.running)
        compose.setContent { ScreenshotFrame(false) { com.jarves.mh.ui.v022.SearchDoneLine(s) } }
        compose.onNodeWithText("Recherche").assertDoesNotExist()
        compose.onNodeWithText("A cherché · 5 sources").performClick()
        compose.onNodeWithText("Météo Abidjan - Le Monde").assertIsDisplayed()
    }
}
