package com.jarves.mh.b44

import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.smartui.SmartUi
import com.jarves.mh.ui.share.ConversationExport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B4.4 D « Interface intelligente » (Guest 2026-10-29): an agent's answer may carry a fenced ```outlaw-ui block — data
 * only, from a fixed catalogue — that the chat draws with our own components. The parser takes only valid v1 data
 * (anything else is plain text, never a crash), a tap or a form becomes the person's next message headed
 * « [outlaw-ui:<id>] », exports read the block as text, and every engine is taught the format in the chat's first message.
 */
class B44SmartUiTest {
    private fun p(json: String) = SmartUi.parse(json)

    @Test fun everyTypeOfTheCatalogueParses() {
        val card = p("""{"v":1,"type":"card","title":"Commande","subtitle":"n° 42","fields":[{"label":"Total","value":"12 €"},{"label":"Articles","value":3}]}""")!!.blocks.single() as SmartUi.Card
        assertEquals(listOf("12 €", "3"), card.fields.map { it.value })
        val table = p("""{"v":1,"type":"table","columns":["Nom","Âge"],"rows":[["Awa",31],["Tom"]]}""")!!.blocks.single() as SmartUi.Table
        assertEquals(listOf(listOf("Awa", "31"), listOf("Tom", "")), table.rows)
        val chart = p("""{"v":1,"type":"chart","chart":"line","labels":["L","M"],"series":[{"name":"ok","values":[1,2.5]}],"unit":"s"}""")!!.blocks.single() as SmartUi.Chart
        assertEquals(SmartUi.ChartKind.LINE, chart.kind)
        assertEquals(listOf(1.0, 2.5), chart.series.single().values)
        val steps = p("""{"v":1,"type":"steps","steps":[{"label":"Lire","state":"done"},{"label":"Écrire","state":"active"},{"label":"Tester"}]}""")!!.blocks.single() as SmartUi.Steps
        assertEquals(listOf(SmartUi.StepState.DONE, SmartUi.StepState.ACTIVE, SmartUi.StepState.TODO), steps.steps.map { it.state })
        val list = p("""{"v":1,"type":"checklist","id":"courses","items":[{"id":"a","label":"Lait","checked":true},{"id":"b","label":"Pain"}]}""")!!.blocks.single() as SmartUi.Checklist
        assertEquals(listOf(true, false), list.items.map { it.checked })
        val buttons = p("""{"v":1,"type":"buttons","id":"stack","options":[{"id":"kt","label":"Kotlin"},{"id":"rn","label":"React Native"}]}""")!!.blocks.single() as SmartUi.Buttons
        assertEquals("stack", buttons.id)
        val form = p("""{"v":1,"type":"form","id":"resa","title":"Réservation","fields":[{"id":"nom","label":"Nom"},{"id":"n","label":"Personnes","kind":"slider","min":1,"max":8},{"id":"t","label":"Terrasse","kind":"toggle"},{"id":"h","label":"Heure","kind":"choice","options":["19 h","21 h"]},{"id":"tel","label":"Tél.","kind":"number"}],"submit":"Réserver"}""")!!.blocks.single() as SmartUi.Form
        assertEquals(listOf(SmartUi.FieldKind.TEXT, SmartUi.FieldKind.SLIDER, SmartUi.FieldKind.TOGGLE, SmartUi.FieldKind.CHOICE, SmartUi.FieldKind.NUMBER), form.fields.map { it.kind })
        val many = p("""{"v":1,"blocks":[{"type":"card","title":"A"},{"type":"buttons","id":"x","options":[{"id":"o","label":"OK"}]}]}""")!!
        assertEquals(2, many.blocks.size)
    }

    @Test fun anythingElseIsPlainText_neverACrash() {
        for (bad in listOf(
            "", "not json", "[]", """{"type":"card","title":"no version"}""", """{"v":2,"type":"card","title":"later version"}""",
            """{"v":1,"type":"script","code":"rm -rf /"}""", """{"v":1,"type":"webview","url":"https://x"}""",
            """{"v":1,"type":"chart","labels":["a","b"],"series":[{"values":[1]}]}""",
            """{"v":1,"type":"chart","labels":["a"],"series":[{"values":["NaN"]}]}""",
            """{"v":1,"type":"buttons","id":"has space","options":[{"id":"o","label":"OK"}]}""",
            """{"v":1,"type":"buttons","id":"b","options":[]}""",
            """{"v":1,"type":"form","id":"f","fields":[{"id":"a","label":"A","kind":"choice"}]}""",
            """{"v":1,"type":"form","id":"f","fields":[{"id":"a","label":"A","kind":"slider","min":5,"max":1}]}""",
            """{"v":1,"blocks":[{"type":"buttons","id":"same","options":[{"id":"o","label":"A"}]},{"type":"checklist","id":"same","items":[{"id":"i","label":"B"}]}]}""",
            """{"v":1,"type":"table","columns":["a"],"rows":[["1","2"]]}""",
            """{"v":1,"type":"table","columns":["a"],"rows":[${(1..51).joinToString(",") { "[\"$it\"]" }}]}""",
            "{" + "\"v\":1,\"type\":\"card\",\"title\":\"" + "x".repeat(SmartUi.MAX_JSON) + "\"}",
        )) assertNull(bad.take(80), p(bad))
    }

