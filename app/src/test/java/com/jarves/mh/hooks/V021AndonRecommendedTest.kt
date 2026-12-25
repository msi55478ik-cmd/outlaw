package com.jarves.mh.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** OUTLAW 0.2.1 (Antigravity: questions docked above the composer, the recommended answer first). */
class V021AndonRecommendedTest {
    @Test fun theMarkedOptionGoesFirstWithoutItsMark() {
        val q = AndonProtocol.parse("demo__q1.json", """{"type":"question","question":"Quelle base ?","options":["SQLite","*Postgres","Mongo"]}""", 1L)!!
        assertEquals(listOf("Postgres", "SQLite", "Mongo"), q.options)
        assertEquals("Postgres", q.recommended)
        val r = AndonProtocol.recommendedFirst(listOf("Oui", "Non (recommandé)"))
        assertEquals(listOf("Non", "Oui") to "Non", r)
    }

    @Test fun noMarkKeepsTheOrderAndOnlyTheFirstMarkCounts() {
        val q = AndonProtocol.parse("demo__q2.json", """{"type":"question","question":"?","options":["A","B"]}""", 1L)!!
        assertEquals(listOf("A", "B"), q.options)
        assertNull(q.recommended)
        assertEquals(listOf("B", "A") to "B", AndonProtocol.recommendedFirst(listOf("A", "*B", "*A")))
    }

    @Test fun theAgentIsToldHowToMarkIt() {
        assertTrue(AndonProtocol.RULE_TEXT.contains("`*`"))
    }
}
