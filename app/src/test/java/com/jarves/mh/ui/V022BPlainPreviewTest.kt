package com.jarves.mh.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** OUTLAW 0.2.2 K: no preview path ever shows a raw outlaw-* fence or JSON. */
class V022BPlainPreviewTest {
    private val fr = PlainPreview.labels(java.util.Locale.FRENCH)
    private val tasks = "Je m'y mets.\n```outlaw-tasks\n{\"id\":\"t2\",\"items\":[\"Éplucher\",\"Couper\",\"Cuire\",\"Servir\"]}\n```"
    private val cutOpen = "Je m'y mets.\n``outlaw-tasks {\"id\":\"t2\",\"items\":[\"Éplucher le"
    private val table = "```outlaw-ui\n{\"v\":1,\"type\":\"table\",\"title\":\"Défauts d'intégration\",\"columns\":[\"a\"],\"rows\":[[\"b\"]]}\n```"
    private val choice = "```outlaw-ui\n{\"v\":1,\"type\":\"buttons\",\"id\":\"q\",\"title\":\"Quelle base ?\",\"options\":[{\"id\":\"a\",\"label\":\"A\"}]}\n```"

    private fun clean(s: String) = !s.contains("```") && !s.contains("``") && !s.contains("outlaw-") && !s.contains("{\"")

    @Test fun labelsInsteadOfFences() {
        assertEquals("Je m'y mets.\nListe de tâches · 4 étapes", PlainPreview.of(tasks, fr))
        assertEquals("Je m'y mets.\nListe de tâches · 1 étapes".substringBefore(" ·"), PlainPreview.of(cutOpen, fr).substringBefore(" ·"))
        assertEquals("Tableau · Défauts d'intégration", PlainPreview.of(table, fr))
        assertEquals("Choix : Quelle base ?", PlainPreview.of(choice, fr))
        assertEquals("Voilà.", PlainPreview.of("Voilà.\n```outlaw-title\nAppli recettes\n```", fr))
    }

    @Test fun everyPreviewPathIsClean() {
        for (m in listOf(tasks, cutOpen, table, choice)) {
            val paths = mapOf(
                "reply quote" to ReplyQuote.snippet(m),
                "reply line" to PlainPreview.line(m),
                "agents list" to com.jarves.mh.outlaw.agents.AgentCards.preview(m),
                "bubble quote of a stored reply" to ReplyQuote.parse(ReplyQuote.compose(m, "ok")).first.orEmpty(),
            )
            for ((path, s) in paths) assertTrue("$path: $s", clean(s))
        }
    }

    @Test fun theQuoteChipIsNotAWhatsAppStripe() {
        val src = java.io.File("src/main/java/com/jarves/mh/ui/ReplyQuote.kt").readText()
        val strip = src.substring(src.indexOf("internal fun ReplyStrip"), src.indexOf("internal fun BubbleQuote"))
        assertFalse("no coloured stripe", "c.accent)" in strip)
        assertFalse("no sender name", "o11_reply_to_agent" in strip)
        assertTrue("12 dp chip", "RoundedCornerShape(12.dp)" in strip)
    }
}
