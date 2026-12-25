package com.jarves.mh.runtime

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * v2k: the shared warm pool ([CliWarmPool]) with fake CLIs that speak each engine's warm protocol: Claude Code's
 * stream-json input (a replayed user line per message, then a `result`) and the dsh SDK's JSON-RPC (an immediate
 * `{messageId}` answer to session/prompt). Warm reuse, idle shutdown, fallback on silence (with the per-version
 * verdict), a stop during the warm wait (no spawn, no strike), keys, and the one-warm-engine rule. The real CLIs
 * (arm64, inside PRoot) are NOT run here: UNVERIFIED on a real phone.
 */
class V2kCliWarmPoolTest {
    private val dir = Files.createTempDirectory("v2kwarm").toFile()
    private val started = mutableListOf<Process>()

    @After
    fun tearDown() {
        WarmCliSessions.shutdownAll()
        started.forEach { runCatching { it.destroyForcibly() } }
        dir.deleteRecursively()
    }

    private fun fakeCli(script: String, out: File): Process =
        ProcessBuilder("sh", "-c", script).redirectErrorStream(true).redirectOutput(out).start().also { started += it }

    /** Claude Code with `--input-format stream-json --replay-user-messages`: per user line, its replay and a result. */
    private val claudeEveryLine =
        "while IFS= read -r l; do echo '{\"type\":\"user\",\"isReplay\":true}'; echo '{\"type\":\"result\",\"subtype\":\"success\"}'; done"
    private val claudeOnlyOnce =
        "IFS= read -r l; echo '{\"type\":\"user\",\"isReplay\":true}'; echo '{\"type\":\"result\",\"subtype\":\"success\"}'; while IFS= read -r l; do :; done"
    private val claudeWarnsOnly = "IFS= read -r l; echo '{\"type\":\"result\"}'; while IFS= read -r l; do echo 'warning: slow disk' >&2; done"

    /** The dsh SDK: answers every request with its own id (session/prompt's `{messageId}` admission). */
    private val dshAnswersEvery =
        "while IFS= read -r l; do id=\$(echo \"\$l\" | sed -n 's/.*\"id\":\\([0-9]*\\).*/\\1/p'); echo \"{\\\"jsonrpc\\\":\\\"2.0\\\",\\\"id\\\":\$id,\\\"result\\\":{\\\"messageId\\\":\\\"m\\\"}}\"; done"

    private class MemVerdicts : AgyWarmVerdicts {
        val strikes = HashMap<String, Int>()
        override fun isUnsupported(agyVersion: String) = (strikes[agyVersion] ?: 0) >= AgyWarmVerdicts.STRIKES_TO_DISABLE
        override fun strike(agyVersion: String) { strikes[agyVersion] = (strikes[agyVersion] ?: 0) + 1 }
        override fun works(agyVersion: String) { strikes.remove(agyVersion) }
    }

    private fun parked(pool: CliWarmPool<ProcessWarmSession>, script: String, key: String, conversation: String = "chat-A"): ProcessWarmSession {
        val out = File(dir, "out-${System.nanoTime()}.jsonl")
        val p = fakeCli(script, out)
        p.outputStream.write(ClaudeCliInvocation.userLine("first").toByteArray()); p.outputStream.flush()
        val deadline = System.currentTimeMillis() + 5_000
        while (out.length() == 0L && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue("fake CLI answered turn 1", out.length() > 0)
        Thread.sleep(50)
        val session = ProcessWarmSession(key, p, out, out.length(), conversation, wireSessionId = "wire-1")
        pool.park(session, pool.turnEpoch())
        return session
    }

    /**
     * What ClaudeRuntimeBridge.sendToWarm does with a warm session: the user line on its own writer thread, then only
     * the replay of THIS message within the timeout (critic S1/S3). Returns where the turn's own output starts, or -1.
     */
    private fun claudeSendAt(pool: CliWarmPool<ProcessWarmSession>, s: ProcessWarmSession, stopped: () -> Boolean = { false }): Long {
        val baseline = s.outputFile.length()
        ClaudeCliInvocation.writePrompt(s.process, ClaudeCliInvocation.userLine("second"), keepOpen = true)
        val end = CliWarmPool.awaitLineEnd(
            s.process, s.outputFile, baseline, pool.firstAnswerTimeoutMillis,
            { line -> ClaudeCliInvocation.isReplayOf(line, "second") }, stopped = stopped,
        )
        return if (pool.confirm(s, end >= 0, stopped())) end else -1
    }

    private fun claudeSend(pool: CliWarmPool<ProcessWarmSession>, s: ProcessWarmSession, stopped: () -> Boolean = { false }): Boolean =
        claudeSendAt(pool, s, stopped) >= 0

    private fun dead(p: Process): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (p.isAlive && System.currentTimeMillis() < deadline) Thread.sleep(20)
        return !p.isAlive
    }

