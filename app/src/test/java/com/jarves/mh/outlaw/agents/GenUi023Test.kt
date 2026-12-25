package com.jarves.mh.outlaw.agents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.3 generative-UI cards (CopilotKit table / citations / file, ported): parsing rules and their safety limits. */
class GenUi023Test {
    @Test fun tableKeepsAtMostFourColumnsAndEightRows() {
        val rows = (1..12).joinToString(",") { "[\"r$it\",\"a\",\"b\",\"c\",\"d\"]" }
        val t = AgentCards.parse("outlaw-table", "{\"columns\":[\"A\",\"B\",\"C\",\"D\",\"E\"],\"rows\":[$rows]}") as AgentTable
        assertEquals(4, t.columns.size)
        assertEquals(8, t.rows.size)
        assertEquals(listOf("r1", "a", "b", "c"), t.rows[0])
    }

    @Test fun aTableNeedsTwoColumnsAndARow() {
        assertNull(AgentCards.parse("outlaw-table", "{\"columns\":[\"A\"],\"rows\":[[\"x\"]]}"))
        assertNull(AgentCards.parse("outlaw-table", "{\"columns\":[\"A\",\"B\"],\"rows\":[]}"))
    }

    @Test fun sourcesAreWebLinksOnly() {
        val s = AgentCards.parse("outlaw-sources", "{\"items\":[{\"title\":\"Le Monde\",\"url\":\"https://www.lemonde.fr/x\"},{\"title\":\"bad\",\"url\":\"javascript:alert(1)\"},{\"title\":\"f\",\"url\":\"file:///etc/passwd\"}]}") as AgentSources
        assertEquals(1, s.items.size)
        assertEquals("lemonde.fr", s.items[0].domain)
        assertNull(AgentCards.parse("outlaw-sources", "{\"items\":[{\"url\":\"intent://x\"}]}"))
    }

    @Test fun aFileShowsItsKindAndOpensOnlyAWebLink() {
        val f = AgentCards.parse("outlaw-file", "{\"name\":\"../../devis.pdf\",\"size\":\"240 Ko\",\"url\":\"content://x\"}") as AgentFile
        assertEquals("devis.pdf", f.name)
        assertEquals("PDF", f.kind)
        assertNull("only http(s) opens", f.url)
    }

    @Test fun theBriefNamesTheNewCards() {
        val b = AgentCards.briefHints(emptyList())
        assertTrue(b.contains("outlaw-table, -sources, -file"))
    }
}
