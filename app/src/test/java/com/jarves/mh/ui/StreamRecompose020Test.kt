package com.jarves.mh.ui

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.session.ChatSessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OUTLAW 0.2.0 CO « moins de recompositions pendant l'écriture » (pins what M4 built): 200 tokens landing in one frame
 * reach the screen as at most 2 publications of the answer being written, the earlier messages keep the very same list
 * (no row above re-renders), and only the open tail of the Markdown is parsed again.
 */
class StreamRecompose020Test {
    private class FrameClock : StreamScheduler {
        var now = 0L
        private val tasks = mutableListOf<Pair<Long, () -> Unit>>()
        override fun schedule(delayMs: Long, block: () -> Unit) { tasks += (now + delayMs) to block }
        fun advanceTo(t: Long) {
            now = t
            while (true) {
                val due = tasks.filter { it.first <= now }.minByOrNull { it.first } ?: break
                tasks.remove(due); due.second()
            }
        }
    }

    private object Strings : TurnStrings {
        override fun str(id: Int, vararg args: Any) = "s$id"
        override fun agentTitle(kind: AgentKind) = kind.name
        override fun providerTitle(kind: ProviderKind) = kind.name
    }

    @Test fun twoHundredTokensInOneFrameAreAtMostTwoPublications() {
        val clock = FrameClock()
        val older = listOf(ChatMessage(fromUser = true, text = "Bonjour"), ChatMessage(fromUser = false, text = "Salut, je regarde."), ChatMessage(fromUser = true, text = "Écris le plan."))
        val state = MutableStateFlow(ChatSessionState(isRunning = true, activeSessionId = "s1", agentKind = AgentKind.ANTIGRAVITY, messages = older))
        val stream = AgentTurnStream(state, AgentTurnReducer(Strings) { clock.now }, clock, planMode = { false }, clock = { clock.now })
        var publications = -1
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch { stream.live.collect { publications++ } }
        val before = state.value.messages
        repeat(200) { stream.accept(RuntimeEvent.AssistantDelta("s1", "mot$it ")) }
        clock.advanceTo(AgentTurnStream.DEFAULT_INTERVAL_MS + 1)
        scope.cancel()
        assertTrue("publications: $publications", publications in 1..2)
        assertSame("the rows above keep their list: none re-renders", before, state.value.messages)
        assertEquals(200, stream.inFlightMessage()!!.text.split(' ').count { it.startsWith("mot") })
    }

    @Test fun onlyTheOpenTailIsParsedAgain() {
        val parser = IncrementalMarkdownParser()
        val head = "# Plan\n\nPremier paragraphe.\n\n- un\n- deux\n\n"
        val first = parser.parse(head + "Ça s’écr")
        val second = parser.parse(head + "Ça s’écrit encore")
        assertTrue(parser.committedCount >= 2)
        for (i in 0 until parser.committedCount) assertSame("block $i", first[i], second[i])
    }
}