    private val key = CliWarmPool.key("p1", "claude-sonnet", "", "DEMANDER", mapOf("ANTHROPIC_AUTH_TOKEN" to "sk-1"))

    @Test
    fun claudeTheSecondMessageOfTheChatGoesToTheSameProcess() {
        val pool = CliWarmPool<ProcessWarmSession>("claude", idleTimeoutMillis = 60_000, firstAnswerTimeoutMillis = 3_000)
        val s = parked(pool, claudeEveryLine, key)
        val taken = pool.take(key, "chat-A")
        assertSame(s, taken)
        assertTrue(claudeSend(pool, taken!!))
        assertTrue("the same process answered", s.process.isAlive)
        assertFalse(pool.warmUnsupported)
        pool.park(taken, pool.turnEpoch())
        pool.shutdown()
        assertTrue("clean shutdown ends the warm process", dead(s.process))
    }

    @Test
    fun claudeASilentWarmProcessFallsBackAndCountsOneStrikeForThisVersion() {
        val verdicts = MemVerdicts()
        val pool = CliWarmPool<ProcessWarmSession>("claude", 60_000, firstAnswerTimeoutMillis = 600)
        pool.rememberVerdicts(verdicts) { "2.1.263" }
        val s = parked(pool, claudeOnlyOnce, key)
        val taken = pool.take(key, "chat-A")!!
        val t0 = System.currentTimeMillis()
        assertFalse(claudeSend(pool, taken))
        assertTrue("gave up within the timeout", System.currentTimeMillis() - t0 < 4_000)
        assertTrue("warm off for this app run", pool.warmUnsupported)
        assertEquals(1, verdicts.strikes["2.1.263"])
        assertTrue("the silent warm process is shut down", dead(s.process))
        // From now on nothing is kept warm: a process parked after its turn is shut down, never reused.
        val s2 = parked(pool, claudeEveryLine, key)
        assertTrue(dead(s2.process))
        assertNull(pool.take(key, "chat-A"))
    }

    @Test
    fun aStderrLineIsNotAnAnswer() {
        val pool = CliWarmPool<ProcessWarmSession>("claude", 60_000, firstAnswerTimeoutMillis = 600)
        parked(pool, claudeWarnsOnly, key)
        assertFalse("a warning on stderr is not the CLI answering", claudeSend(pool, pool.take(key, "chat-A")!!))
    }

    @Test
    fun aVersionRememberedSilentStartsColdAndANewVersionTriesWarmAgain() {
        val verdicts = MemVerdicts().apply { strikes["2.1.263"] = 2 }
        var version = "2.1.263"
        val pool = CliWarmPool<ProcessWarmSession>("claude", 60_000, 600)
        pool.rememberVerdicts(verdicts) { version }
        assertTrue(pool.warmUnsupported)
        version = "2.1.300"
        assertFalse("an update is tried warm again", pool.warmUnsupported)
    }

    @Test
    fun aStopDuringTheWarmWaitSpawnsNothingAndCountsNoStrike() {
        val verdicts = MemVerdicts()
        val pool = CliWarmPool<ProcessWarmSession>("claude", 60_000, firstAnswerTimeoutMillis = 10_000)
        pool.rememberVerdicts(verdicts) { "2.1.263" }
        val s = parked(pool, claudeOnlyOnce, key)
        val taken = pool.take(key, "chat-A")!!
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        Thread { Thread.sleep(200); stop.set(true) }.start()
        val t0 = System.currentTimeMillis()
        assertFalse(claudeSend(pool, taken) { stop.get() })
        assertTrue("« Arrêter » ends the wait at once", System.currentTimeMillis() - t0 < 3_000)
        assertFalse("a stop says nothing about the CLI", pool.warmUnsupported)
        assertTrue(verdicts.strikes.isEmpty())
        assertTrue(dead(s.process))
        var spawned = 0
        try {
            pool.freshUnlessStopped({ stop.get() }) { spawned++ }
            fail("a stopped turn must not spawn")
        } catch (_: AgyStoppedBeforeSpawn) {
        }
        assertEquals(0, spawned)
    }

