package com.jarves.mh.outlaw.agents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 2.0.0-beta2 agents B: the agent cards' parsing, the brief hints and the store's new fields (JSON, null-safe). */
class AgentCardsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun fence(lang: String, body: String) = "```$lang\n$body\n```"

    @Test fun questionParsesWithTwoToSixOptions() {
        val q = AgentCards.parse("outlaw-question", "{\"question\":\"Quel style ?\",\"options\":[\"Sobre\",\"Coloré\",\"Rétro\",\"Néon\"]}") as AgentQuestion
        assertEquals("Quel style ?", q.question)
        assertEquals(listOf("Sobre", "Coloré", "Rétro", "Néon"), q.options)
        // One option is not a choice; more than six are cut to six.
        assertNull(AgentCards.parse("outlaw-question", "{\"question\":\"x\",\"options\":[\"seule\"]}"))
        val crowd = AgentCards.parse("outlaw-delegate", "{\"to\":[\"a\",\"b\",\"c\",\"d\",\"e\",\"f\",\"g\",\"h\"],\"message\":\"m\"}") as AgentDelegation
        assertEquals(AgentCards.MAX_RECIPIENTS, crowd.to.size)
        val many = AgentCards.parse("outlaw-question", "{\"question\":\"x\",\"options\":[\"1\",\"2\",\"3\",\"4\",\"5\",\"6\",\"7\",\"8\"]}") as AgentQuestion
        assertEquals(AgentCards.MAX_OPTIONS, many.options.size)
        assertNull(AgentCards.parse("outlaw-question", "{\"options\":[\"a\",\"b\"]}"))
    }

    @Test fun questionKeyIsStableAndDependsOnTheContent() {
        val a = AgentQuestion("Q", listOf("a", "b"))
        assertEquals(a.key, AgentQuestion("Q", listOf("a", "b")).key)
        assertTrue(a.key != AgentQuestion("Q", listOf("a", "c")).key)
    }

    @Test fun badBlocksAreNeverCardsAndNeverThrow() {
        for (body in listOf("", "not json", "[1,2]", "{", "{\"question\":null,\"options\":null}", "{\"to\":[],\"message\":\"x\"}")) {
            for (lang in AgentCards.LANGS) assertNull("$lang <$body>", AgentCards.parse(lang, body))
        }
        assertNull(AgentCards.parse("kotlin", "{\"title\":\"x\"}"))
        assertNull(AgentCards.parse("outlaw-action", "{\"title\":\"x\"}"))
    }

    @Test fun delegationReadsRecipientsAsListOrCommaString() {
        val d = AgentCards.parse("outlaw-delegate", "{\"to\":[\"@Astra\",\"Opal\",\"astra\"],\"message\":\"Teste le panier\"}") as AgentDelegation
        assertEquals(listOf("Astra", "Opal"), d.to)
        assertEquals("Teste le panier", d.message)
        val d2 = AgentCards.parse("outlaw-delegate", "{\"to\":\"Mariner, Whisk\",\"message\":\"m\"}") as AgentDelegation
        assertEquals(listOf("Mariner", "Whisk"), d2.to)
        assertNull(AgentCards.parse("outlaw-delegate", "{\"to\":[\"Astra\"]}"))
        assertEquals(d.key, AgentDelegation(listOf("Astra", "Opal"), "Teste le panier").key)
    }

    @Test fun taskStatusWordsAndOnlyWebUrls() {
        val t = AgentCards.parse("outlaw-task", "{\"title\":\"PR #12\",\"status\":\"done\",\"detail\":\"3 fichiers\",\"url\":\"https://github.com/x/y/pull/12\"}") as AgentTaskCard
        assertEquals(AgentTaskState.DONE, t.state)
        assertEquals("https://github.com/x/y/pull/12", t.url)
        assertEquals(AgentTaskState.RUNNING, (AgentCards.parse("outlaw-task", "{\"title\":\"x\"}") as AgentTaskCard).state)
        assertEquals(AgentTaskState.FAILED, (AgentCards.parse("outlaw-task", "{\"title\":\"x\",\"status\":\"échec\"}") as AgentTaskCard).state)
        for (bad in listOf("javascript:alert(1)", "file:///sdcard/x", "intent://x", "ftp://x")) {
            assertNull(bad, (AgentCards.parse("outlaw-task", "{\"title\":\"x\",\"url\":\"$bad\"}") as AgentTaskCard).url)
        }
    }

    @Test fun paymentMetricsBookingParse() {
        val p = AgentCards.parse("outlaw-payment", "{\"title\":\"Hébergement\",\"amount\":\"12,50\",\"currency\":\"€\",\"status\":\"paid\"}") as AgentPaymentCard
        assertTrue(p.paid)
        assertEquals("12,50", p.amount)
        assertFalse((AgentCards.parse("outlaw-payment", "{\"amount\":\"3\"}") as AgentPaymentCard).paid)
        val m = AgentCards.parse("outlaw-metrics", "{\"title\":\"Semaine\",\"items\":[{\"label\":\"Visites\",\"value\":\"1 204\",\"delta\":\"+8 %\"},{\"label\":\"x\"}]}") as AgentMetricsCard
        assertEquals(1, m.items.size)
        assertNull(AgentCards.parse("outlaw-metrics", "{\"title\":\"Vide\",\"items\":[]}"))
        val b = AgentCards.parse("outlaw-booking", "{\"title\":\"Table\",\"place\":\"Chez Mason\",\"when\":\"Sam. 20 h\",\"people\":\"4\",\"status\":\"confirmed\"}") as AgentBookingCard
        assertTrue(b.confirmed)
        assertEquals("4", b.people)
    }

    @Test fun parseAllKeepsOrderAndSkipsOtherBlocks() {
        val text = "Bonjour\n" + fence("outlaw-question", "{\"question\":\"A ou B ?\",\"options\":[\"A\",\"B\"]}") + "\n" +
            fence("kotlin", "val x = 1") + "\n" + fence("outlaw-task", "{\"title\":\"T\"}") + "\n" + fence("outlaw-question", "pas du json")
        val cards = AgentCards.parseAll(text)
        assertEquals(2, cards.size)
        assertTrue(cards[0] is AgentQuestion)
        assertTrue(cards[1] is AgentTaskCard)
    }

    @Test fun asksSomethingOnlyForAValidQuestionOrAction() {
        assertTrue(AgentCards.asksSomething(fence("outlaw-question", "{\"question\":\"Q\",\"options\":[\"a\",\"b\"]}")))
        assertTrue(AgentCards.asksSomething(fence("outlaw-action", "{\"title\":\"Envoyer\"}")))
        assertFalse(AgentCards.asksSomething(fence("outlaw-question", "{\"question\":\"Q\"}")))
        assertFalse(AgentCards.asksSomething("Rien à demander."))
    }

    @Test fun previewFoldsCardsAndMarkdownIntoOneLine() {
        val text = "**Fini.**\n\n" + fence("outlaw-question", "{\"question\":\"On publie ?\",\"options\":[\"Oui\",\"Non\"]}")
        assertEquals("Fini. Question : On publie ?", AgentCards.preview(text))
        assertTrue(AgentCards.preview("x".repeat(500)).length <= 120)
        assertEquals("A écrit à 2 agents.", AgentCards.preview(fence("outlaw-delegate", "{\"to\":[\"A\",\"B\"],\"message\":\"m\"}")))
    }

    @Test fun briefCarriesTheCardFormatsAndTheTeamOnlyForTheMainAgent() {
        val agent = PersonalAgent("id", "Jules", "Relecteur")
        val solo = AgentBrief.compose(agent, "", "Relis")
        assertTrue(solo.contains("```outlaw-question"))
        assertFalse(solo.contains("outlaw-delegate"))
        assertTrue(solo.endsWith("Tâche :\nRelis"))
        val main = AgentBrief.compose(agent, "", "Relis", team = listOf("Astra", "Opal"))
        assertTrue(main.contains("Tes collègues agents : Astra, Opal."))
        assertTrue(main.contains("```outlaw-delegate\n{\"to\":[\"Astra\"]"))
        assertEquals(main, AgentBrief.compose(agent, "", "Relis", team = listOf("Astra", "Opal")))
    }

    @Test fun newFieldsRoundTripAndOldFilesReadWithDefaults() {
        val root = tmp.newFolder("agents")
        java.io.File(root, "agents.json").writeText("[{\"id\":\"a1\",\"name\":\"Ancien\",\"role\":\"r\",\"tasks\":[{\"projectId\":\"p\",\"chatId\":\"c\",\"title\":\"t\",\"startedAt\":5}]}]")
        val store = PersonalAgentStore(root)
        val old = store.all().single()
        assertFalse(old.hidden)
        assertTrue(old.notify)
        assertNull(old.title)
        assertNull(old.shape)
        assertNull(old.tint)
        assertNull(old.tasks.single().origin)
        store.update("a1") { it.copy(hidden = true, title = "Designer", shape = AgentShape.SQUIRCLE.name, tint = AgentHue.PINK.name, notify = false, name = "Neuf", tasks = emptyList()) }
        val back = PersonalAgentStore(root).all().single()
        assertTrue(back.hidden)
        assertEquals("Designer", back.title)
        assertEquals(AgentShape.SQUIRCLE, AgentShape.of(back.shape))
        assertEquals("PINK", back.tint)
        assertFalse(back.notify)
        assertEquals("Neuf", back.name)
        // update never drops the tasks nor changes the id.
        assertEquals(1, back.tasks.size)
        assertEquals("a1", back.id)
        store.recordTask("a1", AgentTask("p", "c2", "délégué", 9, origin = "dabc"))
        assertEquals("dabc", PersonalAgentStore(root).all().single().tasks.last().origin)
        // JSON null and blank read as null.
        java.io.File(root, "agents.json").writeText("[{\"id\":\"a2\",\"name\":\"n\",\"role\":\"r\",\"title\":null,\"shape\":\" \",\"hidden\":true}]")
        val n = PersonalAgentStore(root).all().single()
        assertNull(n.title)
        assertNull(n.shape)
        assertTrue(n.hidden)
    }

    @Test fun mainAgentIsVisibleJulesElseTheOldestVisible() {
        val jules = PersonalAgent("j", "Jules", "r", createdAt = 5, mascot = AgentMascot.JULES.name)
        val astra = PersonalAgent("a", "Astra", "r", createdAt = 1, mascot = AgentMascot.ASTRA.name)
        val mine = PersonalAgent("m", "Courrier", "r", createdAt = 0)
        assertEquals("j", mainAgentOf(listOf(astra, jules, mine))?.id)
        assertEquals("m", mainAgentOf(listOf(astra, jules.copy(hidden = true), mine))?.id)
        assertNull(mainAgentOf(listOf(jules.copy(hidden = true))))
    }

    @Test fun matchAgentByNameIgnoresCaseAndNeverTheSender() {
        val list = listOf(PersonalAgent("j", "Jules", "r"), PersonalAgent("a", "Astra", "r"))
        assertEquals("a", matchAgent(list, "@astra")?.id)
        assertNull(matchAgent(list, "Jules", exceptId = "j"))
        assertNull(matchAgent(list, "Personne"))
        assertTrue(delegatedTask("Jules", "  Teste  ").startsWith("Message de Jules"))
        assertTrue(delegatedTask("Jules", "  Teste  ").contains(":\nTeste\n"))
        assertTrue(delegatedTask("Jules", "Teste").contains("Ne pose pas de question à l’utilisateur"))
    }

    @Test fun groupsRoundTripPruneAndNeverEmpty() {
        val root = tmp.newFolder("groups")
        val g = AgentGroupStore(root)
        assertNull(g.create("x", emptyList(), "x"))
        val a = g.create("  ", listOf("a1", "a2", "a1"), "Jules et Astra")!!
        assertEquals("Jules et Astra", a.name)
        assertEquals(listOf("a1", "a2"), a.members)
        g.update(a.id, "Équipe", listOf("a2", "a3"))
        assertEquals("Équipe", AgentGroupStore(root).all().single().name)
        g.prune(setOf("a3"))
        assertEquals(listOf("a3"), g.all().single().members)
        g.prune(emptySet())
        assertTrue(g.all().isEmpty())
        java.io.File(root, "groups.json").writeText("{broken")
        assertTrue(AgentGroupStore(root).all().isEmpty())
    }

    @Test fun routinesFieldRoundTrips() {
        val root = tmp.newFolder("agents-r")
        val store = PersonalAgentStore(root)
        val a = store.create("Astra", "r", AgentGlyph.BOT, AgentHue.EMERALD, AgentMascot.ASTRA)
        store.update(a.id) { it.copy(routines = listOf("s1", "s2")) }
        assertEquals(listOf("s1", "s2"), PersonalAgentStore(root).all().single().routines)
    }
}
