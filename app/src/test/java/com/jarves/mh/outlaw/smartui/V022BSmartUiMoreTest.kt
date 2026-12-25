package com.jarves.mh.outlaw.smartui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** OUTLAW 0.2.2 C: every new `outlaw-ui` type parses, and broken ones fall back to text (null). */
class V022BSmartUiMoreTest {
    private fun one(json: String) = SmartUi.parse(json)?.blocks?.single()

    @Test fun code() {
        val b = one("""{"v":1,"type":"code","title":"Build","lang":"bash","code":"./gradlew assembleDebug\n"}""") as SmartUiMore.Code
        assertEquals("bash", b.language); assertEquals("./gradlew assembleDebug", b.code)
        assertNull(one("""{"v":1,"type":"code","code":""}"""))
    }

    @Test fun images() {
        val b = one("""{"v":1,"type":"images","images":[{"src":"shots/home.png","caption":"Accueil"},"https://example.com/a.jpg",{"src":"javascript:x"}]}""") as SmartUiMore.Images
        assertEquals(listOf("shots/home.png", "https://example.com/a.jpg"), b.images.map { it.src })
        assertEquals("Accueil", b.images[0].caption)
        assertNull(one("""{"v":1,"type":"images","images":[]}"""))
    }

    @Test fun link() {
        val b = one("""{"v":1,"type":"link","url":"https://www.kotlinlang.org/docs","title":"Docs"}""") as SmartUiMore.Link
        assertEquals("kotlinlang.org", b.site); assertEquals("Docs", b.title)
        assertNull(one("""{"v":1,"type":"link","url":"file:///etc/passwd"}"""))
    }

    @Test fun progress() {
        assertEquals(0.6, (one("""{"v":1,"type":"progress","value":60,"label":"Tests"}""") as SmartUiMore.Progress).value, 1e-9)
        assertEquals(1.0, (one("""{"v":1,"type":"progress","value":150}""") as SmartUiMore.Progress).value, 1e-9)
        assertNull(one("""{"v":1,"type":"progress"}"""))
    }

    @Test fun multiSelectButtonsAndTheirAnswer() {
        val b = one("""{"v":1,"type":"buttons","id":"l","multi":true,"options":[{"id":"fr","label":"Français"},{"id":"en","label":"Anglais"}]}""") as SmartUi.Buttons
        assertTrue(b.multi)
        assertEquals("[outlaw-ui:l] Français, Anglais", SmartUiMore.answer(b, b.options))
    }

    @Test fun dateTimeAndSegmentedFields() {
        val f = one("""{"v":1,"type":"form","id":"r","fields":[{"id":"d","label":"Date","kind":"date"},{"id":"h","label":"Heure","kind":"time"},{"id":"m","label":"Mode","kind":"segmented","options":["Visio","Sur place"]}]}""") as SmartUi.Form
        assertEquals(listOf("date", "time", "segmented"), f.fields.map { it.style })
        assertEquals(SmartUi.FieldKind.CHOICE, f.fields[2].kind)
        assertTrue("a date is never a secret", f.fields.none { it.secret })
    }

    @Test fun theRulesTeachEveryNewTypeWithAnExample() {
        val note = SmartUi.NOTE_ALL
        for (t in listOf("\"type\":\"code\"", "\"type\":\"images\"", "\"type\":\"link\"", "\"type\":\"progress\"", "\"multi\":true", "\"kind\":\"date\"", "\"kind\":\"segmented\"")) {
            assertTrue(t, t in note)
        }
        // Every example in the rules parses.
        note.lines().filter { it.trim().startsWith("{\"v\":1") }.forEach { assertNotNull(it, SmartUi.parse(it.trim())) }
    }

    @Test fun datesDisplay() {
        assertEquals(Triple(2026, 11, 3), com.jarves.mh.ui.smartui.SmartUiDates.ymd("2026-11-03"))
        assertNull(com.jarves.mh.ui.smartui.SmartUiDates.ymd("2026-13-03"))
        assertEquals("09:05", com.jarves.mh.ui.smartui.SmartUiDates.display("time", "9:05", null))
    }

    @Test fun asTextReadsTheNewBlocks() {
        val t = SmartUi.asText("x\n```outlaw-ui\n{\"v\":1,\"type\":\"progress\",\"label\":\"Tests\",\"value\":0.5}\n```")
        assertTrue(t, "Tests 50 %" in t)
    }
}
