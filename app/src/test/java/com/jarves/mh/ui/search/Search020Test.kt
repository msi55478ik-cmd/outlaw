package com.jarves.mh.ui.search

import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** OUTLAW 0.2.0 CO « recherche façon WhatsApp + noms de projets humains ». */
class Search020Test {
    @Test fun highlightCoversTheFoldedMatch() {
        val a = SearchWords.highlight("Réviser l’École", "ecole")
        val spans = a.spanStyles
        assertEquals(1, spans.size)
        assertEquals("École", a.text.substring(spans[0].start, spans[0].end))
        assertEquals(FontWeight.W700, spans[0].item.fontWeight)
    }

    @Test fun everyMatchIsBoldCaseIgnored() {
        val a = SearchWords.highlight("Mail, mail et MAIL", "mail")
        assertEquals(3, a.spanStyles.size)
    }

    @Test fun blankQueryBoldsNothing() {
        assertTrue(SearchWords.highlight("Jules", " ").spanStyles.isEmpty())
    }

    @Test fun folderNamesReadAsWords() {
        assertEquals("Site boulangerie", SearchWords.humanProjectName("site-boulangerie"))
        assertEquals("Outlaw demo app", SearchWords.humanProjectName("outlaw_demo-app"))
        assertEquals("Site de la boulangerie", SearchWords.humanProjectName("Site de la boulangerie"))
        assertEquals("momo", SearchWords.humanProjectName("momo"))
    }

    @Test fun noRowShowsASlugWhenANameExists() {
        val slug = Regex("^[a-z0-9]+(-[a-z0-9]+)+$")
        listOf("site-boulangerie", "api-v2-test", "a-b").forEach { assertTrue(!slug.matches(SearchWords.humanProjectName(it))) }
    }
}