    @Test fun aFormAnswerRoundTrips() {
        val form = p("""{"v":1,"type":"form","id":"resa","title":"Réservation","fields":[{"id":"nom","label":"Nom"},{"id":"n","label":"Personnes","kind":"slider","min":1,"max":8,"value":2},{"id":"t","label":"Terrasse","kind":"toggle"},{"id":"note","label":"Note"}]}""")!!.blocks.single() as SmartUi.Form
        val start = SmartUi.initialValues(form)
        assertEquals(mapOf("nom" to "", "n" to "2", "t" to "false", "note" to ""), start)
        val text = SmartUi.answer(form, start + mapOf("nom" to "Awa\nKoné", "t" to "true"))
        assertEquals("[outlaw-ui:resa] Réservation\n- Nom: Awa Koné\n- Personnes: 2\n- Terrasse: yes\n- Note: —", text)
        val buttons = p("""{"v":1,"type":"buttons","id":"stack","options":[{"id":"kt","label":"Kotlin"}]}""")!!.blocks.single() as SmartUi.Buttons
        assertEquals("[outlaw-ui:stack] Kotlin", SmartUi.answer(buttons, buttons.options.single()))
        val list = p("""{"v":1,"type":"checklist","id":"c","title":"Courses","items":[{"id":"a","label":"Lait"},{"id":"b","label":"Pain"}]}""")!!.blocks.single() as SmartUi.Checklist
        assertEquals("[outlaw-ui:c] Courses\n- [x] Lait\n- [ ] Pain", SmartUi.answer(list, setOf("a")))
    }

    /** Design review MUST 2: the answer reads in the person's language — Oui/Non, « label : valeur » with its NBSP, « 2,5 ». */
    @Test fun aFormAnswerReadsInThePersonsLanguage() {
        val form = p("""{"v":1,"type":"form","id":"resa","fields":[{"id":"n","label":"Personnes","kind":"slider","min":0,"max":5,"step":0.5,"value":2.5},{"id":"t","label":"Terrasse","kind":"toggle"},{"id":"v","label":"Voiture","kind":"toggle"}]}""")!!.blocks.single() as SmartUi.Form
        val fr = SmartUi.AnswerLabels("Oui", "Non", "%1\$s\u00A0: %2\$s", java.util.Locale.FRENCH)
        val text = SmartUi.answer(form, SmartUi.initialValues(form) + ("t" to "true"), fr)
        assertEquals("[outlaw-ui:resa]\n- Personnes\u00A0: 2,5\n- Terrasse\u00A0: Oui\n- Voiture\u00A0: Non", text)
        assertFalse("true" in text || "false" in text)
        assertEquals("2.5", SmartUi.displayNumber(2.5, null))
        assertEquals("1 234,5", SmartUi.displayNumber(1234.5, java.util.Locale.FRENCH).replace('\u202F', ' ').replace('\u00A0', ' '))
    }

    /** Design review MUST 1: the « [outlaw-ui:id] » head is for the engine; the person reads their words only. */
    @Test fun theAnswerHeadIsHiddenFromThePerson() {
        assertEquals("[outlaw-ui:stack]" to "Kotlin", SmartUi.splitAnswer("[outlaw-ui:stack] Kotlin"))
        assertEquals("Réservation\n- Nom: Awa", SmartUi.stripAnswerHead("[outlaw-ui:resa] Réservation\n- Nom: Awa"))
        assertEquals("un message [outlaw-ui:x] au milieu", SmartUi.stripAnswerHead("un message [outlaw-ui:x] au milieu"))
        assertEquals("" to "Bonjour", SmartUi.splitAnswer("Bonjour"))
        val lines = ConversationExport.lines(listOf(ChatMessage(id = "u", fromUser = true, text = "[outlaw-ui:stack] Kotlin")), ConversationExport.Labels("Toi", "Agent"))
        assertEquals("Kotlin", lines.single().text)
        assertEquals("Kotlin", com.jarves.mh.outlaw.agents.AgentCards.preview("[outlaw-ui:stack] Kotlin"))
    }

