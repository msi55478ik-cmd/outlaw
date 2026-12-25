package com.jarves.mh.ui

import com.jarves.mh.session.ChatSessionState

import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.RuntimeEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** M14: the turn state machine on its own (pure, JVM). */
class AgentTurnReducerTest {
    private var now = 10_000L
    private val reducer = AgentTurnReducer(object : TurnStrings {
        override fun str(id: Int, vararg args: Any) = "s$id"
        override fun agentTitle(kind: AgentKind) = kind.name
        override fun providerTitle(kind: ProviderKind) = kind.name
    }) { now }
    private val running = ChatSessionState(isRunning = true, activeSessionId = "s1", taskStartedAtMillis = 1_000L,
        messages = listOf(ChatMessage(fromUser = true, text = "Lance les tests")))

    @Test fun eventsForAnotherSessionOrAStoppedRun_changeNothing() {
        assertSame(running, reducer.reduce(running, RuntimeEvent.AssistantDelta("other", "x"), false))
        val stopped = running.copy(isRunning = false)
        assertSame(stopped, reducer.reduce(stopped, RuntimeEvent.ToolStarted("s1", "Bash", "npm test"), false))
    }

    @Test fun toolCard_keepsItsIdAndDuration_fromStartToEnd() {
        val started = reducer.reduce(running, RuntimeEvent.ToolStarted("s1", "Bash", "npm test"), false)
        val card = started.liveProcess.single { it.kind == ActivityKind.TOOL }
        now += 4_200
        val done = reducer.reduce(started, RuntimeEvent.ToolCompleted("s1", "Bash", "4 passed", failed = true), false)
        val finished = done.liveProcess.single { it.kind == ActivityKind.TOOL }
        assertEquals(card.id, finished.id)
        assertEquals(4_200L, finished.durationMillis)
        assertTrue(finished.failed)
        assertEquals("4 passed", finished.output)
    }

    @Test fun textAfterTools_closesTheWorkSegmentIntoItsOwnMessage() {
        var s = reducer.reduce(running, RuntimeEvent.ToolStarted("s1", "Read", "README.md"), false)
        s = reducer.reduce(s, RuntimeEvent.ToolCompleted("s1", "Read", "ok"), false)
        s = reducer.reduce(s, RuntimeEvent.AssistantDelta("s1", "Fini."), true)
        assertEquals(3, s.messages.size)
        assertTrue(s.messages[1].workItems.isNotEmpty())
        assertEquals("Fini.", s.messages[2].text)
        assertTrue(s.messages[2].planMode)
        assertTrue(s.liveProcess.isEmpty())
    }

    @Test fun completion_stopsTheRunAndStampsTheDuration() {
        var s = reducer.reduce(running, RuntimeEvent.AssistantDelta("s1", "Fait."), false)
        s = reducer.reduce(s, RuntimeEvent.SessionCompleted("s1"), false)
        assertFalse(s.isRunning)
        assertEquals(9_000L, s.messages.last().workedMillis)
        assertEquals(10_000L, s.taskFinishedAtMillis)
    }

    @Test fun failure_addsATypedStopItemWithTheRawLine() {
        val s = reducer.reduce(running, RuntimeEvent.SessionFailed("s1", "Stopped by user"), false)
        assertFalse(s.isRunning)
        val stop = s.messages.last().workItems.last()
        assertEquals(ActivityKind.STOPPED, stop.kind)
        assertEquals("Stopped by user", stop.raw)
        assertEquals("s${com.jarves.mh.R.string.md_reason_stopped_by_user}", stop.detail)
    }

    @Test fun localizedFailureReason_unknownTextPassesThrough() {
        assertEquals(" boom ", reducer.localizedFailureReason(" boom ")) // unknown lines are shown as agy wrote them
        assertEquals("s${com.jarves.mh.R.string.md_reason_antigravity_exit_code}", reducer.localizedFailureReason("Antigravity exited with code 3"))
    }

    @Test fun thinkingIsCapped() {
        val big = "x".repeat(AgentTurnReducer.MAX_THINKING_CHARS + 50)
        val s = reducer.reduce(running, RuntimeEvent.ThinkingDelta("s1", big), false)
        assertEquals(AgentTurnReducer.MAX_THINKING_CHARS, s.liveThinkingText.length)
        assertTrue(s.liveThinking)
    }

    @Test fun boundedItem_keepsTheTail() {
        val long = com.jarves.mh.model.ActivityItem("Bash completed", "y".repeat(AgentTurnReducer.MAX_ACTIVITY_DETAIL_CHARS + 10))
        val bounded = reducer.boundedActivityItem(long)
        assertTrue(bounded.detail.startsWith("… Earlier output omitted …\n"))
        assertEquals(long.detail.takeLast(AgentTurnReducer.MAX_ACTIVITY_DETAIL_CHARS), bounded.detail.substringAfter("\n"))
    }
}
