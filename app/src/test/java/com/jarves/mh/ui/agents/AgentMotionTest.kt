package com.jarves.mh.ui.agents

import com.jarves.mh.outlaw.agents.FaceExpression
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.2 B1 animations (Guest 11:11Z): each animation has its numbers, and reduced motion makes every one static. */
class AgentMotionTest {
    @Test fun reducedMotionMakesEveryAnimationStatic() {
        AgentMotion.State.entries.forEach { assertFalse(AgentMotion.floats(it, reduced = true)) }
        assertEquals(0, AgentMotion.statusMs(true))
        assertEquals(0, AgentMotion.enterMs(true))
        assertEquals(0f, AgentMotion.riseDp(true))
        assertEquals(0, AgentMotion.expressionMs(true))
        assertEquals(0, AgentMotion.cardMs(true))
        assertFalse(AgentMotion.blinks(true))
        assertFalse(AgentMotion.hops(AgentMotion.State.WORKING, AgentMotion.State.DONE, reduced = true))
    }

    @Test fun motionNumbersMatchTheBrief() {
        assertTrue(AgentMotion.floats(AgentMotion.State.WORKING, false))
        assertFalse(AgentMotion.floats(AgentMotion.State.IDLE, false))
        assertEquals(2f, AgentMotion.FLOAT_DP); assertEquals(2_400, AgentMotion.FLOAT_PERIOD_MS)
        assertEquals(150, AgentMotion.statusMs(false))
        assertEquals(8f, AgentMotion.riseDp(false)); assertTrue(AgentMotion.enterMs(false) in 150..200)
        assertEquals(200, AgentMotion.cardMs(false))
        val r = Random(7)
        repeat(200) { assertTrue(AgentMotion.blinkGapMs(r) in 4_000L..6_000L) }
        assertEquals(0f, AgentMotion.blinkClosed(0)); assertEquals(1f, AgentMotion.blinkClosed(70)); assertEquals(0f, AgentMotion.blinkClosed(400))
    }

    @Test fun hopOnlyWhenWorkEnds() {
        assertTrue(AgentMotion.hops(AgentMotion.State.WORKING, AgentMotion.State.DONE, false))
        assertFalse(AgentMotion.hops(AgentMotion.State.IDLE, AgentMotion.State.DONE, false))
        assertFalse(AgentMotion.hops(AgentMotion.State.WORKING, AgentMotion.State.ERROR, false))
    }

    @Test fun eachStateHasItsFaceAndMood() {
        val base = FaceExpression.WINK
        assertEquals(base, AgentMotion.expressionFor(AgentMotion.State.IDLE, base))
        val faces = AgentMotion.State.entries.filter { it != AgentMotion.State.IDLE }.map { AgentMotion.expressionFor(it, base) }
        assertEquals(faces.size, faces.toSet().size)
        assertEquals(MascotMood.NEEDS_YOU, AgentMotion.moodFor(AgentMotion.State.WAITING))
        assertEquals(MascotMood.ERROR, AgentMotion.moodFor(AgentMotion.State.ERROR))
        assertEquals(AgentMotion.State.ERROR, AgentMotion.stateOf(running = true, failed = true))
        assertEquals(AgentMotion.State.WAITING, AgentMotion.stateOf(running = true, waiting = true))
        assertEquals(AgentMotion.State.DONE, AgentMotion.stateOf(running = false, justFinished = true))
    }
}
