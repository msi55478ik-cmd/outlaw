package com.jarves.mh.outlaw.agents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.3 (8) — the e-mail / message draft card (Grok Bot « Send / Discard », AGENT_SCREENS_023 #9), the routine offer of the
 * conversational first-run (Grok Bot onboarding « Pas maintenant », #19–20) and the first-run brief itself.
 */
class GenUi023DraftRoutineTest {
    @Test fun aDraftNeedsABodyAndKeepsItsFields() {
        val d = AgentCards.parse("outlaw-draft", "{\"to\":\"marie@exemple.fr\",\"subject\":\"Devis\",\"body\":\"Bonjour Marie, voici le devis.\"}") as AgentDraft
        assertEquals("marie@exemple.fr", d.to)
        assertEquals("Devis", d.subject)
        assertTrue(d.body.startsWith("Bonjour"))
        assertNull(AgentCards.parse("outlaw-draft", "{\"to\":\"x\",\"subject\":\"y\",\"body\":\"  \"}"))
    }

    @Test fun aDraftIsNeverSentByTheCardAlone() {
        // The card only asks the agent; the send itself goes through the agent's send tool, and sends always ask.
        val d = AgentCards.parse("outlaw-draft", "{\"to\":\"a\",\"body\":\"b\"}") as AgentDraft
        assertFalse(d.canAlwaysAllow)
    }

    @Test fun aRoutineOfferReadsItsCadence() {
        val r = AgentCards.parse("outlaw-routine", "{\"title\":\"Résumé du matin\",\"prompt\":\"Résume mes mails\",\"repeat\":\"weekdays\",\"hour\":8,\"minute\":30}") as AgentRoutineOffer
        assertEquals(com.jarves.mh.outlaw.run.ScheduleRepeat.WEEKDAYS, r.repeat)
        assertEquals(8, r.hour)
        assertEquals(30, r.minute)
        assertEquals("08:30", r.clock)
    }

    @Test fun aRoutineOfferRefusesLoopsAndBadClocks() {
        assertNull("no hourly loop from a card", AgentCards.parse("outlaw-routine", "{\"title\":\"t\",\"prompt\":\"p\",\"repeat\":\"hourly\",\"hour\":8}"))
        assertNull(AgentCards.parse("outlaw-routine", "{\"title\":\"t\",\"prompt\":\"p\",\"repeat\":\"daily\",\"hour\":25}"))
        assertNull(AgentCards.parse("outlaw-routine", "{\"title\":\"t\",\"prompt\":\"\",\"repeat\":\"daily\",\"hour\":8}"))
    }

    @Test fun theBriefNamesDraftAndRoutine() {
        val b = AgentCards.briefHints(emptyList())
        assertTrue(b.contains("-draft, -routine"))
    }

    @Test fun theFormatsRideOnlyWhenTheMessageIsAboutThem() {
        // The brief's budget (PersonalAgentsTest: 1 500 characters beyond memory) keeps the always-on line to the names.
        assertTrue(AgentCards.briefHints(emptyList(), "Compare les offres d’électricité").contains(GenUi023.LONG))
        assertFalse(AgentCards.briefHints(emptyList(), "Relis le README").contains(GenUi023.LONG))
        // A delegated task's own framing (« Message de … », « Réponds-lui ») never pulls the formats in.
        assertFalse(AgentCards.briefHints(emptyList(), delegatedTask("Max", "Relis le devis")).contains(GenUi023.LONG))
    }

    @Test fun theFirstRunIsShortAndAsksAtMostThreeQuestions() {
        val f = FirstDays.FIRST_CHAT
        assertTrue(f.contains("3 questions au plus"))
        assertTrue(f.contains("outlaw-question"))
        assertTrue(f.contains("outlaw-routine"))
        assertTrue("short bubbles (Grok Bot's weak point fixed)", f.contains("phrases courtes"))
    }
}
