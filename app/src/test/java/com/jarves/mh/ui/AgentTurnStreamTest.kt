package com.jarves.mh.ui

import com.jarves.mh.session.ChatSessionState

import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.RuntimeEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M4, view-model half: token deltas are coalesced by [AgentTurnStream] and the answer being written
 * lives outside [ChatSessionState]. Runs on the plain JVM with a virtual clock.
 */
class AgentTurnStreamTest {
    private class VirtualTime : StreamScheduler {
        var now = 0L
        private val tasks = mutableListOf<Pair<Long, () -> Unit>>()
        override fun schedule(delayMs: Long, block: () -> Unit) { tasks += (now + delayMs) to block }
        fun advanceTo(time: Long) {
            now = time
            while (true) {
                val due = tasks.filter { it.first <= now }.minByOrNull { it.first } ?: break
                tasks.remove(due)
                due.second()
            }
        }
    }

    private object Strings : TurnStrings {
        override fun str(id: Int, vararg args: Any) = "s$id" + args.joinToString(prefix = "(", postfix = ")")
        override fun agentTitle(kind: AgentKind) = kind.name
        override fun providerTitle(kind: ProviderKind) = kind.name
    }

    private val time = VirtualTime()
    private val reducer = AgentTurnReducer(Strings) { time.now }
    private fun running() = ChatSessionState(isRunning = true, activeSessionId = "s1", agentKind = AgentKind.ANTIGRAVITY,
        messages = listOf(ChatMessage(fromUser = true, text = "Écris un long README.")))

    /** Counts what a UI collector of the state would receive (StateFlow drops equal values). */
    private class Emissions(state: MutableStateFlow<ChatSessionState>) {
        private val scope = CoroutineScope(Dispatchers.Unconfined)
        var count = -1 // the collector first receives the initial value
            private set
        init { scope.launch { state.collect { count++ } } }
        fun stop() = scope.cancel()
    }

    /** A realistic answer: ~2,000 deltas of 1 to 6 characters, accents and code included. */
    private val deltas: List<String> = run {
        val base = "Voici le plan : d\u00e9couper `MainViewModel`, puis mesurer. ```kotlin\nval x = 42 // \u00e9t\u00e9\n```\n- point \u00e0 v\u00e9rifier\n"
        val out = mutableListOf<String>()
        var i = 0
        var n = 0
        while (out.size < 2_000) {
            val len = 1 + (n++ % 6)
            out += buildString { repeat(len) { append(base[(i + it) % base.length]) } }
            i += len
        }
        out
    }

    @Test
    fun twoThousandDeltas_fewStateEmissions_exactText() {
        // Before (0.2): one ChatSessionState copy per delta, applied the way MainViewModel did.
        val oldState = MutableStateFlow(running())
        val oldEmissions = Emissions(oldState)
        deltas.forEach { d -> oldState.update { reducer.reduce(it, RuntimeEvent.AssistantDelta("s1", d), false) } }
        oldEmissions.stop()

        // After: AgentTurnStream, deltas 5 ms apart (a 10 s answer), then the turn ends.
        val state = MutableStateFlow(running())
        val emissions = Emissions(state)
        var publications = 0
        val stream = AgentTurnStream(state, reducer, time, planMode = { false }, clock = { time.now }, onPublish = { publications++ })
        var liveEmissions = -1
        val liveScope = CoroutineScope(Dispatchers.Unconfined)
        liveScope.launch { stream.live.collect { liveEmissions++ } }
        deltas.forEachIndexed { index, d ->
            time.advanceTo(index * 5L)
            assertTrue(stream.accept(RuntimeEvent.AssistantDelta("s1", d)))
        }
        time.advanceTo(deltas.size * 5L + 100)
        stream.flush()
        state.update { reducer.reduce(it, RuntimeEvent.SessionCompleted("s1"), false) }
        emissions.stop(); liveScope.cancel()

        val expected = deltas.joinToString("")
        assertEquals(expected, state.value.messages.last().text)
        assertEquals(oldState.value.messages.last().text, state.value.messages.last().text)
        assertEquals(2, state.value.messages.size)
        println("M4 ChatSessionState emissions for ${deltas.size} deltas: before=${oldEmissions.count} after=${emissions.count}; " +
            "live publications=$publications (live emissions=$liveEmissions) over ${deltas.size * 5} ms")
        assertTrue("old path copies the state per delta", oldEmissions.count >= deltas.size)
        assertTrue("state emissions should be a handful, were ${emissions.count}", emissions.count <= 10)
        // At most one live publication per 64 ms window (+ the segment's first chunk).
        assertTrue("live publications $publications", publications in 100..(deltas.size * 5 / 64 + 3))
    }

    @Test
    fun liveMessageIsOutOfTheListUntilFlush_andKeepsItsId() {
        val state = MutableStateFlow(running())
        val stream = AgentTurnStream(state, reducer, time, planMode = { false }, clock = { time.now })
        stream.accept(RuntimeEvent.AssistantDelta("s1", "Bon"))
        val id = stream.live.value.message!!.id
        assertEquals(1, state.value.messages.size)
        time.advanceTo(10); stream.accept(RuntimeEvent.AssistantDelta("s1", "jour"))
        assertEquals("Bon", stream.live.value.message!!.text) // throttled: not republished yet
        time.advanceTo(70)
        assertEquals("Bonjour", stream.live.value.message!!.text)
        assertEquals("Bonjour", stream.inFlightMessage()!!.text)
        stream.flush()
        assertEquals(id, state.value.messages.last().id)
        assertEquals("Bonjour", state.value.messages.last().text)
        assertNull(stream.live.value.message)
        assertNull(stream.inFlightMessage())
        stream.flush() // idempotent
        assertEquals(2, state.value.messages.size)
    }

