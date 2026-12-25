package com.jarves.mh.outlaw.devtools

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** OUTLAW 0.2.0 lot H1/H2: the live card's data (host only, one frame a second) and the take-over state machine. */
class LiveComputer020Test {
    @After fun tidy() { LiveComputer.clear(); TakeOver.reset() }

    @Test fun throttleTakesOneFrameASecond() {
        var now = 10_000L
        val t = FrameThrottle(1_000L) { now }
        var taken = 0
        repeat(5) { if (t.tryAcquire()) taken++; now += 200 } // 5 frames asked within one second
        assertEquals(1, taken)
        now = 11_000L
        assertTrue(t.tryAcquire())
    }

    @Test fun onlyTheHostEverReachesTheScreen() {
        assertEquals("www.sncf-connect.com", LiveComputer.hostOnly("https://user:pw@www.SNCF-connect.com/billets?token=abc#x"))
        assertNull(LiveComputer.hostOnly("file:///data/secret"))
        assertNull(LiveComputer.hostOnly("javascript:alert(1)"))
        LiveComputer.browser(LiveComputer.Action.OPEN, "https://shop.example/pay?card=4242", null)
        val s = LiveComputer.screen.value!!
        assertEquals("shop.example", s.host)
        assertFalse(s.toString().contains("4242"))
    }

    @Test fun aFrameIsKeptUntilTheNextOne() {
        val f = File.createTempFile("frame", ".jpg")
        LiveComputer.browser(LiveComputer.Action.OPEN, "https://a.example/", f, now = 5L)
        LiveComputer.browser(LiveComputer.Action.CLICK, null, null, now = 6L)
        val s = LiveComputer.screen.value!!
        assertEquals(f, s.frame); assertEquals(5L, s.frameAt); assertEquals("a.example", s.host)
        assertEquals(LiveComputer.Action.CLICK, s.action)
        f.delete()
    }

    @Test fun theAgentWaitsWhileThePersonHasTheHand() = runBlocking {
        TakeOver.take(now = 1L)
        assertTrue(TakeOver.personHasControl.value)
        val agent = async { TakeOver.awaitAgentTurn(); "went on" }
        repeat(5) { yield() }
        assertFalse("the agent's browser action waits", agent.isCompleted)
        TakeOver.giveBack(now = 2L)
        assertEquals("went on", withTimeout(2_000) { agent.await() })
        val events = TakeOver.journal.value.takeLast(2).map { it.first }
        assertEquals(listOf(TakeOver.Event.TAKEN, TakeOver.Event.GIVEN_BACK), events)
    }

    @Test fun stoppingDuringTakeOverEndsCleanly() = runBlocking {
        TakeOver.take()
        val agent = async { TakeOver.awaitAgentTurn() }
        repeat(3) { yield() }
        agent.cancel() // ■ Arrêter: the turn's coroutine is cancelled
        repeat(3) { yield() }
        assertTrue(agent.isCancelled)
        TakeOver.giveBack()
        assertFalse(TakeOver.personHasControl.value)
    }

    @Test fun theBrowserToolWaitsForTheHandAndPublishesFrames() {
        val src = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
            .resolve("java/com/jarves/mh/outlaw/devtools/BrowserTool.kt").readText()
        val run = src.substringAfter("override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {").substringBefore("\n    }\n")
        assertTrue("every action waits while the person has the hand", run.contains("TakeOver.awaitAgentTurn()"))
        assertTrue("a frame at most once a second", src.contains("liveThrottle.tryAcquire()"))
    }
}
