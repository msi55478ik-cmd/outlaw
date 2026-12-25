package com.jarves.mh.outlaw.genui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.5 item 7: our own A2UI v0.9 surface (Apache-2.0 spec) — flat components by id, data binding, safe catalogue. */
class V025A2uiTest {
    private val lines = listOf(
        """{"createSurface":{"surfaceId":"devis","catalogId":"outlaw"}}""",
        """{"updateComponents":{"surfaceId":"devis","components":[""" +
            """{"id":"root","component":"Card","child":"col"},""" +
            """{"id":"col","component":"Column","children":["title","total","ok"]},""" +
            """{"id":"title","component":"Text","text":"Devis pour Claire","variant":"h2"},""" +
            """{"id":"total","component":"Text","text":{"path":"/devis/total"}},""" +
            """{"id":"okLabel","component":"Text","text":"Envoyer"},""" +
            """{"id":"ok","component":"Button","child":"okLabel","action":{"name":"send","context":{"amount":{"path":"/devis/total"}}}}""" +
            """]}}""",
        """{"updateDataModel":{"surfaceId":"devis","path":"/devis/total","value":"2 400 €"}}""",
    ).joinToString("\n")

    @Test fun flatComponentsAndData() {
        val s = A2ui.parse(lines)
        assertNotNull(s); s!!
        assertEquals("devis", s.id)
        assertEquals("Card", s.root!!.type)
        assertEquals(listOf("title", "total", "ok"), s.components["col"]!!.children())
        assertEquals("2 400 €", s.text(s.components["total"]!!.props.opt("text")))
        assertEquals("[a2ui:devis] send {\"amount\":\"2 400 €\"}", A2ui.actionText(s, s.components["ok"]!!))
        assertTrue(s.errors.isEmpty())
    }

    @Test fun safeCatalogueAndBounds() {
        val bad = """{"updateComponents":{"surfaceId":"x","components":[{"id":"root","component":"Column","children":["w"]},{"id":"w","component":"WebView","url":"https://x"}]}}"""
        val s = A2ui.parse(bad)!!
        assertEquals(1, s.components.size)
        assertTrue(s.errors.single().contains("WebView"))
        assertNull("no root, nothing drawn", A2ui.parse("""{"updateComponents":{"surfaceId":"x","components":[{"id":"a","component":"Text","text":"x"}]}}"""))
        assertNull("not JSON", A2ui.parse("hello"))
        assertNull(A2ui.parse("x".repeat(A2ui.MAX_JSON + 1)))
        // A card block reaches the chat through the cards pipeline.
        assertTrue(com.jarves.mh.outlaw.agents.AgentCards.parse(A2ui.LANG, bad) is com.jarves.mh.outlaw.agents.AgentA2ui)
    }

    @Test fun readableKeepsEscapes() {
        assertEquals("{\"a\":\"2 €\"}", A2ui.readable("{\"a\":\"2 \\u20ac\"}"))
        assertEquals("an escaped backslash stays", "{\"a\":\"\\\\u20ac\"}", A2ui.readable("{\"a\":\"\\\\u20ac\"}"))
        assertEquals("a quote stays escaped", "\\u0022", A2ui.readable("\\u0022"))
    }
}
