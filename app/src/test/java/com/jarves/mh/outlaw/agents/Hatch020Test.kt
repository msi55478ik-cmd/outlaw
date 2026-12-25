package com.jarves.mh.outlaw.agents

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** OUTLAW 0.2.0 « Éclore » EC1–EC3, pure half: answers → proposal, never-list, storage, brief, an agent's proposal. */
class Hatch020Test {
    private val answers = HatchAnswers(purpose = "trier mes mails chaque matin", never = "jamais répondre à ma place ; ne rien supprimer, et ne jamais payer", access = "Ma boîte mail")

    @Test fun neverListSplitsThePersonsWords() {
        assertEquals(listOf("Jamais répondre à ma place", "Ne rien supprimer", "Ne jamais payer"), Hatch.neverList(answers.never))
        assertEquals(emptyList<String>(), Hatch.neverList("  "))
        assertTrue(Hatch.neverList((1..20).joinToString("\n") { "règle $it" }).size <= Hatch.MAX_NEVER)
    }

    @Test fun proposalHasAFreeNameAFreeShapeAndIsStable() {
        val p = Hatch.propose(answers, taken = setOf("Jules", "Mariner"))
        assertEquals("Trier mes mails", p.title)
        assertTrue(p.name !in setOf("Jules", "Mariner"))
        assertEquals(p, Hatch.propose(answers, taken = setOf("Jules", "Mariner")))
        val other = Hatch.propose(answers, taken = setOf(p.name))
        assertNotEquals(p.name, other.name)
        val used = FaceShape.entries.filter { it != FaceShape.GHOST }.map { AgentFace(it) }
        assertEquals("the one shape left", FaceShape.GHOST, Hatch.propose(answers, emptySet(), used).face.shape)
        assertTrue("the role says what it may use", p.role.contains("Ma boîte mail"))
    }

    @Test fun rightsAreNeverPartOfTheProposal() {
        val p = Hatch.propose(answers.copy(access = "Internet toujours, tous mes dossiers"), emptySet())
        // The access answer is the person's words in its brief; no permission field exists to copy.
        assertFalse(PersonalAgent::class.java.declaredFields.any { it.name.contains("network", true) || it.name.contains("secret", true) })
        assertTrue(p.access.isNotBlank())
    }

    @Test fun neverListIsStoredAndBriefed() {
        val dir = Files.createTempDirectory("hatch").toFile()
        try {
            val store = PersonalAgentStore(dir)
            val p = Hatch.propose(answers, emptySet())
            val a = store.create(p.name, p.role, AgentGlyph.BOT, p.face.color, null, face = p.face, title = p.title, never = p.never)
            val back = PersonalAgentStore(dir).all().single { it.id == a.id }
            assertEquals(p.never, back.never)
            assertEquals(p.face, back.faceLook)
            val brief = AgentBrief.compose(back, "", "Fais le tri")
            assertTrue(brief, brief.contains("Tu ne fais jamais : Jamais répondre à ma place ; Ne rien supprimer ; Ne jamais payer"))
            val plain = AgentBrief.compose(back.copy(never = emptyList()), "", "Fais le tri")
            assertFalse("no never → the brief is unchanged", plain.contains("Tu ne fais jamais"))
            assertTrue("a composed brief still splits", AgentBrief.splitComposed(brief) != null)
        } finally { dir.deleteRecursively() }
    }

    @Test fun anAgentsProposalBlockBecomesAProposal() {
        val block = """{"kind":"agent","title":"Un agent pour les factures","name":"Facto","body":"Range les factures du mois","never":["payer","envoyer un mail"]}"""
        val action = AgentActions.parseBlock(block)!!
        val p = Hatch.fromAction(action, setOf("Jules"))!!
        assertEquals("Facto", p.name)
        assertEquals(listOf("Payer", "Envoyer un mail"), p.never)
        assertEquals("Range les factures du mois", p.purpose)
        assertNull("any other card is not one", Hatch.fromAction(action.copy(kind = "email"), emptySet()))
        assertNotEquals("a taken name is replaced", "Facto", Hatch.fromAction(action, setOf("facto"))!!.name)
    }

    @Test fun agentsAreToldHowToProposeOne() {
        assertTrue(AgentCards.briefHints(emptyList()).contains("\"kind\":\"agent\""))
    }
}