    @Test
    fun anIdleWarmProcessIsShutDownAfterTheTimeout() {
        val pool = CliWarmPool<ProcessWarmSession>("dsh", idleTimeoutMillis = 300, firstAnswerTimeoutMillis = 3_000)
        val s = parked(pool, dshAnswersEvery, key)
        assertTrue("idle timeout ends the warm process", dead(s.process))
        assertNull(pool.parkedSession())
    }

    @Test
    fun androidBackgroundShutsOnlyAnIdleWarmProcess() {
        var now = 1_000_000L
        val pool = CliWarmPool<ProcessWarmSession>("claude", 600_000, 3_000, clock = { now })
        val s = parked(pool, claudeEveryLine, key)
        assertFalse(pool.shutdownIfIdleFor(60_000))
        assertTrue(s.process.isAlive)
        now += 60_000
        assertTrue(pool.shutdownIfIdleFor(60_000))
        assertTrue(dead(s.process))
    }

    @Test
    fun anotherChatOrKeyNeverReusesTheProcess() {
        val pool = CliWarmPool<ProcessWarmSession>("claude", 60_000, 3_000)
        val s1 = parked(pool, claudeEveryLine, key)
        assertNull("another chat", pool.take(key, "chat-B"))
        assertTrue("the mismatched one is shut down", dead(s1.process))
        val s2 = parked(pool, claudeEveryLine, key)
        assertNull("another key", pool.take(CliWarmPool.key("p1", "claude-sonnet", "", "DEMANDER", mapOf("ANTHROPIC_AUTH_TOKEN" to "sk-2")), "chat-A"))
        assertTrue(dead(s2.process))
        val s3 = parked(pool, claudeEveryLine, key)
        assertNull("another mode", pool.take(CliWarmPool.key("p1", "claude-sonnet", "", "AUTO", mapOf("ANTHROPIC_AUTH_TOKEN" to "sk-1")), "chat-A"))
        assertTrue(dead(s3.process))
        val s4 = parked(pool, claudeEveryLine, key)
        assertNull("no chat fingerprint", pool.take(key, null))
        assertTrue(dead(s4.process))
    }

    @Test
    fun theKeyIsAHashThatHoldsNoSecretAndCoversTheExtras() {
        val a = CliWarmPool.key("p1", "m", "", "AUTO", mapOf("K" to "value-that-must-not-leak"), "mcp-A")
        assertEquals(64, a.length)
        assertFalse(a.contains("value-that-must-not-leak"))
        assertTrue(a != CliWarmPool.key("p1", "m", "", "AUTO", mapOf("K" to "value-that-must-not-leak"), "mcp-B"))
    }

    @Test
    fun dshTheWarmPromptIsAnsweredOnTheSameSession() {
        val pool = CliWarmPool<ProcessWarmSession>("dsh", 60_000, 3_000)
        val s = parked(pool, dshAnswersEvery, key)
        val taken = pool.take(key, "chat-A")!!
        val baseline = taken.outputFile.length()
        val frame = JSONObject().put("jsonrpc", "2.0").put("id", 101).put("method", "session/prompt")
            .put("params", JSONObject().put("sessionId", taken.wireSessionId))
        taken.process.outputStream.write((frame.toString() + "\n").toByteArray()); taken.process.outputStream.flush()
        assertTrue(CliWarmPool.awaitLine(taken.process, taken.outputFile, baseline, 3_000, { DshRuntimeBridge.isAnswerTo(it, 101) }))
        assertFalse("another request's answer is not this one's", DshRuntimeBridge.isAnswerTo("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{}}", 101))
        assertTrue(DshRuntimeBridge.isAnswerTo("{\"jsonrpc\":\"2.0\",\"id\":101,\"error\":{\"message\":\"x\"}}", 101))
        assertFalse(DshRuntimeBridge.isAnswerTo("{\"jsonrpc\":\"2.0\",\"method\":\"session.status\",\"id\":101}", 101))
        assertTrue(s.process.isAlive)
    }

