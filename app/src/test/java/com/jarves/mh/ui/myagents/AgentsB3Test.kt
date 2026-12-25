package com.jarves.mh.ui.myagents

import androidx.compose.ui.graphics.Color
import com.jarves.mh.model.AgentKind
import com.jarves.mh.outlaw.agents.AgentFace
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.AgentOutfit
import com.jarves.mh.outlaw.agents.AgentTask
import com.jarves.mh.outlaw.agents.FaceExpression
import com.jarves.mh.outlaw.agents.FaceShape
import com.jarves.mh.outlaw.agents.OutfitHat
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.agents.Reason
import com.jarves.mh.ui.AppUiState
import com.jarves.mh.ui.agents.AgentColors
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.2 agents B1 (Guest 2026-10-26 09:50Z–10:00Z): the list, the avatar, the colours, the model at task start. */
class AgentsB3Test {
    private fun agent(id: String, name: String, mascot: AgentMascot? = null, at: Long = 0L, hidden: Boolean = false, face: AgentFace? = null, tint: AgentHue? = null) = PersonalAgent(
        id = id, name = name, role = "rôle de $name", glyph = com.jarves.mh.outlaw.agents.AgentGlyph.BOT.name, hue = AgentHue.INDIGO.name,
        createdAt = 1L, mascot = mascot?.name, hidden = hidden, face = face?.encode(), tint = tint?.name,
        tasks = if (at > 0) listOf(AgentTask("p", "c-$id", "t", at)) else emptyList(),
    )

    private fun row(a: PersonalAgent, preview: String? = null, at: Long? = a.tasks.maxOfOrNull { it.startedAt }) =
        AgentRowUi(a, lastLine = null, running = false, whenLabel = null, preview = preview, at = at)

    @Test fun faceRoundTripsAndRejectsGarbage() {
        val f = AgentFace(FaceShape.HEART, FaceExpression.GRUMPY, AgentHue.CORAL)
        assertEquals("HEART|GRUMPY|CORAL", f.encode())
        assertEquals(f, AgentFace.decode(f.encode()))
        assertNull(AgentFace.decode(null)); assertNull(AgentFace.decode("")); assertNull(AgentFace.decode("BLOB|CALM|PINK"))
        assertEquals(AgentFace(FaceShape.STAR), AgentFace.decode("STAR|NOPE|NOPE"))
        repeat(20) { i -> assertNotEquals(f, AgentFace.random(Random(i), avoid = f)) }
        assertEquals(10, FaceShape.entries.size); assertEquals(10, FaceExpression.entries.size)
    }

    @Test fun lookSurvivesTextAndFallsBackToTheDefault() {
        val face = AgentLook(mascot = null, face = AgentFace(FaceShape.DROP, FaceExpression.WINK, AgentHue.TEAL), outfit = AgentOutfit(hat = OutfitHat.CROWN))
        assertEquals(face, decodeLook(encodeLook(face)))
        val mascot = AgentLook(mascot = AgentMascot.OPAL, tint = AgentHue.PINK)
        assertEquals(mascot, decodeLook(encodeLook(mascot)))
        assertEquals(DEFAULT_CREATE_LOOK, decodeLook(null))
        assertEquals(DEFAULT_CREATE_LOOK, decodeLook("garbage"))
    }

    @Test fun avatarEditsKeepWhatTheyShould() {
        val m = AgentLook(mascot = AgentMascot.JULES, tint = AgentHue.EMERALD)
        val s = AvatarEdits.shape(m, FaceShape.BELL)
        assertNull(s.mascot); assertEquals(FaceShape.BELL, s.face?.shape); assertEquals(AgentHue.EMERALD, s.face?.color)
        val e = AvatarEdits.expression(s, FaceExpression.HAPPY)
        assertEquals(FaceShape.BELL, e.face?.shape); assertEquals(FaceExpression.HAPPY, e.face?.expression)
        val c = AvatarEdits.color(e, AgentHue.PINK)
        assertEquals(AgentHue.PINK, AvatarEdits.selectedColor(c))
        val back = AvatarEdits.mascot(c, AgentMascot.WHISK)
        assertNull(back.face); assertEquals(AgentMascot.WHISK, back.mascot); assertNull(AvatarEdits.selectedColor(back))
        assertEquals(AgentHue.AMBER, AvatarEdits.selectedColor(AvatarEdits.color(back, AgentHue.AMBER)))
        val outfit = c.copy(outfit = AgentOutfit(hat = OutfitHat.CAP))
        assertEquals(OutfitHat.CAP, AvatarEdits.shape(outfit, FaceShape.GEAR).outfit.hat)
        assertNotNull(AvatarEdits.surprise(c, Random(3)).face)
    }

