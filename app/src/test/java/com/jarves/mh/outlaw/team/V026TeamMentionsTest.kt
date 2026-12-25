package com.jarves.mh.outlaw.team

import com.jarves.mh.outlaw.agents.AgentRelay
import com.jarves.mh.outlaw.agents.BuzzRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.6 item 1 (ORDERS_026: agent-to-agent messages inside Équipe). Paperclip's comment mention wake
 * (`issue_comment_mentioned`): a ticket comment that names a teammate (@Nom) wakes that teammate on the ticket; the
 * person's comments always do; an agent's go through the relay (switch, no ping-pong) and never wake their author.
 */
class V026TeamMentionsTest {
    private val jules = BuzzRoom.Member("j", "Jules")
    private val mia = BuzzRoom.Member("m", "Mia")
    private val team = listOf(jules, mia)

    @Test fun aCommentWakesTheTeammatesItNamesButNeverItsAuthor() {
        assertEquals(listOf(mia), TeamWork.mentioned("@Mia tu relis ? merci @Jules", "j", team))
        assertEquals(listOf(jules, mia), TeamWork.mentioned("@Jules et @Mia, on avance ?", TeamWork.PERSON, team))
        assertTrue(TeamWork.mentioned("Mia relira demain", TeamWork.PERSON, team).isEmpty())
    }

    @Test fun theAssigneesAnswerNamingATeammateBecomesItsCommentAndWakesThatTeammateOnce() {
        var b = TeamWork.create(TeamWork.Board(), "t1", "Écran de connexion", "j", now = 1_000)
        val runs = mapOf("j" to TeamWork.AgentRun(running = false, waiting = false, lastEndAt = 2_000, lastAnswer = "Écran posé. @Mia tu peux relire les textes ?"))
        val hs = TeamWork.handoffs(b, runs, team)
        assertEquals(1, hs.size)
        assertEquals(listOf(mia), hs[0].to)
        val relay = AgentRelay()
        val (b2, wakes) = TeamWork.applyHandoffs(b, hs, now = 2_500) { relay }
        b = b2
        assertEquals("j", b.tickets[0].comments.last().author)
        assertTrue(b.tickets[0].comments.last().text.contains("@Mia"))
        assertEquals(listOf("m"), wakes.flatMap { h -> h.to.map { it.id } })
        assertTrue("the same answer is not handed over twice", TeamWork.handoffs(b, runs, team).isEmpty())
    }

    @Test fun twoTeammatesBouncingOnATicketStopAtTheThirdReturn() {
        val relay = AgentRelay()
        var b = TeamWork.create(TeamWork.Board(), "t1", "Logo", "j", now = 0)
        var woke = 0
        var t = 10L
        repeat(6) { i ->
            val from = if (i % 2 == 0) "j" else "m"
            val other = if (from == "j") "Mia" else "Jules"
            b = TeamWork.assign(b, "t1", from, t)
            val runs = mapOf(from to TeamWork.AgentRun(false, false, t + 5, "Pas d’accord, @$other, autre idée $i"))
            val (nb, wakes) = TeamWork.applyHandoffs(b, TeamWork.handoffs(b, runs, team), now = t + 6) { relay }
            b = nb; woke += wakes.size; t += 10
        }
        assertEquals("Jules→Mia, then 2 returns; the 3rd return is handed to the person", 3, woke)
        assertEquals(listOf(setOf("j", "m")), relay.escalations())
    }
}