    @Test
    fun dshParserReadsTheWarmPromptIdAsTheAdmission() {
        val warm = DshSdkProtocolParser("wire-1", promptId = 101)
        assertEquals(DshSdkProtocolEvent.PromptAccepted, warm.parseLine("{\"jsonrpc\":\"2.0\",\"id\":101,\"result\":{\"messageId\":\"m\"}}"))
        assertEquals(DshSdkProtocolEvent.Initialized, warm.parseLine("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}"))
        assertEquals(DshSdkProtocolEvent.Ignored, warm.parseLine("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{}}"))
        assertEquals(DshSdkProtocolEvent.PromptAccepted, DshSdkProtocolParser("s").parseLine("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{}}"))
    }

    @Test
    fun claudeWarmInvocationKeepsStdinForStreamJson() {
        val warm = ClaudeCliInvocation.plan("claude", "m", null, "FULL", "NEW", resumeId = null, warm = true)
        assertTrue(warm.args.containsAll(listOf("--input-format", "stream-json", "--replay-user-messages", "--output-format")))
        val line = JSONObject(warm.stdin.trim())
        assertEquals("user", line.getString("type"))
        assertEquals("FULL", line.getJSONObject("message").getString("content"))
        assertTrue(warm.stdin.endsWith("\n"))
        val cold = ClaudeCliInvocation.plan("claude", "m", null, "FULL", "NEW", resumeId = null)
        assertFalse(cold.args.contains("--input-format"))
        assertEquals("FULL", cold.stdin)
        class Sink : OutputStream() {
            val bytes = ByteArrayOutputStream()
            var closed = false
            override fun write(b: Int) = bytes.write(b)
            override fun close() { closed = true }
        }
        val sink = Sink()
        val p = object : Process() {
            override fun getOutputStream() = sink
            override fun getInputStream() = java.io.ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream() = java.io.ByteArrayInputStream(ByteArray(0))
            override fun waitFor() = 0
            override fun exitValue() = 0
            override fun destroy() {}
        }
        ClaudeCliInvocation.writePrompt(p, warm.stdin, keepOpen = true).join(5_000)
        assertEquals(warm.stdin, sink.bytes.toString(Charsets.UTF_8.name()))
        assertFalse("a warm-capable process keeps its stdin", sink.closed)
        assertTrue(ClaudeCliInvocation.isEvent("{\"type\":\"user\",\"isReplay\":true}"))
        assertFalse(ClaudeCliInvocation.isEvent("warning: {\"type\":\"x\"}"))
    }

    @Test
    fun oneWarmEngineOnThePhoneAndAppWideEventsReachEveryEngine() {
        val claudeOwner = Any()
        val dshOwner = Any()
        val agyOwner = Any()
        val claude = CliWarmPool<ProcessWarmSession>("claude", 60_000, 3_000).also { WarmCliSessions.register(it, claudeOwner) }
        val dsh = CliWarmPool<ProcessWarmSession>("dsh", 60_000, 3_000).also { WarmCliSessions.register(it, dshOwner) }
        var agyShut = 0
        WarmCliSessions.register(agyOwner, cli = false, shutdown = { agyShut++ }, shutdownIfIdle = { false })

        val c = parked(claude, claudeEveryLine, key)
        val d = parked(dsh, dshAnswersEvery, key)
        assertTrue("parking dsh shuts the warm Claude", dead(c.process))
        assertEquals("agy keeps its own PERF127 rules: another engine never ends it (critic S9)", 0, agyShut)
        assertSame(d, dsh.parkedSession())
        WarmCliSessions.turnStarting(Any())
        assertTrue("a runtime with no warm process (Outlaw, OpenCode) shuts nothing (critic S7)", d.process.isAlive)
        WarmCliSessions.turnStarting(agyOwner)
        assertTrue("an agy turn ends the warm CLI", dead(d.process))
        val d1 = parked(dsh, dshAnswersEvery, key)

        WarmCliSessions.turnStarting(dshOwner)
        assertTrue("a dsh turn keeps dsh's own warm process", d1.process.isAlive)
        WarmCliSessions.turnStarting(claudeOwner)
        assertTrue("a Claude turn shuts the warm dsh", dead(d1.process))

        val d2 = parked(dsh, dshAnswersEvery, key)
        val agyBefore = agyShut
        WarmCliSessions.shutdownAllCli()
        assertTrue("a key delete shuts every warm CLI", dead(d2.process))
        assertEquals("agy keeps its own key rules", agyBefore, agyShut)
        WarmCliSessions.shutdownAll()
        assertEquals("engine switch / trim reaches agy too", agyBefore + 1, agyShut)
        assertNotNull("the owners stay referenced for the whole test (weakly held by the hub)", listOf(claudeOwner, dshOwner, agyOwner))
    }