    @Test fun everyAgentBubbleColourTakesWhiteTextAtAA() {
        // Merge rule 11:12Z: white text always on the person's bubble in an agent's chat; no yellow / mustard bubble.
        val bubbles = AgentHue.entries.map { h -> AgentColors.of(agent("x", "X", face = AgentFace(color = h))) } +
            AgentMascot.entries.map { m -> AgentColors.of(agent("x", "X", mascot = m)) }
        bubbles.forEach { fill ->
            assertTrue("white on $fill = ${AgentColors.contrast(fill, Color.White)}", AgentColors.contrast(fill, Color.White) >= 4.5f)
            assertEquals(Color.White, AgentColors.onColor(fill))
            // The shared bubble path leaves an AA colour untouched (no darkening toward mustard).
            assertEquals(fill, com.jarves.mh.ui.obsidian.ObsidianFinesse.agentUserBubbleFill(fill))
        }
        assertEquals(AgentColors.DeepOrange, AgentColors.of(agent("o", "O", mascot = AgentMascot.OPAL)))
        assertEquals(AgentColors.DeepOrange, AgentColors.of(agent("o", "O", face = AgentFace(color = AgentHue.AMBER))))
        // The colour follows the avatar: its face colour, else its tint, else its mascot.
        assertEquals(AgentColors.hue(AgentHue.PINK), AgentColors.of(agent("a", "A", face = AgentFace(color = AgentHue.PINK), tint = AgentHue.TEAL)))
        assertEquals(AgentColors.hue(AgentHue.TEAL), AgentColors.of(agent("a", "A", mascot = AgentMascot.JULES, tint = AgentHue.TEAL)))
        assertNotEquals(AgentColors.agentBubble(true), AgentColors.agentBubble(false))
    }

    @Test fun featuredIsTheMainAgentThenTheTwoMostRecent() {
        val rows = listOf(
            row(agent("m", "Mariner", AgentMascot.MARINER, at = 10)),
            row(agent("j", "Jules", AgentMascot.JULES, at = 1)),
            row(agent("w", "Whisk", AgentMascot.WHISK, at = 30)),
            row(agent("s", "Stitch", AgentMascot.STITCH, at = 20)),
            row(agent("h", "Hidden", AgentMascot.OPAL, at = 99, hidden = true)),
        )
        assertEquals(listOf("j", "w", "s"), featuredAgents(rows).map { it.agent.id })
        assertTrue(featuredAgents(emptyList()).isEmpty())
    }

    @Test fun searchFoldsAccentsAndCase() {
        val r = row(agent("a", "Hélène"), preview = "Le récap du marché")
        assertTrue(matchesAgentQuery(r, "helene")); assertTrue(matchesAgentQuery(r, "RECAP")); assertTrue(matchesAgentQuery(r, "  "))
        assertFalse(matchesAgentQuery(r, "zebra"))
    }

    @Test fun planSwitchesOrFallsBackWithTheReason() {
        val state = AppUiState(
            agentKind = AgentKind.CLAUDE_CODE,
            installedAgentVersions = mapOf(AgentKind.CLAUDE_CODE to "1", AgentKind.ANTIGRAVITY to "1"),
            antigravityModels = listOf("gemini-3-pro", "gemini-3-flash"),
            antigravityModel = "gemini-3-flash",
            antigravityAuth = com.jarves.mh.runtime.AntigravityAuthState(com.jarves.mh.runtime.AntigravityAuthStatus.SIGNED_IN),
        )
        val a = agent("a", "A").copy(engine = AgentKind.ANTIGRAVITY.stableId, model = "gemini-3-pro")
        val p = AgentEngineBridge.plan(a, state)
        assertEquals(AgentKind.ANTIGRAVITY, p.switchTo); assertEquals("gemini-3-pro", p.model); assertNull(p.notice)
        assertEquals(AgentEngineBridge.Plan(null, null, null), AgentEngineBridge.plan(agent("b", "B"), state))
        val missing = AgentEngineBridge.plan(agent("c", "C").copy(engine = AgentKind.DEEPSEEK_HARNESS.stableId), state)
        assertNull(missing.switchTo); assertEquals(Reason.NOT_INSTALLED, missing.notice?.reason)
        val busy = AgentEngineBridge.plan(a, state.copy(runningChatId = "busy"))
        assertNull(busy.switchTo); assertEquals(Reason.BUSY, busy.notice?.reason)
    }

    /** Critic B1 R1 S6: installed is not ready — Antigravity signed out with no key falls back, and says so. */
    @Test fun aSignedOutEngineIsNotReady() {
        val state = AppUiState(
            agentKind = AgentKind.CLAUDE_CODE,
            installedAgentVersions = mapOf(AgentKind.CLAUDE_CODE to "1", AgentKind.ANTIGRAVITY to "1"),
            antigravityModels = listOf("gemini-3-pro"),
            antigravityModel = "gemini-3-pro",
        )
        val a = agent("a", "A").copy(engine = AgentKind.ANTIGRAVITY.stableId)
        val out = AgentEngineBridge.plan(a, state)
        assertNull(out.switchTo); assertEquals(Reason.NOT_READY, out.notice?.reason)
        val withKey = AgentEngineBridge.plan(a, state.copy(agyKey = com.jarves.mh.ui.AgyKeyUi(active = true)))
        assertEquals(AgentKind.ANTIGRAVITY, withKey.switchTo); assertNull(withKey.notice)
    }

    @Test fun listSortsWaitingThenRunningThenRecent() {
        val a = row(agent("a", "Alba", at = 300L))
        val b = row(agent("b", "Bruno", at = 100L)).copy(waiting = true)
        val c = row(agent("c", "Cleo", at = 200L)).copy(running = true)
        val d = row(agent("d", "Dina"))
        val e = row(agent("e", "Emil", at = 400L))
        assertEquals(listOf("b", "c", "e", "a", "d"), sortAgentRows(listOf(a, b, c, d, e)).map { it.agent.id })
    }
}