    /** Design review SHOULD 20: an empty form cannot be sent (a column of « — »); toggles and sliders always hold a value. */
    @Test fun anEmptyFormCannotBeSent() {
        val form = p("""{"v":1,"type":"form","id":"f","fields":[{"id":"a","label":"Nom"},{"id":"t","label":"T","kind":"toggle"}]}""")!!.blocks.single() as SmartUi.Form
        assertFalse(SmartUi.canSend(form, SmartUi.initialValues(form)))
        assertFalse(SmartUi.canSend(form, mapOf("a" to "  ")))
        assertTrue(SmartUi.canSend(form, mapOf("a" to "Awa")))
        val toggles = p("""{"v":1,"type":"form","id":"g","fields":[{"id":"t","label":"T","kind":"toggle"}]}""")!!.blocks.single() as SmartUi.Form
        assertTrue(SmartUi.canSend(toggles, SmartUi.initialValues(toggles)))
    }

    /**
     * Code review SHOULD 10: a label shows exactly what it sends — no bidi override, isolate, mark or zero-width
     * character, no line break; a card's value may keep its lines.
     */
    @Test fun labelsCarryNoInvisibleCharacters() {
        val b = p("""{"v":1,"type":"buttons","id":"x","title":"Choisis\nvite","options":[{"id":"a","label":"Pay\u202Eemos\u202C\u200B"},{"id":"b","label":"\u2066OK\u2069\u200E"}]}""")!!.blocks.single() as SmartUi.Buttons
        assertEquals(listOf("Payemos", "OK"), b.options.map { it.label })
        assertEquals("Choisis vite", b.title)
        val card = p("""{"v":1,"type":"card","fields":[{"label":"Adresse\n2","value":"1 rue A\n75001 Paris"}]}""")!!.blocks.single() as SmartUi.Card
        assertEquals("Adresse 2", card.fields.single().label)
        assertEquals("1 rue A\n75001 Paris", card.fields.single().value)
        assertEquals("क्\u200Dष", SmartUi.clean("क्\u200Dष"))
    }

    @Test fun exportsReadTheBlockAsText() {
        val msg = "Voici :\n\n```outlaw-ui\n{\"v\":1,\"type\":\"table\",\"columns\":[\"Nom\",\"Âge\"],\"rows\":[[\"Awa\",31]]}\n```\n\nEt du code :\n\n```kotlin\nval x = 1\n```"
        val text = SmartUi.asText(msg)
        assertFalse(text, "\"columns\"" in text)
        assertTrue(text, "| Nom | Âge |" in text && "| Awa | 31 |" in text)
        assertTrue("other code blocks stay", "```kotlin\nval x = 1\n```" in text)
        val broken = "```outlaw-ui\n{oops\n```"
        assertEquals("an invalid block is kept as written", broken, SmartUi.asText(broken))
        val md = ConversationExport.markdown("t", ConversationExport.lines(listOf(ChatMessage(fromUser = false, text = msg)), ConversationExport.Labels("Toi", "Jules")))
        assertTrue(md, "| Awa | 31 |" in md)
        // The agents list previews a block by its title, never its JSON.
        val pv = com.jarves.mh.outlaw.agents.AgentCards.preview("Voici\n```outlaw-ui\n{\"v\":1,\"type\":\"card\",\"title\":\"Commande 42\"}\n```")
        assertEquals("Voici Commande 42", pv)
    }

    @Test fun everyEngineIsTaughtTheFormatOnce() {
        val note = SmartUi.NOTE
        assertTrue("```outlaw-ui" in note && "[outlaw-ui:<id>]" in note)
        for (t in listOf("card", "table", "chart", "steps", "checklist", "buttons", "form")) assertTrue(t, "$t {" in note)
        // Both examples in the note are valid UI.
        val examples = Regex("```outlaw-ui\\n(.*?)\\n```", RegexOption.DOT_MATCHES_ALL).findAll(note).map { it.groupValues[1] }.toList()
        assertEquals(2, examples.size)
        examples.forEach { assertNotNull(it, p(it)) }
        assertTrue(note.length < 2_000)
        val wrapped = SmartUi.withNote(com.jarves.mh.model.PromptWrap("Persona\n", "\nFin"))
        assertTrue(wrapped.before.startsWith(note) && wrapped.before.endsWith("Persona\n") && wrapped.after == "\nFin")
        val session = File("src/main/java/com/jarves/mh/session/ChatSession.kt").readText()
        assertTrue("the chat's first message carries the host's note", "SmartUi.withNote" in session && "host.conversationNote()" in session)
        val app = File("src/main/java/com/jarves/mh/ui/VmSessionHost.kt").readText()
        assertTrue("the app's host teaches SmartUi.NOTE", Regex("override fun conversationNote\\(\\)[^\\n]*SmartUi\\.NOTE").containsMatchIn(app))
    }

    @Test fun theChatDrawsTheBlock() {
        val md = File("src/main/java/com/jarves/mh/ui/MarkdownText.kt").readText()
        assertTrue("MarkdownText draws an outlaw-ui block", "SmartUi.isUiLang" in md && "SmartUiBlock" in md)
    }
}
