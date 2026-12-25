package com.jarves.mh.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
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
 * v21 (critic v2k R3 S4): warm DeepSeek Harness turns RUN through the real [DshRuntimeBridge] against a fake `dsh
 * --profile sdk` (JSON-RPC over stdin and the output file, [FakeCliProcess]) handed in by the test-only spawn seam: warm
 * reuse on the 2nd message, a key deleted mid-turn (process and gateway closed, nothing parked), a stop during the warm
 * wait (no fresh spawn), and the retire of a parked process when another chat's message comes (dsh has no round budget).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class V21DshWarmTurnTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var root: File
    private val spawners = mutableListOf<FakeCliProcess.Spawner>()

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

    // ---- the fake dsh SDK ----------------------------------------------------------------------------------------------

    private class Prompt(val id: Int, val sessionId: String, val text: String)

    private fun FakeCliProcess.reply(id: Int, result: JSONObject = JSONObject()) =
        write(JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result).toString())

    private fun FakeCliProcess.event(sessionId: String, type: String, data: JSONObject) = write(
        JSONObject().put("jsonrpc", "2.0").put("method", "session.event").put(
            "params",
            JSONObject().put("sessionId", sessionId).put("event", JSONObject().put("type", type).put("seq", 1).put("time", 1).put("data", data)),
        ).toString(),
    )

    private fun FakeCliProcess.status(sessionId: String, status: String) = write(
        JSONObject().put("jsonrpc", "2.0").put("method", "session.status")
            .put("params", JSONObject().put("sessionId", sessionId).put("status", status)).toString(),
    )

    /** One normal turn: the prompt's admission, running, the answer streamed, then turn/end. */
    private fun FakeCliProcess.answer(p: Prompt, text: String) {
        reply(p.id, JSONObject().put("messageId", "m-${p.id}"))
        status(p.sessionId, "running")
        event(p.sessionId, "assistant/chunk", JSONObject().put("turn", 1).put("step", 1)
            .put("chunk", JSONObject().put("type", "text-delta").put("index", 0).put("text", text)))
        event(p.sessionId, "turn/end", JSONObject().put("turn", 1).put("reason", JSONObject().put("kind", "completed")))
    }

    /** initialize / session/prompt / shutdown, as `dsh --profile sdk` speaks them; [onPrompt] runs each prompt. */
    private fun sdk(onPrompt: FakeCliProcess.(n: Int, p: Prompt) -> Unit): FakeCliProcess.() -> Unit = {
        var n = 0
        while (true) {
            val line = read() ?: break
            val frame = runCatching { JSONObject(line) }.getOrNull() ?: continue
            val id = frame.optInt("id", -1)
            when (frame.optString("method")) {
                "initialize" -> reply(id)
                "session/prompt" -> {
                    val params = frame.getJSONObject("params")
                    onPrompt(n++, Prompt(id, params.getString("sessionId"), params.getJSONArray("contentBlocks").getJSONObject(0).getString("text")))
                }
                "shutdown" -> {
                    exitWith(0)
                    reply(id)
                    break
                }
            }
        }
    }

    private fun prompts(p: FakeCliProcess): List<Prompt> = p.received.mapNotNull { line ->
        runCatching {
            val frame = JSONObject(line)
            if (frame.optString("method") != "session/prompt") return@runCatching null
            val params = frame.getJSONObject("params")
            Prompt(frame.getInt("id"), params.getString("sessionId"), params.getJSONArray("contentBlocks").getJSONObject(0).getString("text"))
        }.getOrNull()
    }

    // ---- driving the real bridge ------------------------------------------------------------------------------------

    private fun spawner(scriptFor: (Int) -> (FakeCliProcess.() -> Unit)) =
        FakeCliProcess.Spawner(File(root, "out"), scriptFor).also { spawners += it }

    private fun bridge(spawner: FakeCliProcess.Spawner) =
        DshRuntimeBridge(app, secretFor = { "sk-test-not-a-real-key" }, approvalModeFor = { ProjectApprovalMode.AUTO })
            .also { it.testSeam = spawner.seam(File(root, "rootfs")) }

    @Suppress("UNCHECKED_CAST")
    private fun pool(bridge: DshRuntimeBridge): CliWarmPool<ProcessWarmSession> =
        bridge.javaClass.getDeclaredField("warmPool").apply { isAccessible = true }.get(bridge) as CliWarmPool<ProcessWarmSession>

    private fun ends(events: List<RuntimeEvent>) = events.filter { it is RuntimeEvent.SessionFailed || it is RuntimeEvent.SessionCompleted }
    private fun text(events: List<RuntimeEvent>) = events.filterIsInstance<RuntimeEvent.AssistantDelta>().joinToString("") { it.text }

    private fun turn(bridge: DshRuntimeBridge, history: List<ChatMessage>, provider: ProviderProfile = ProviderProfile(ProviderKind.DEEPSEEK), projectId: String = "p1"): List<RuntimeEvent> = runBlocking {
        val events = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        val collector = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { events += it } }
        withTimeout(30_000) { bridge.startSession(projectId, "demo", ProjectKind.PROJECT, history.last().text, history, provider) }
        eventually { ends(events.toList()).isNotEmpty() }
        collector.cancel()
        events.toList()
    }

    private fun completed(events: List<RuntimeEvent>) {
        assertEquals("one end, a completion: $events", listOf(RuntimeEvent.SessionCompleted::class), ends(events).map { it::class })
    }

    private val u1 = ChatMessage(fromUser = true, text = "salut")
    private val a1 = ChatMessage(fromUser = false, text = "answer 0")
    private val u2 = ChatMessage(fromUser = true, text = "et la suite ?")

    @Test
    fun theSecondMessageGoesToTheWarmDshOnTheSameSession() {
        val spawner = spawner { sdk { n, p -> answer(p, "answer $n") } }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val cli = spawner.spawned.single()
        assertNotNull("parked after a good turn", pool(bridge).parkedSession())
        assertTrue("no shutdown sent to a kept process", cli.received.none { it.contains("\"shutdown\"") })

        val second = turn(bridge, listOf(u1, a1, u2))
        completed(second)
        assertEquals("answer 1", text(second))
        assertEquals("no second process", 1, spawner.spawned.size)
        val (first, next) = prompts(cli)
        assertEquals("only the new message", u2.text, next.text)
        assertEquals("on the session the process already holds", first.sessionId, next.sessionId)
        assertEquals("a warm turn's own request id", 101, next.id)
        assertNotNull("parked again", pool(bridge).parkedSession())
    }

    @Test
    fun aKeyDeletedMidTurnClosesTheProcessAndItsGatewayAndParksNothing() {
        val inTurn = CountDownLatch(1)
        val release = CountDownLatch(1)
        val spawner = spawner { sdk { n, p -> inTurn.countDown(); release.await(10, TimeUnit.SECONDS); answer(p, "answer $n") } }
        val bridge = bridge(spawner)
        // OpenRouter with a provider order: the turn starts its own routing gateway (it holds the key).
        val provider = ProviderProfile(ProviderKind.LLM_ROUTER, openRouterProviderOrder = "deepinfra")
        val events = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        runBlocking {
            val collector = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { events += it } }
            val turn = launch(Dispatchers.IO) { bridge.startSession("p1", "demo", ProjectKind.PROJECT, u1.text, listOf(u1), provider) }
            assertTrue("dsh is mid-turn", inTurn.await(20, TimeUnit.SECONDS))
            WarmCliSessions.shutdownAllCli() // what a key delete from the Coffre does
            release.countDown()
            withTimeout(30_000) { turn.join() }
            eventually { ends(events.toList()).isNotEmpty() }
            collector.cancel()
        }
        completed(events.toList())
        val settings = File(root, "rootfs").walkTopDown().filter { it.isFile && it.readText().contains("http://127.0.0.1:") }.toList()
        val port = settings.firstOrNull()?.readText()?.let { Regex("http://127\\.0\\.0\\.1:(\\d+)").find(it)?.groupValues?.get(1)?.toInt() }
        assertNotNull("dsh's settings point at this turn's local gateway", port)
        assertNull("nothing parked after a key delete", pool(bridge).parkedSession())
        val cli = spawner.spawned.single()
        assertTrue("the process is closed", eventually { !cli.isAlive })
        assertTrue("its stdin was closed first", cli.stdinClosed)
        assertTrue("the gateway that held the key is closed", eventually { !accepts(port!!) })
    }

    @Test
    fun aStopDuringTheWarmWaitSpawnsNoFreshProcess() {
        val secondArrived = CountDownLatch(1)
        // Answers the first prompt, then reads the second and never admits it (a dsh that stopped answering).
        val spawner = spawner { sdk { n, p -> if (n == 0) answer(p, "answer 0") else secondArrived.countDown() } }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val events = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        runBlocking {
            val collector = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { events += it } }
            val turn = launch(Dispatchers.IO) { bridge.startSession("p1", "demo", ProjectKind.PROJECT, u2.text, listOf(u1, a1, u2), ProviderProfile(ProviderKind.DEEPSEEK)) }
            assertTrue("the warm dsh got the prompt and is silent", secondArrived.await(20, TimeUnit.SECONDS))
            turn.cancel() // « Arrêter » during the warm wait
            withTimeout(30_000) { turn.join() }
            eventually { ends(events.toList()).isNotEmpty() }
            collector.cancel()
        }
        assertEquals("one end: ${ends(events)}", 1, ends(events).size)
        assertEquals("Stopped by user", (ends(events).single() as RuntimeEvent.SessionFailed).reason)
        assertEquals("no fresh process after a stop", 1, spawner.spawned.size)
        assertTrue("the silent warm dsh is ended", eventually { !spawner.spawned.single().isAlive })
        assertFalse("a stop is not a silence: warm stays on", pool(bridge).warmUnsupported)
    }

    @Test
    fun anotherChatsMessageRetiresTheParkedDshAndRunsFresh() {
        val spawner = spawner { sdk { n, p -> answer(p, "answer $n") } }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val other = ChatMessage(fromUser = true, text = "autre chat")
        val second = turn(bridge, listOf(other), projectId = "p2")
        completed(second)
        assertEquals("a fresh process for the other chat", 2, spawner.spawned.size)
        assertTrue("the first chat's dsh is ended", eventually { !spawner.spawned[0].isAlive })
        assertTrue("the other chat's prompt carries its own message", prompts(spawner.spawned[1]).single().text.contains(other.text))
        assertTrue("the first process never saw it", prompts(spawner.spawned[0]).none { it.text.contains(other.text) })
    }

    private fun accepts(port: Int): Boolean = runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 200) } }.isSuccess
}