    @Test
    fun aShutdownDuringATurnMeansTheTurnNeverParks() {
        // Critic M1: a key delete / sign-out / engine switch landing while a turn holds the session (taken out of the
        // pool, or a fresh process not parked yet) used to find nothing; the turn then parked the old process.
        val owner = Any()
        val pool = CliWarmPool<ProcessWarmSession>("claude", 60_000, 3_000).also { WarmCliSessions.register(it, owner) }
        val s = parked(pool, claudeEveryLine, key)
        val epoch = pool.turnEpoch()
        val taken = pool.take(key, "chat-A")!!
        WarmCliSessions.shutdownAllCli()
        pool.park(taken, epoch)
        assertNull("never parked after the shutdown", pool.parkedSession())
        assertTrue("the process started with the old key is ended", dead(s.process))

        val out = File(dir, "fresh.jsonl")
        val fresh = ProcessWarmSession(key, fakeCli(claudeEveryLine, out), out, 0L, "chat-A")
        val freshEpoch = pool.turnEpoch()
        WarmCliSessions.shutdownAll()
        pool.park(fresh, freshEpoch)
        assertNull(pool.parkedSession())
        assertTrue("a fresh process of a turn that saw the shutdown is ended too", dead(fresh.process))

        val ok = parked(pool, claudeEveryLine, key)
        assertSame("without a shutdown the turn parks as before", ok, pool.parkedSession())
        assertNotNull(owner)
    }

    @Test
    fun onlyTheReplayOfThisMessageIsTheAnswerAndTheTurnReadsPastIt() {
        // Critic S1: a late `result` of the previous turn, a tool result or a replay of another text is not the answer.
        assertFalse(ClaudeCliInvocation.isReplayOf("{\"type\":\"result\",\"subtype\":\"success\"}", "salut"))
        assertFalse(ClaudeCliInvocation.isReplayOf("{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\"}]}}", "salut"))
        assertFalse(ClaudeCliInvocation.isReplayOf("{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":\"autre\"}}", "salut"))
        assertFalse(ClaudeCliInvocation.isReplayOf("warning: {\"type\":\"user\",\"isReplay\":true}", "salut"))
        assertTrue(ClaudeCliInvocation.isReplayOf("{\"type\":\"user\",\"isReplay\":true,\"session_id\":\"s\"}", "salut"))
        assertTrue(ClaudeCliInvocation.isReplayOf(ClaudeCliInvocation.userLine("salut").trim(), "salut"))

        val pool = CliWarmPool<ProcessWarmSession>("claude", 60_000, 3_000)
        // A CLI that first writes a leftover `result` of the previous turn, then the replay and this turn's result.
        val lateThenReplay = "IFS= read -r l; echo '{\"type\":\"result\",\"subtype\":\"success\"}'; " +
            "while IFS= read -r l; do echo '{\"type\":\"result\",\"subtype\":\"late\"}'; sleep 0.2; " +
            "echo '{\"type\":\"user\",\"isReplay\":true}'; echo '{\"type\":\"result\",\"subtype\":\"this-turn\"}'; done"
        val s = parked(pool, lateThenReplay, key)
        val taken = pool.take(key, "chat-A")!!
        val start = claudeSendAt(pool, taken)
        assertTrue("the replay answered", start > 0)
        Thread.sleep(300)
        val rest = s.outputFile.readBytes().copyOfRange(start.toInt(), s.outputFile.length().toInt()).toString(Charsets.UTF_8)
        assertFalse("the late line of the previous turn is not this turn's output", rest.contains("late"))
        assertTrue(rest.contains("this-turn"))
    }

