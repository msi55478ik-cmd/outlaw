package com.jarves.mh.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.runtime.acp.AcpClient
import com.jarves.mh.runtime.acp.AcpEngines
import com.jarves.mh.runtime.acp.FakeAcpAgent
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * v21 (critic v2k R3 S4): warm ACP turns (Cursor's profile) RUN through the real [AcpRuntimeBridge] against the scripted
 * ACP agent of the ACP tests ([FakeAcpAgent]) inside a fake process ([FakeCliProcess]) handed in by the test-only spawn
 * seam: warm reuse on the 2nd message, a token deleted mid-turn (process closed, nothing parked), a stop during the warm
 * wait (no fresh spawn), and the retire of a parked agent when another chat's message comes (ACP has no round budget).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class V21AcpWarmTurnTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var root: File
    private val spawners = mutableListOf<FakeCliProcess.Spawner>()
    private val profile = AcpEngines.of(AgentKind.CURSOR)!!

    @Before
    fun setUp() {
        root = File(app.filesDir, "seam-root-${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        WarmCliSessions.shutdownAll()
        spawners.flatMap { it.spawned.toList() }.forEach { it.destroyForcibly() }
        root.deleteRecursively()
    }

    /** The scripted agent; [hold] (if any) runs before each prompt's final answer goes (the agent mid-turn). */
    private fun agent(scenario: String, hold: (() -> Unit)? = null): FakeCliProcess.() -> Unit = {
        val peer = acpPeer()
        val held = if (hold == null) peer else object : FakeAcpAgent.Peer by peer {
            override fun write(line: String) {
                if (line.contains("\"stopReason\"")) hold()
                peer.write(line)
            }
        }
        FakeAcpAgent(scenario, held).run()
    }

    private fun spawner(scriptFor: (Int) -> (FakeCliProcess.() -> Unit)) =
        FakeCliProcess.Spawner(File(root, "out"), scriptFor).also { spawners += it }

    private fun bridge(spawner: FakeCliProcess.Spawner) =
        AcpRuntimeBridge(app, profile, tokenFor = { "cursor-test-token-not-real" }).also { it.testSeam = spawner.seam(File(root, "rootfs")) }

    @Suppress("UNCHECKED_CAST")
    private fun pool(bridge: AcpRuntimeBridge): CliWarmPool<AcpWarmSession> =
        bridge.javaClass.getDeclaredField("warmPool").apply { isAccessible = true }.get(bridge) as CliWarmPool<AcpWarmSession>

    private fun ends(events: List<RuntimeEvent>) = events.filter { it is RuntimeEvent.SessionFailed || it is RuntimeEvent.SessionCompleted }
    private fun method(line: String) = runCatching { JSONObject(line).optString("method") }.getOrDefault("")
    private fun promptTexts(p: FakeCliProcess): List<String> = p.received.filter { method(it) == "session/prompt" }.map { line ->
        JSONObject(line).getJSONObject("params").getJSONArray("prompt").let { blocks ->
            (0 until blocks.length()).joinToString("") { blocks.getJSONObject(it).optString("text") }
        }
    }

    private fun turn(bridge: AcpRuntimeBridge, history: List<ChatMessage>, projectId: String = "p1"): List<RuntimeEvent> = runBlocking {
        val events = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        val collector = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { events += it } }
        withTimeout(30_000) { bridge.startSession(projectId, "demo", ProjectKind.PROJECT, history.last().text, history, ProviderProfile(ProviderKind.CLAUDE)) }
        eventually { ends(events.toList()).isNotEmpty() }
        collector.cancel()
        events.toList()
    }

    private fun completed(events: List<RuntimeEvent>) {
        assertEquals("one end, a completion: $events", listOf(RuntimeEvent.SessionCompleted::class), ends(events).map { it::class })
    }

    private val u1 = ChatMessage(fromUser = true, text = "salut")
    private val a1 = ChatMessage(fromUser = false, text = "Hello")
    private val u2 = ChatMessage(fromUser = true, text = "et la suite ?")

    @Test
    fun theSecondMessageGoesToTheWarmAgentOnTheSameAcpSession() {
        val spawner = spawner { agent("stream") }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val cli = spawner.spawned.single()
        assertNotNull("parked after a good turn", pool(bridge).parkedSession())

        completed(turn(bridge, listOf(u1, a1, u2)))
        assertEquals("no second process", 1, spawner.spawned.size)
        assertEquals("one ACP session for the chat", 1, cli.received.count { method(it) == "session/new" })
        assertTrue("its liveness was checked first", cli.received.any { method(it) == AcpClient.PING_METHOD })
        assertEquals("only the new message goes", u2.text, promptTexts(cli).last())
        assertNotNull("parked again", pool(bridge).parkedSession())
    }

    @Test
    fun aTokenDeletedMidTurnClosesTheProcessAndParksNothing() {
        val inTurn = CountDownLatch(1)
        val release = CountDownLatch(1)
        val spawner = spawner { agent("stream") { inTurn.countDown(); release.await(10, TimeUnit.SECONDS) } }
        val bridge = bridge(spawner)
        val events = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        runBlocking {
            val collector = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { events += it } }
            val turn = launch(Dispatchers.IO) { bridge.startSession("p1", "demo", ProjectKind.PROJECT, u1.text, listOf(u1), ProviderProfile(ProviderKind.CLAUDE)) }
            assertTrue("the agent is mid-turn", inTurn.await(20, TimeUnit.SECONDS))
            WarmCliSessions.shutdownAllCli() // what forgetting the agent's token does
            release.countDown()
            withTimeout(30_000) { turn.join() }
            eventually { ends(events.toList()).isNotEmpty() }
            collector.cancel()
        }
        completed(events.toList())
        val cli = spawner.spawned.single()
        assertEquals("the token reached the agent through its environment only", "cursor-test-token-not-real", cli.environment[profile.tokenEnv])
        assertNull("nothing parked after a token delete", pool(bridge).parkedSession())
        assertTrue("the process is closed", eventually { !cli.isAlive })
        assertTrue("its stdin was closed", cli.stdinClosed)
    }

    @Test
    fun aStopDuringTheWarmWaitSpawnsNoFreshProcess() {
        // Answers its first prompt, then nothing at all (the liveness ping included): an agent that stopped reading.
        val spawner = spawner { agent("deaf_after_first") }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val cli = spawner.spawned.single()
        val events = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        runBlocking {
            val collector = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { events += it } }
            val turn = launch(Dispatchers.IO) { bridge.startSession("p1", "demo", ProjectKind.PROJECT, u2.text, listOf(u1, a1, u2), ProviderProfile(ProviderKind.CLAUDE)) }
            assertTrue("the warm agent got the liveness ping", eventually { cli.received.any { method(it) == AcpClient.PING_METHOD } })
            turn.cancel() // « Arrêter » during the warm wait
            withTimeout(30_000) { turn.join() }
            eventually { ends(events.toList()).isNotEmpty() }
            collector.cancel()
        }
        assertEquals("one end: ${ends(events)}", 1, ends(events).size)
        assertEquals("Stopped by user", (ends(events).single() as RuntimeEvent.SessionFailed).reason)
        assertEquals("no fresh process after a stop", 1, spawner.spawned.size)
        assertTrue("the silent warm agent is ended", eventually { !cli.isAlive })
        assertFalse("a stop is not a silence: warm stays on", pool(bridge).warmUnsupported)
    }

    @Test
    fun anotherChatsMessageRetiresTheParkedAgentAndRunsFresh() {
        val spawner = spawner { agent("stream") }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val other = ChatMessage(fromUser = true, text = "autre chat")
        completed(turn(bridge, listOf(other), projectId = "p2"))
        assertEquals("a fresh process for the other chat", 2, spawner.spawned.size)
        assertTrue("the first chat's agent is ended", eventually { !spawner.spawned[0].isAlive })
        assertTrue(promptTexts(spawner.spawned[1]).single().contains(other.text))
        assertTrue("the first agent never saw it", promptTexts(spawner.spawned[0]).none { it.contains(other.text) })
    }
}