    @Test
    fun appendToExistingAnswer_keepsOneMessage() {
        // A plain answer already in the list is continued in place (same id), never duplicated.
        val existing = ChatMessage(fromUser = false, text = "Début. ")
        val state = MutableStateFlow(running().let { it.copy(messages = it.messages + existing) })
        val stream = AgentTurnStream(state, reducer, time, planMode = { false }, clock = { time.now })
        stream.accept(RuntimeEvent.AssistantDelta("s1", "Suite"))
        assertEquals(existing.id, stream.live.value.message!!.id)
        assertEquals(1, state.value.messages.size)
        stream.flush()
        assertEquals(listOf(existing.id), state.value.messages.drop(1).map { it.id })
        assertEquals("Début. Suite", state.value.messages.last().text)
    }

    @Test
    fun mixedTurn_sameTimelineAsPerDeltaPath() {
        val events = buildList<RuntimeEvent> {
            add(RuntimeEvent.SessionStarted("s1"))
            repeat(40) { add(RuntimeEvent.ThinkingDelta("s1", "pense$it ")) }
            repeat(50) { add(RuntimeEvent.AssistantDelta("s1", "a$it ")) }
            add(RuntimeEvent.ToolStarted("s1", "Bash", "npm test"))
            add(RuntimeEvent.ToolCompleted("s1", "Bash", "ok"))
            repeat(30) { add(RuntimeEvent.ThinkingDelta("s1", "re$it ")) }
            repeat(60) { add(RuntimeEvent.AssistantDelta("s1", "b$it ")) }
            add(RuntimeEvent.AssistantDelta("other-session", "IGNORED"))
            add(RuntimeEvent.SessionCompleted("s1"))
        }
        val old = MutableStateFlow(running().copy(activeSessionId = null))
        events.forEach { e -> old.update { reducer.reduce(it, e, false) } }

        val state = MutableStateFlow(running().copy(activeSessionId = null))
        val stream = AgentTurnStream(state, reducer, time, planMode = { false }, clock = { time.now })
        events.forEachIndexed { i, e ->
            time.advanceTo(i * 7L)
            if (!stream.accept(e)) {
                stream.flush()
                state.update { reducer.reduce(it, e, false) }
            }
        }
        fun shape(s: ChatSessionState) = s.messages.map { m ->
            listOf(m.fromUser, m.text, m.thinking, m.workItems.map { it.kind to it.detail })
        }
        assertEquals(shape(old.value), shape(state.value))
        assertTrue(state.value.messages.none { "IGNORED" in it.text })
        assertTrue(state.value.messages.any { it.thinking.startsWith("pense0 ") && it.thinking.contains("pense39") })
        assertEquals(old.value.isRunning, state.value.isRunning)
        assertEquals(old.value.liveThinkingText, state.value.liveThinkingText)
        assertTrue(state.value.messages.any { m -> m.workItems.any { it.kind == ActivityKind.TOOL } })
    }

    @Test
    fun thinkingStreamsLiveThenFoldsIntoState() {
        val state = MutableStateFlow(running())
        val stream = AgentTurnStream(state, reducer, time, planMode = { false }, clock = { time.now })
        stream.accept(RuntimeEvent.ThinkingDelta("s1", "Je "))
        assertTrue(state.value.liveThinking)
        assertEquals("Je ", state.value.liveThinkingText)
        time.advanceTo(5); stream.accept(RuntimeEvent.ThinkingDelta("s1", "réfléchis"))
        time.advanceTo(80)
        assertEquals("réfléchis", stream.live.value.thinking)
        assertEquals("Je ", state.value.liveThinkingText) // not copied per token
        stream.flush()
        assertEquals("Je réfléchis", state.value.liveThinkingText)
        assertEquals("", stream.live.value.thinking)
    }

    @Test
    fun deltasWhenStoppedOrForAnotherSessionAreDropped() {
        val state = MutableStateFlow(running().copy(isRunning = false))
        val stream = AgentTurnStream(state, reducer, time, planMode = { false }, clock = { time.now })
        assertTrue(stream.accept(RuntimeEvent.AssistantDelta("s1", "x")))
        assertNull(stream.live.value.message)
        state.value = running()
        stream.accept(RuntimeEvent.AssistantDelta("s2", "y"))
        assertNull(stream.live.value.message)
        assertTrue(!stream.accept(RuntimeEvent.SessionCompleted("s1")))
    }

    @Test
    fun planModeIsCarriedOnTheStreamedMessage() {
        val state = MutableStateFlow(running())
        val stream = AgentTurnStream(state, reducer, time, planMode = { true }, clock = { time.now })
        stream.accept(RuntimeEvent.AssistantDelta("s1", "1. Lire"))
        stream.flush()
        assertTrue(state.value.messages.last().planMode)
    }
}
