package com.jarves.mh.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import org.junit.Assert.assertEquals
import org.junit.Test

/** UxA A2: links in answers are real links — [texte](url) and bare https://… — and only web addresses ever are. */
class UxAMarkdownLinksTest {

    private fun links(md: String): List<Triple<String, String, Int>> {
        val s = buildInlineMarkdown(md, Color.LightGray, Color.Black, Color.Blue, rtl = false)
        return s.getLinkAnnotations(0, s.length).map { r ->
            Triple(s.text.substring(r.start, r.end), (r.item as LinkAnnotation.Url).url, r.start)
        }
    }

    @Test
    fun markdownLinkKeepsItsLabelAndOpensItsUrl() {
        val s = buildInlineMarkdown("Lis [la doc](https://developer.android.com/guide) puis reviens.", Color.LightGray, Color.Black, Color.Blue, false)
        assertEquals("Lis la doc puis reviens.", s.text)
        assertEquals(listOf(Triple("la doc", "https://developer.android.com/guide", 4)), links("Lis [la doc](https://developer.android.com/guide) puis reviens."))
    }

    @Test
    fun bareAddressesAreTappableWithoutTheirSentencePunctuation() {
        assertEquals(
            listOf(Triple("https://x.fr/doc", "https://x.fr/doc", 5)),
            links("Voir https://x.fr/doc."),
        )
        assertEquals(
            listOf(Triple("https://fr.wikipedia.org/wiki/Paris_(ville)", "https://fr.wikipedia.org/wiki/Paris_(ville)", 1)),
            links("(https://fr.wikipedia.org/wiki/Paris_(ville))"),
        )
        // Underscores and stars inside an address are part of it, not bold or italic.
        assertEquals(listOf("https://a.io/x__y/z"), links("https://a.io/x__y/z ok").map { it.second })
    }

    @Test
    fun onlyWebAddressesBecomeLinks() {
        assertEquals(emptyList<Triple<String, String, Int>>(), links("[clique](javascript:alert(1)) [f](file:///sdcard/x) [i](intent://x) [r](./README.md)"))
        assertEquals("clique", buildInlineMarkdown("[clique](javascript:alert)", Color.LightGray, Color.Black, Color.Blue, false).text)
        assertEquals(emptyList<Triple<String, String, Int>>(), links("monhttps://x.fr et ftp://x.fr et https://"))
    }
}