    @Test
    fun androidFourteenBackgroundShutsASessionIdleForAMinuteOrMore() {
        var now = 1_000_000L
        val owner = Any()
        val pool = CliWarmPool<ProcessWarmSession>("dsh", 600_000, 3_000, clock = { now }).also { WarmCliSessions.register(it, owner) }
        val s = parked(pool, dshAnswersEvery, key)
        now += 59_000
        WarmCliSessions.shutdownAllIfIdleFor(60_000)
        assertTrue("idle 59 s: kept", s.process.isAlive)
        now += 1_000
        WarmCliSessions.shutdownAllIfIdleFor(60_000)
        assertTrue("idle 60 s: shut", dead(s.process))
        assertNull(pool.parkedSession())
        assertNotNull(owner)
    }

    @Test
    fun claudeResultCarriesItsRoundTrips() {
        assertEquals(7, ClaudeCliInvocation.numTurns("{\"type\":\"result\",\"subtype\":\"success\",\"num_turns\":7}"))
        assertNull(ClaudeCliInvocation.numTurns("{\"type\":\"assistant\",\"num_turns\":7}"))
        assertNull(ClaudeCliInvocation.numTurns("not json"))
    }

    @Test
    fun aWarmSessionThatIsNotParkedAgainClosesItsGatewayAndLogEvenWhenItsProcessIsDead() {
        // Critic R2 S1: the bridges end a taken, not re-parked session with shutdown(); its resources must close even
        // when the process already died (a stop, a failure).
        val out = File(dir, "dead.jsonl").apply { writeText("x") }
        val p = fakeCli("exit 0", File(dir, "dead-out.jsonl"))
        assertTrue(dead(p))
        val closed = java.util.concurrent.CountDownLatch(1)
        val s = ProcessWarmSession(key, p, out, 0L, "chat-A", resources = listOf(AutoCloseable { closed.countDown() }, AutoCloseable { out.delete() }))
        s.shutdown()
        assertTrue("the gateway (holding the key) is closed", closed.await(5, java.util.concurrent.TimeUnit.SECONDS))
        val deadline = System.currentTimeMillis() + 5_000
        while (out.exists() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertFalse("the chat's output log is deleted", out.exists())
    }

    @Test
    fun maxTurnsCountedAcrossMessagesIsDetectedFromTheResult() {
        // Critic R2 S4: retire on evidence, not on a guess.
        assertEquals("msg_1", ClaudeCliInvocation.assistantId("{\"type\":\"assistant\",\"message\":{\"id\":\"msg_1\",\"content\":[]}}"))
        assertNull(ClaudeCliInvocation.assistantId("{\"type\":\"user\",\"message\":{\"id\":\"msg_1\"}}"))
        assertNull("a subagent's round-trip is not the main loop's (critic R3 S3)",
            ClaudeCliInvocation.assistantId("{\"type\":\"assistant\",\"parent_tool_use_id\":\"toolu_1\",\"message\":{\"id\":\"msg_2\"}}"))
        assertEquals("msg_3", ClaudeCliInvocation.assistantId("{\"type\":\"assistant\",\"parent_tool_use_id\":null,\"message\":{\"id\":\"msg_3\"}}"))
        assertTrue(ClaudeCliInvocation.isMaxTurns("{\"type\":\"result\",\"subtype\":\"error_max_turns\",\"num_turns\":25}"))
        assertFalse(ClaudeCliInvocation.isMaxTurns("{\"type\":\"result\",\"subtype\":\"success\"}"))
        assertFalse("3 round-trips, num_turns 3: per message", ClaudeCliInvocation.countsAcrossTurns(3, 3))
        assertFalse("one of slack", ClaudeCliInvocation.countsAcrossTurns(4, 3))
        assertTrue("3 round-trips, num_turns 6: counted across the stream", ClaudeCliInvocation.countsAcrossTurns(6, 3))
    }
}
