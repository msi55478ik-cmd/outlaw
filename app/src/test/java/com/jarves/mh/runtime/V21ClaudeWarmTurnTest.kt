package com.jarves.mh.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * v21 (critic v2k R3 S3 + S4): warm Claude Code turns RUN through the real [ClaudeRuntimeBridge] against a fake CLI
 * (stream-json in and out, [FakeCliProcess]) handed in by the test-only spawn seam: warm reuse on the 2nd message, a key
 * deleted mid-turn (process and gateway closed, nothing parked), a stop during the warm wait (no fresh spawn), the
 * round-budget retire, and a warm turn stopped on --max-turns re-run once in a fresh --resume process (S3).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class V21ClaudeWarmTurnTest {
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

    // ---- the fake Claude Code -------------------------------------------------------------------------------------

    private fun initLine() = JSONObject().put("type", "system").put("subtype", "init").put("session_id", SID).toString()

    private fun assistant(id: String, text: String? = null, toolUse: Boolean = false, parent: String? = null): String {
        val content = JSONArray()
        if (text != null) content.put(JSONObject().put("type", "text").put("text", text))
        if (toolUse) content.put(JSONObject().put("type", "tool_use").put("id", "toolu_$id").put("name", "Read").put("input", JSONObject().put("file_path", "README.md")))
        return JSONObject().put("type", "assistant").put("parent_tool_use_id", parent ?: JSONObject.NULL).put("session_id", SID)
            .put("message", JSONObject().put("id", id).put("role", "assistant").put("content", content)
                .put("stop_reason", if (toolUse) "tool_use" else "end_turn")).toString()
    }

    private fun result(numTurns: Int, subtype: String = "success") = JSONObject().put("type", "result").put("subtype", subtype)
        .put("is_error", subtype != "success").put("num_turns", numTurns).put("session_id", SID).toString()

    /** One normal answer: an assistant round-trip, then the result. */
    private fun FakeCliProcess.answer(n: Int, numTurns: Int = 1) {
        write(assistant("msg_$n", "answer $n"))
        write(result(numTurns))
    }

    /** `--input-format stream-json`: replays each user message (--replay-user-messages), then runs [turn] for it. */
    private fun stream(turn: FakeCliProcess.(n: Int, content: String) -> Unit): FakeCliProcess.() -> Unit = {
        var n = 0
        write(initLine())
        while (true) {
            val line = read() ?: break
            val json = runCatching { JSONObject(line) }.getOrNull() ?: continue
            if (json.optString("type") != "user") continue
            val content = json.getJSONObject("message").getString("content")
            write(JSONObject().put("type", "user").put("isReplay", true).put("session_id", SID)
                .put("message", JSONObject().put("role", "user").put("content", content)).toString())
            turn(n++, content)
        }
    }

    /** A per-message process (stdin closed after the prompt): answers once its input ended, then exits 0. */
    private fun perMessage(text: String): FakeCliProcess.() -> Unit = {
        do {
            val input = read()
        } while (input != null)
        write(initLine())
        write(assistant("msg_fresh", text))
        exitWith(0)
        write(result(1))
    }

    private fun stdinText(p: FakeCliProcess): String = p.received.joinToString("\n")
    private fun userContents(p: FakeCliProcess): List<String> =
        p.received.mapNotNull { runCatching { JSONObject(it).getJSONObject("message").getString("content") }.getOrNull() }

    // ---- driving the real bridge --------------------------------------------------------------------------------------

    private fun spawner(scriptFor: (Int) -> (FakeCliProcess.() -> Unit)) =
        FakeCliProcess.Spawner(File(root, "out"), scriptFor).also { spawners += it }

    private fun bridge(spawner: FakeCliProcess.Spawner) =
        ClaudeRuntimeBridge(app, secretFor = { "sk-test-not-a-real-key" }).also { it.testSeam = spawner.seam(File(root, "rootfs")) }

    @Suppress("UNCHECKED_CAST")
    private fun pool(bridge: ClaudeRuntimeBridge): CliWarmPool<ProcessWarmSession> =
        bridge.javaClass.getDeclaredField("warmPool").apply { isAccessible = true }.get(bridge) as CliWarmPool<ProcessWarmSession>

    private fun roundsCountAcrossTurns(bridge: ClaudeRuntimeBridge): Boolean =
        bridge.javaClass.getDeclaredField("roundsCountAcrossTurns").apply { isAccessible = true }.getBoolean(bridge)

    private fun ends(events: List<RuntimeEvent>) = events.filter { it is RuntimeEvent.SessionFailed || it is RuntimeEvent.SessionCompleted }
    private fun text(events: List<RuntimeEvent>) = events.filterIsInstance<RuntimeEvent.AssistantDelta>().joinToString("") { it.text }

    /** One turn through the real bridge; the events it emitted (read until its end event arrived). */
    private fun turn(bridge: ClaudeRuntimeBridge, history: List<ChatMessage>, provider: ProviderProfile = ProviderProfile(ProviderKind.CLAUDE)): List<RuntimeEvent> = runBlocking {
        val events = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        val collector = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { events += it } }
        withTimeout(30_000) { bridge.startSession("p1", "demo", ProjectKind.PROJECT, history.last().text, history, provider) }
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
    private val a2 = ChatMessage(fromUser = false, text = "answer 1")
    private val u3 = ChatMessage(fromUser = true, text = "merci")

    // ---- S4: the four warm-turn cases ----------------------------------------------------------------------------------

    @Test
    fun theSecondMessageGoesToTheWarmProcessAndOnlyTheNewMessageIsSent() {
        val spawner = spawner { stream { n, _ -> answer(n) } }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val cli = spawner.spawned.single()
        assertTrue("warm-capable launch", "--input-format" in cli.command && "--replay-user-messages" in cli.command)
        assertNotNull("parked after a good turn", pool(bridge).parkedSession())

        val second = turn(bridge, listOf(u1, a1, u2))
        completed(second)
        assertEquals("answer 1", text(second))
        assertEquals("no second process", 1, spawner.spawned.size)
        assertEquals("only the new message went to the warm process", u2.text, userContents(cli).last())
        assertEquals(2, userContents(cli).size)
        assertTrue(cli.isAlive)
        assertNotNull("parked again", pool(bridge).parkedSession())
    }

    @Test
    fun aKeyDeletedMidTurnClosesTheProcessAndItsGatewayAndParksNothing() {
        val inTurn = CountDownLatch(1)
        val release = CountDownLatch(1)
        val spawner = spawner { stream { n, _ -> inTurn.countDown(); release.await(10, TimeUnit.SECONDS); answer(n) } }
        val bridge = bridge(spawner)
        // An OpenAI-format provider: the turn starts its own local format gateway, which holds the key.
        val provider = ProviderProfile(ProviderKind.NVIDIA_NIM)
        val events = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        runBlocking {
            val collector = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { events += it } }
            val turn = launch(Dispatchers.IO) { bridge.startSession("p1", "demo", ProjectKind.PROJECT, u1.text, listOf(u1), provider) }
            assertTrue("the CLI is mid-turn", inTurn.await(20, TimeUnit.SECONDS))
            WarmCliSessions.shutdownAllCli() // what a key delete from the Coffre does
            release.countDown()
            withTimeout(30_000) { turn.join() }
            eventually { ends(events.toList()).isNotEmpty() }
            collector.cancel()
        }
        completed(events.toList())
        val cli = spawner.spawned.single()
        val gatewayUrl = cli.environment.values.firstOrNull { it.startsWith("http://127.0.0.1:") }
        assertNotNull("the CLI talked to this turn's local gateway: ${cli.environment.keys}", gatewayUrl)
        assertNull("nothing parked after a key delete", pool(bridge).parkedSession())
        assertTrue("the process is closed", eventually { !cli.isAlive })
        assertTrue("its stdin was closed first", cli.stdinClosed)
        val port = gatewayUrl!!.substringAfterLast(':').trimEnd('/').substringBefore('/').toInt()
        assertTrue("the gateway that held the key is closed", eventually { !accepts(port) })
    }

    @Test
    fun aStopDuringTheWarmWaitSpawnsNoFreshProcess() {
        val secondArrived = CountDownLatch(1)
        // Answers the first message, then reads the second and never replays it (a CLI that stopped answering).
        val spawner = spawner {
            {
                write(initLine())
                var n = 0
                while (true) {
                    read() ?: break
                    if (n++ == 0) {
                        write(JSONObject().put("type", "user").put("isReplay", true).put("message", JSONObject().put("role", "user").put("content", "x")).toString())
                        answer(0)
                    } else {
                        secondArrived.countDown()
                    }
                }
            }
        }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val events = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        runBlocking {
            val collector = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { events += it } }
            val turn = launch(Dispatchers.IO) { bridge.startSession("p1", "demo", ProjectKind.PROJECT, u2.text, listOf(u1, a1, u2), ProviderProfile(ProviderKind.CLAUDE)) }
            assertTrue("the warm process got the message and is silent", secondArrived.await(20, TimeUnit.SECONDS))
            turn.cancel() // « Arrêter » during the warm wait
            withTimeout(30_000) { turn.join() }
            eventually { ends(events.toList()).isNotEmpty() }
            collector.cancel()
        }
        assertEquals("one end: ${ends(events)}", 1, ends(events).size)
        assertEquals("Stopped by user", (ends(events).single() as RuntimeEvent.SessionFailed).reason)
        assertEquals("no fresh process after a stop", 1, spawner.spawned.size)
        assertTrue("the silent warm process is ended", eventually { !spawner.spawned.single().isAlive })
        assertFalse("a stop is not a silence: warm stays on", pool(bridge).warmUnsupported)
    }

    @Test
    fun aWarmProcessIsRetiredOnceItsRoundBudgetIsSpentAndTheNextMessageResumesFresh() {
        // The CLI's session file, as Claude Code keeps it inside the guest: the next fresh process can resume it.
        File(root, "rootfs/root/.claude/projects/-workspace-demo/$SID.jsonl").apply { parentFile?.mkdirs(); writeText("{}\n") }
        val spawner = spawner { index ->
            if (index == 0) {
                // 2nd message: one round-trip of its own but num_turns 12, counted across the stream (critic S4).
                stream { n, _ -> answer(n, numTurns = if (n == 0) 1 else 12) }
            } else {
                stream { n, _ -> answer(n + 2) }
            }
        }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val second = turn(bridge, listOf(u1, a1, u2))
        completed(second)
        assertEquals("answer 1", text(second))
        assertTrue("cross-message counting seen", roundsCountAcrossTurns(bridge))
        assertNull("retired, not parked", pool(bridge).parkedSession())
        assertTrue("the retired process is ended", eventually { !spawner.spawned[0].isAlive })

        val third = turn(bridge, listOf(u1, a1, u2, a2, u3))
        completed(third)
        assertEquals("a fresh process for the next message", 2, spawner.spawned.size)
        val fresh = spawner.spawned[1]
        assertEquals("resumed on the CLI session", SID, fresh.command.getOrNull(fresh.command.indexOf("--resume") + 1))
        assertEquals("only the new message, the session holds the rest", listOf(u3.text), userContents(fresh))
    }

    // ---- S3: a warm turn stopped on --max-turns ------------------------------------------------------------------------

    @Test
    fun aWarmTurnStoppedOnMaxTurnsIsRunAgainOnceInAFreshResumedProcess() {
        guestSessionFile()
        val spawner = spawner { index ->
            if (index == 0) {
                stream { n, _ ->
                    if (n == 0) {
                        answer(0)
                    } else {
                        // Two round-trips of its own (and a Task subagent's, which does not count), then error_max_turns:
                        // the CLI counted --max-turns across the stdin stream.
                        write(assistant("msg_a", toolUse = true))
                        write(assistant("msg_sub", "subagent", parent = "toolu_msg_a"))
                        write(assistant("msg_b", toolUse = true))
                        write(result(25, subtype = "error_max_turns"))
                    }
                }
            } else {
                perMessage("answer fresh")
            }
        }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val second = turn(bridge, listOf(u1, a1, u2))
        completed(second)
        assertEquals("the person sees the fresh answer, nothing of the subagent's", "answer fresh", text(second))
        assertEquals("exactly one fresh re-run", 2, spawner.spawned.size)
        val rerun = spawner.spawned[1]
        assertEquals("resumed on the warm session", SID, rerun.command.getOrNull(rerun.command.indexOf("--resume") + 1))
        assertFalse("a per-message process", "--input-format" in rerun.command)
        assertEquals("only this message goes again", u2.text, stdinText(rerun))
        assertTrue("the warm process is ended", eventually { !spawner.spawned[0].isAlive })
        assertTrue("cross-message counting is now known", roundsCountAcrossTurns(bridge))
        assertNull(pool(bridge).parkedSession())
    }

    @Test
    fun aKeyDeletedDuringAWarmTurnStoppedOnMaxTurnsIsNotReRunWithTheDeletedKey() {
        // A key delete (pool shutdown) lands while the warm turn runs; the turn then stops on --max-turns. The re-run would
        // start a fresh process and gateway with the key read at the turn's start: after a delete, nothing new may use it.
        guestSessionFile()
        val inTurn = CountDownLatch(1)
        val release = CountDownLatch(1)
        val spawner = spawner { index ->
            if (index == 0) {
                stream { n, _ ->
                    if (n == 0) {
                        answer(0)
                    } else {
                        inTurn.countDown()
                        release.await(10, TimeUnit.SECONDS)
                        write(assistant("msg_a", toolUse = true))
                        write(result(25, subtype = "error_max_turns"))
                    }
                }
            } else {
                perMessage("never")
            }
        }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val events = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        runBlocking {
            val collector = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { events += it } }
            val second = launch(Dispatchers.IO) { bridge.startSession("p1", "demo", ProjectKind.PROJECT, u2.text, listOf(u1, a1, u2), ProviderProfile(ProviderKind.CLAUDE)) }
            assertTrue("the warm CLI is mid-turn", inTurn.await(20, TimeUnit.SECONDS))
            WarmCliSessions.shutdownAllCli() // what a key delete from the Coffre does
            release.countDown()
            withTimeout(30_000) { second.join() }
            eventually { ends(events.toList()).isNotEmpty() }
            collector.cancel()
        }
        assertEquals("no fresh process after the key delete", 1, spawner.spawned.size)
        // Critic R2 N1: said in the person's language, whatever the CLI's own `is_error` on that line.
        assertEquals(keyChanged(), (ends(events.toList()).single() as RuntimeEvent.SessionFailed).reason)
        assertTrue("the warm process is ended", eventually { !spawner.spawned[0].isAlive })
        assertNull(pool(bridge).parkedSession())
    }

    @Test
    fun theReRunWithoutTheCliSessionInTheGuestStartsFreshWithTheWholeContext() {
        // Critic R1 S1: no <id>.jsonl in the guest (another CLI version, a forked session): `--resume` would fail with
        // « No conversation found »; the re-run carries the whole conversation instead.
        val spawner = spawner { index -> if (index == 0) warmThenMaxTurns() else perMessage("answer fresh") }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val second = turn(bridge, listOf(u1, a1, u2))
        completed(second)
        assertEquals("answer fresh", text(second))
        val rerun = spawner.spawned[1]
        assertFalse("no --resume on a session the guest does not hold: ${rerun.command}", "--resume" in rerun.command)
        assertTrue("the whole conversation goes", stdinText(rerun).contains(a1.text) && stdinText(rerun).contains(u2.text))
    }

    @Test
    fun theReRunStartsItsOwnGatewayAndBothGatewaysAreClosed() {
        // Critic R1 S3: an OpenAI-format provider. The warm process talks to its own gateway (closed with it at the
        // re-run); the re-run starts a new one, closed when the turn ends.
        guestSessionFile()
        val provider = ProviderProfile(ProviderKind.NVIDIA_NIM)
        val spawner = spawner { index -> if (index == 0) warmThenMaxTurns() else perMessage("answer fresh") }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1), provider))
        val second = turn(bridge, listOf(u1, a1, u2), provider)
        completed(second)
        assertEquals("answer fresh", text(second))
        assertEquals(2, spawner.spawned.size)
        val warmPort = gatewayPort(spawner.spawned[0])
        val rerunPort = gatewayPort(spawner.spawned[1])
        assertNotNull("the warm process had a gateway: ${spawner.spawned[0].environment.keys}", warmPort)
        assertNotNull("the re-run has its own gateway: ${spawner.spawned[1].environment.keys}", rerunPort)
        assertNotEquals("not the warm process's gateway", warmPort, rerunPort)
        assertTrue("the warm gateway is closed", eventually { !accepts(warmPort!!) })
        assertTrue("the re-run's gateway is closed with the turn", eventually { !accepts(rerunPort!!) })
    }

    @Test
    fun aStopDuringTheReRunEndsTheTurnWithNoThirdProcess() {
        // Critic R1 S3: « Arrêter » while the fresh re-run works.
        guestSessionFile()
        val rerunWorking = CountDownLatch(1)
        val spawner = spawner { index ->
            if (index == 0) {
                warmThenMaxTurns()
            } else {
                {
                    do {
                        val input = read()
                    } while (input != null)
                    write(initLine())
                    rerunWorking.countDown()
                    while (isAlive) Thread.sleep(20)
                }
            }
        }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val events = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        runBlocking {
            val collector = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { events += it } }
            val second = launch(Dispatchers.IO) { bridge.startSession("p1", "demo", ProjectKind.PROJECT, u2.text, listOf(u1, a1, u2), ProviderProfile(ProviderKind.CLAUDE)) }
            assertTrue("the re-run is working", rerunWorking.await(20, TimeUnit.SECONDS))
            second.cancel() // « Arrêter »
            withTimeout(30_000) { second.join() }
            eventually { ends(events.toList()).isNotEmpty() }
            collector.cancel()
        }
        assertEquals("one end: ${ends(events)}", 1, ends(events).size)
        assertEquals("Stopped by user", (ends(events).single() as RuntimeEvent.SessionFailed).reason)
        assertEquals("no third process", 2, spawner.spawned.size)
        assertTrue("both processes are ended", eventually { spawner.spawned.none { it.isAlive } })
        assertNull(pool(bridge).parkedSession())
    }

    @Test
    fun aKeyDeletedWhileTheWarmProcessIsRetiredForTheReRunStartsNothing() {
        // Critic R2 S2: the second window, after the max-turns line, while the warm process is being retired.
        guestSessionFile()
        val closing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val spawner = spawner { index -> if (index == 0) warmThenMaxTurns() else perMessage("never") }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        spawner.spawned[0].onStdinClose = { closing.countDown(); release.await(10, TimeUnit.SECONDS) }
        val events = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        runBlocking {
            val collector = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { events += it } }
            val second = launch(Dispatchers.IO) { bridge.startSession("p1", "demo", ProjectKind.PROJECT, u2.text, listOf(u1, a1, u2), ProviderProfile(ProviderKind.CLAUDE)) }
            assertTrue("the warm process is being retired for the re-run", closing.await(20, TimeUnit.SECONDS))
            WarmCliSessions.shutdownAllCli() // a key delete in that window
            release.countDown()
            withTimeout(30_000) { second.join() }
            eventually { ends(events.toList()).isNotEmpty() }
            collector.cancel()
        }
        assertEquals("no fresh process after the key delete", 1, spawner.spawned.size)
        assertEquals(keyChanged(), (ends(events.toList()).single() as RuntimeEvent.SessionFailed).reason)
        assertNull(pool(bridge).parkedSession())
    }

    @Test
    fun aMemoryTrimOrAnotherEnginesTurnDuringTheWarmTurnDoesNotCancelTheReRun() {
        // Critic R2 S1: only a key or sign-out change refuses the re-run; a trim, « Libérer » or another engine's turn
        // (which end every PARKED warm process) leave this turn's re-run alone.
        guestSessionFile()
        val inTurn = CountDownLatch(1)
        val release = CountDownLatch(1)
        val spawner = spawner { index ->
            if (index == 0) {
                stream { n, _ ->
                    if (n == 0) {
                        answer(0)
                    } else {
                        inTurn.countDown()
                        release.await(10, TimeUnit.SECONDS)
                        write(assistant("msg_a", toolUse = true))
                        write(result(25, subtype = "error_max_turns"))
                    }
                }
            } else {
                perMessage("answer fresh")
            }
        }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val events = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        runBlocking {
            val collector = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { events += it } }
            val second = launch(Dispatchers.IO) { bridge.startSession("p1", "demo", ProjectKind.PROJECT, u2.text, listOf(u1, a1, u2), ProviderProfile(ProviderKind.CLAUDE)) }
            assertTrue("the warm CLI is mid-turn", inTurn.await(20, TimeUnit.SECONDS))
            WarmCliSessions.shutdownAll() // a memory trim / « Libérer »
            release.countDown()
            withTimeout(30_000) { second.join() }
            eventually { ends(events.toList()).isNotEmpty() }
            collector.cancel()
        }
        completed(events.toList())
        assertEquals("answer fresh", text(events.toList()))
        assertEquals("the re-run ran", 2, spawner.spawned.size)
        assertNull("nothing parked: the trim's shutdown still holds for this turn's process", pool(bridge).parkedSession())
    }

    @Test
    fun theWarmAttemptsTextAndTheReRunsAnswerAreTwoParagraphs() {
        // Critic R2 N2: what the warm attempt already said stays on screen; the re-run's answer starts a new paragraph.
        guestSessionFile()
        val spawner = spawner { index ->
            if (index == 0) {
                stream { n, _ ->
                    if (n == 0) {
                        answer(0)
                    } else {
                        write(assistant("msg_a", "Je lis les fichiers.", toolUse = true))
                        write(result(25, subtype = "error_max_turns"))
                    }
                }
            } else {
                perMessage("answer fresh")
            }
        }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val second = turn(bridge, listOf(u1, a1, u2))
        completed(second)
        assertEquals("Je lis les fichiers.\n\nanswer fresh", text(second))
    }

    @Test
    fun aVaultWriteNoCliIsLaunchedWithDoesNotCancelTheReRun() {
        // Critic R3 S1: Outlaw's own engine (its provider pools, the Coffre, connectors, MCP OAuth: « outlaw.* ») and agy's
        // key are no CLI's credential; an MCP token refresh in another chat leaves this turn's re-run alone.
        for (namespace in listOf("outlaw.mcp", "outlaw.vault", "outlaw.anthropic", AgyKeyMode.VAULT_ID)) {
            val (spawner, events) = warmMaxTurnsWith { WarmCliSessions.vaultChanged(namespace) }
            completed(events)
            assertEquals(namespace, "answer fresh", text(events))
            assertEquals(namespace, 2, spawner.spawned.size)
            WarmCliSessions.shutdownAll()
        }
    }

    @Test
    fun aVaultWriteOfACliKeyOrSignInRefusesTheReRun() {
        // A provider key (namespace = the provider kind) or an ACP sign-in: the re-run would start with the old one.
        for (namespace in listOf(ProviderKind.CLAUDE.name, ProviderKind.NVIDIA_NIM.name, "ACP_CURSOR")) {
            val (spawner, events) = warmMaxTurnsWith { WarmCliSessions.vaultChanged(namespace) }
            assertEquals(namespace, keyChanged(), (ends(events).single() as RuntimeEvent.SessionFailed).reason)
            assertEquals(namespace, 1, spawner.spawned.size)
            WarmCliSessions.shutdownAll()
        }
    }

    @Test
    fun aKeyDeletedRightAfterTheReRunSpawnedGivesItNothingAndLeavesNoBlankParagraph() {
        // Critic R3 N2 (the third check, after the spawn) and N1 (no dangling paragraph above the failure).
        guestSessionFile()
        val spawner = spawner { index ->
            when (index) {
                0 -> stream { n, _ ->
                    if (n == 0) {
                        answer(0)
                    } else {
                        write(assistant("msg_a", "Je lis les fichiers.", toolUse = true))
                        write(result(25, subtype = "error_max_turns"))
                    }
                }
                else -> {
                    WarmCliSessions.shutdownAllCli() // runs inside the spawn, after the pre-spawn check
                    perMessage("never")
                }
            }
        }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val second = turn(bridge, listOf(u1, a1, u2))
        assertEquals(keyChanged(), (ends(second).single() as RuntimeEvent.SessionFailed).reason)
        assertEquals("what the warm attempt said, and no blank paragraph after it", "Je lis les fichiers.", text(second))
        assertEquals(2, spawner.spawned.size)
        assertTrue("the re-run never got the message", spawner.spawned[1].received.isEmpty())
        assertTrue("the re-run is ended", eventually { !spawner.spawned[1].isAlive })
        assertNull(pool(bridge).parkedSession())
    }

    @Test
    fun aMaxTurnsResultWithTheWholeBudgetUsedIsNotReRun() {
        // 25 own round-trips: the per-message budget really ran out; that is the CLI's honest answer, not re-run.
        val spawner = spawner { index ->
            if (index == 0) {
                stream { n, _ ->
                    if (n == 0) {
                        answer(0)
                    } else {
                        repeat(25) { write(assistant("msg_r$it", toolUse = true)) }
                        write(result(25, subtype = "error_max_turns"))
                    }
                }
            } else {
                perMessage("never")
            }
        }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val second = turn(bridge, listOf(u1, a1, u2))
        assertTrue("the max-turns failure is shown: ${ends(second)}", ends(second).single() is RuntimeEvent.SessionFailed)
        assertEquals("no re-run", 1, spawner.spawned.size)
        assertFalse(roundsCountAcrossTurns(bridge))
    }

    @Test
    fun aSubagentsEndTurnDoesNotEndTheWarmTurn() {
        // Critic R3 S3: a Task subagent's lines (parent_tool_use_id set) are not the main loop's: its end_turn is not the end.
        val spawner = spawner {
            stream { n, _ ->
                if (n == 0) {
                    answer(0)
                } else {
                    write(assistant("msg_a", toolUse = true))
                    write(assistant("msg_sub", "sub-result", parent = "toolu_msg_a"))
                    write(assistant("msg_b", "answer 1"))
                    write(result(2))
                }
            }
        }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val second = turn(bridge, listOf(u1, a1, u2))
        completed(second)
        val done = second.indexOfFirst { it is RuntimeEvent.SessionCompleted }
        val lastText = second.indexOfLast { it is RuntimeEvent.AssistantDelta }
        assertTrue("the turn ends after the main answer, not at the subagent's end_turn: $second", done > lastText)
        assertEquals("the subagent's text is not the person's answer", "answer 1", text(second))
        assertNotNull("parked again", pool(bridge).parkedSession())
    }

    /** The CLI's session file, as Claude Code keeps it inside the guest (what a `--resume` needs). */
    private fun guestSessionFile() =
        File(root, "rootfs/root/.claude/projects/-workspace-demo/$SID.jsonl").apply { parentFile?.mkdirs(); writeText("{}\n") }

    /** A warm process: the 1st message answered, the 2nd stopped on --max-turns after two round-trips of its own. */
    private fun warmThenMaxTurns(): FakeCliProcess.() -> Unit = stream { n, _ ->
        if (n == 0) {
            answer(0)
        } else {
            write(assistant("msg_a", toolUse = true))
            write(assistant("msg_b", toolUse = true))
            write(result(25, subtype = "error_max_turns"))
        }
    }

    private fun gatewayPort(p: FakeCliProcess): Int? = p.environment.values.firstOrNull { it.startsWith("http://127.0.0.1:") }
        ?.substringAfter("http://127.0.0.1:")?.takeWhile(Char::isDigit)?.toIntOrNull()

    /**
     * A warm 2nd message stopped on --max-turns, with [midTurn] run while the warm CLI works (before its max-turns line);
     * the re-run, if any, answers « answer fresh ». The spawner and the 2nd turn's events.
     */
    private fun warmMaxTurnsWith(midTurn: () -> Unit): Pair<FakeCliProcess.Spawner, List<RuntimeEvent>> {
        guestSessionFile()
        val inTurn = CountDownLatch(1)
        val release = CountDownLatch(1)
        val spawner = spawner { index ->
            if (index == 0) {
                stream { n, _ ->
                    if (n == 0) {
                        answer(0)
                    } else {
                        inTurn.countDown()
                        release.await(10, TimeUnit.SECONDS)
                        write(assistant("msg_a", toolUse = true))
                        write(result(25, subtype = "error_max_turns"))
                    }
                }
            } else {
                perMessage("answer fresh")
            }
        }
        val bridge = bridge(spawner)
        completed(turn(bridge, listOf(u1)))
        val events = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        runBlocking {
            val collector = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { events += it } }
            val second = launch(Dispatchers.IO) { bridge.startSession("p1", "demo", ProjectKind.PROJECT, u2.text, listOf(u1, a1, u2), ProviderProfile(ProviderKind.CLAUDE)) }
            assertTrue("the warm CLI is mid-turn", inTurn.await(20, TimeUnit.SECONDS))
            midTurn()
            release.countDown()
            withTimeout(30_000) { second.join() }
            eventually { ends(events.toList()).isNotEmpty() }
            collector.cancel()
        }
        return spawner to events.toList()
    }

    private fun keyChanged() = app.getString(com.jarves.mh.R.string.rt_claude_key_changed_mid_turn)

    private fun accepts(port: Int): Boolean = runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 200) } }.isSuccess

    private companion object {
        const val SID = "0b1c2d3e-4f50-4617-8293-a4b5c6d7e8f9"
    }
}
