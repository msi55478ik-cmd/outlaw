package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import org.junit.Test
import kotlinx.coroutines.launch

/**
 * ADR 0007 §1 — the never-auto-approve invariant (WORK_BREAKDOWN §3 A, first item).
 *
 * Static half: every allow emitter in app/src/main (Kotlin, shell, JSON, JS, assets — so lane L's `outlaw-hook` shim
 * and every bundled plugin hook are covered the day they land) is in [KNOWN]; an allow reply file is built only by
 * [AllowReplyWriter], reached only from the three writers. Dynamic half: timeout, stop, orphan drain, late and
 * repeated answers never produce an allow.
 */
class NeverAutoApproveInvariantTest {
    private val tmp: File = Files.createTempDirectory("a-invariant").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    private val main: File = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }

    private val emitters = listOf(
        Regex("""replyJson\(\s*true"""),
        Regex("""replyJson\(\s*allow\s*=\s*true"""),
        Regex("""allowJson\("""),
        Regex(""""decision"\s*:\s*"allow""""),
        Regex("""\\?"decision\\?"\s*:\s*\\?"allow"""),
        Regex("""put\(\s*"decision"\s*,\s*"allow"\s*\)"""),
        Regex(""""behavior"\s*:\s*"allow""""),
        Regex("""writeText\(\s*"allow"\s*\)"""),
        Regex(""""permissionDecision"\s*:\s*"allow""""),
        // 0.4.3's Claude hook builds its decision in node: permissionDecision:ok?"allow":"deny".
        Regex("""permissionDecision\s*:\s*\w+\s*\?\s*"allow""""),
        // Native engine (contract v2, HX0c): building an allow verdict or a cleared gate result is an allow emitter too.
        Regex("""ApprovalVerdict\.Allowed\("""),
        Regex("""\bAllowed\(\s*(source\s*=\s*)?AllowSource\."""),
        Regex("""GateResult\.Cleared\("""),
        // L6 (0.6): an ACP client allows by answering session/request_permission with an allow option.
        Regex(""""allow_(once|always)""""),
        Regex("""put\(\s*"outcome"\s*,\s*"selected"\s*\)"""),
    )

    /** File (relative to app/src/main) → why it may emit an allow. Anything else failing here is a 4th writer. */
    private val KNOWN = mapOf(
        "java/com/jarves/mh/hooks/ApprovalProtocol.kt" to "replyJson/allowJson implementation + hook script (read-only tools, outlaw-ask, the person's « Toujours autoriser » list = writer c)",
        "java/com/jarves/mh/hooks/AllowReplyWriter.kt" to "the single allow reply sink",
        "java/com/jarves/mh/hooks/ClaudeApprovalHook.kt" to "0.4.3 Claude PreToolUse broker hook: read-only tools, else allow only on the broker's reply (writers a–c)",
        "java/com/jarves/mh/outlaw/tool/BrokerApprovalPort.kt" to "H3 native broker port: maps a broker reply written by AllowReplyWriter (reason = one AllowSource) to ApprovalVerdict.Allowed; builds no reply (see nativeTimeoutStopAndErrorNeverAllow)",
        "java/com/jarves/mh/outlaw/tool/ToolGate.kt" to "native engine: the ONE clearance point; Cleared only for policy RunWithoutAsking or a port Allowed verdict (H3's broker port must be added here, justified, with its dynamic test)",
        "java/com/jarves/mh/hooks/ClaudePermissionSettings.kt" to "Claude: 0.4.2 blanket hook written ONLY in Auto; « Demander »/Plan hook allows only on the broker's reply file",
        "java/com/jarves/mh/runtime/acp/AcpPermissionGate.kt" to "L6 ACP engines: allow_once only for read/search kinds, the person's explicit Auto, or the broker's reply file 'allow' (writers a–c); never allow_always",
        "java/com/jarves/mh/runtime/acp/AcpClient.kt" to "L6 ACP wire: sends the gate's choice only if the agent offered it; any error/crash/cancel = refusal or « cancelled »",
    )

    private fun sources(): List<File> = main.walkTopDown()
        .filter { it.isFile && it.extension in setOf("kt", "java", "sh", "json", "js", "mjs", "py", "txt") }
        .toList()

    /**
     * AGYCUT2 (1.4.2): a fourth source, SAFE_LIST, by Guest's explicit decision (DECISIONS D-AGYCUT2-SAFE): Outlaw's
     * fixed safe list while « Mode strict » is off. Still exactly these, and only the two taps count as a person's yes.
     */
    /*
     * Approvals rework — updated to the owner's new decision (Guest 2026-10-26 10:18Z: « les meilleurs harnais ne demandent
     * pas d'autorisation pour faire des recherches ou des trucs simples »): a fifth source, MODE_POLICY, the project's
     * approval level (Auto / Libre). Still exactly these, still only the two taps count as a person's yes.
     */
    @Test fun exactlyFiveAllowSources_onlyTheTwoTapsAreThePerson() {
        assertEquals(listOf("CARD_TAP", "UNLOCKED_NOTIFICATION", "ALWAYS_LIST", "SAFE_LIST", "MODE_POLICY"), AllowSource.entries.map { it.name })
        assertEquals(listOf("CARD_TAP", "UNLOCKED_NOTIFICATION"), AllowSource.entries.filter { it.byPerson }.map { it.name })
    }

    /** The level's allow has ONE writer, the broker, after the hard-deny check and never in « Prudent ». */
    @Test fun modePolicyIsWrittenOnlyByTheBrokerAfterTheHardDeny() {
        val writers = sources().filter { "AllowSource.MODE_POLICY" in it.readText() }.map { it.name }.toSet()
        assertEquals(setOf("ApprovalBroker.kt"), writers)
        val broker = File(main, "java/com/jarves/mh/hooks/ApprovalBroker.kt").readText()
        val at = broker.indexOf("AllowReplyWriter.allow(dir, id, AllowSource.MODE_POLICY")
        assertTrue("the broker's one MODE_POLICY writer", at > 0 && broker.indexOf("AllowReplyWriter.allow(dir, id, AllowSource.MODE_POLICY", at + 1) < 0)
        val cond = broker.substring(broker.lastIndexOf("if ((level", at), at)
        // 0.1.1 F (Guest « Oui » 2026-10-31 10:09): in Prudent, only a write inside the project's folder (EDIT_IN_PROJECT), and
        // only when the app says so (never in Plan); every other kind still never passes in Prudent.
        // OUTLAW 0.2.2 A (Guest 2026-11-03): was « (level != PRUDENT || freeEdit) » — in Prudent the quiet list (reads,
        // searches, git status/log/diff, tests) passes too, never past « Mode strict » nor the build guard.
        assertTrue("never in Prudent but a free in-project edit or the quiet list, only on the policy's ALLOW: $cond",
            "(level != ApprovalLevel.PRUDENT || freeEdit || quiet)" in cond && "PolicyVerdict.ALLOW" in cond)
        val quiet = broker.substring(broker.indexOf("val quiet ="), broker.indexOf("if ((level", broker.indexOf("val quiet =")))
        assertTrue("the quiet list respects Mode strict and the build guard: $quiet",
            "ApprovalPolicy.quietEverywhere(policy.kind)" in quiet && "!buildChanged" in quiet && "safeListOn" in quiet)
        val free = broker.substring(broker.indexOf("val freeEdit ="), at)
        assertTrue("a free edit is EDIT_IN_PROJECT and the app's own yes: $free",
            free.startsWith("val freeEdit = policy.kind == ActionKind.EDIT_IN_PROJECT && runCatching { editsFree(parsed.slug) }.getOrDefault(false)"))
        val deny = broker.indexOf("policy.verdict == PolicyVerdict.DENY")
        assertTrue("the hard-deny check comes before every allow writer", deny in 1 until broker.indexOf("AllowReplyWriter.allow(dir, id, AllowSource.ALWAYS_LIST"))
        assertTrue("default level Prudent", "private val levelFor: (String) -> ApprovalLevel = { ApprovalLevel.PRUDENT }" in broker)
    }

    @Test fun safeListIsWrittenOnlyByTheBrokerBehindTheStrictModeSwitch() {
        val writers = sources().filter { "AllowSource.SAFE_LIST" in it.readText() }.map { it.name }.toSet()
        assertEquals(setOf("ApprovalBroker.kt", "BrokerApprovalPort.kt"), writers)
        val broker = File(main, "java/com/jarves/mh/hooks/ApprovalBroker.kt").readText()
        val at = broker.indexOf("AllowReplyWriter.allow(dir, id, AllowSource.SAFE_LIST")
        assertTrue("the broker's one SAFE_LIST writer", at > 0 && broker.indexOf("AllowReplyWriter.allow(dir, id, AllowSource.SAFE_LIST", at + 1) < 0)
        val guard = broker.lastIndexOf("if (", at)
        val cond = broker.substring(guard, at)
        assertTrue("the safe list needs the switch: $cond", "safeListOn" in cond && "SafeAutoAllow.verdict(" in cond && "!parsed.alwaysRefused" in cond)
        assertTrue("default off", "private val safeListOn: () -> Boolean = { false }" in broker)
    }

    @Test fun everyAllowEmitterInTheAppIsKnown() {
        val found = sources().filter { f -> val t = f.readText(); emitters.any { it.containsMatchIn(t) } }
            .map { it.relativeTo(main).path }
        val unknown = found.filterNot { it in KNOWN }
        assertTrue("new allow emitter(s) — a 4th writer breaks ADR 0007 §1: $unknown", unknown.isEmpty())
        assertTrue("sanity: the scan sees the protocol", "java/com/jarves/mh/hooks/ApprovalProtocol.kt" in found)
        assertTrue("sanity: the scan sees the native gate", "java/com/jarves/mh/outlaw/tool/ToolGate.kt" in found)
    }

    @Test fun nativeAllowShapesAreEmitters() {
        val shapes = listOf(
            "return ApprovalVerdict.Allowed(AllowSource.CARD_TAP)",
            "Allowed(source = AllowSource.ALWAYS_LIST)",
            "GateResult.Cleared(asked = true, source = null)",
        )
        shapes.forEach { s -> assertTrue(s, emitters.any { it.containsMatchIn(s) }) }
        assertFalse("a declaration is not an emitter", emitters.any { it.containsMatchIn("data class Allowed(val source: AllowSource)") })
    }

    @Test fun assetsAndPluginShimsCarryNoAllow() {
        val assets = File(main, "assets")
        val bad = assets.walkTopDown().filter { it.isFile }.filter { f ->
            val t = runCatching { f.readText() }.getOrDefault("")
            emitters.any { it.containsMatchIn(t) } || Regex(""""(overwrite|permissionOverrides)"\s*:""").containsMatchIn(t)
        }.map { it.relativeTo(main).path }.toList()
        assertTrue("assets must never allow (outlaw-ask, outlaw-hook, plugins): $bad", bad.isEmpty())
    }

    @Test fun allowJsonIsCalledOnlyByAllowReplyWriter() {
        val callers = sources().filter { "allowJson(" in it.readText() }.map { it.name }.toSet()
        assertEquals(setOf("ApprovalProtocol.kt", "AllowReplyWriter.kt"), callers)
    }

    @Test fun allowReplyWriterIsReachedOnlyFromTheThreeWriters() {
        val callers = sources().filter { "AllowReplyWriter.allow(" in it.readText() }.map { it.name }.toSet()
        // ApprovalBroker: card tap (answer, CARD_TAP) + « Toujours autoriser » list (ALWAYS_LIST);
        // ApprovalNotices: ApprovalAnswers.allowAfterUnlock (UNLOCKED_NOTIFICATION, called by ApproveUnlockActivity only).
        assertEquals(setOf("ApprovalBroker.kt", "ApprovalNotices.kt"), callers)
        val unlockCallers = sources().filter { "allowAfterUnlock(" in it.readText() }.map { it.name }.toSet()
        assertEquals(setOf("ApprovalNotices.kt", "ApproveUnlockActivity.kt"), unlockCallers)
        // beta-3 merge (v22-bl + v22-gd): only ApprovalNotices WRITES the unlocked-notification source; the Outlaw loop and
        // the Godot guardian only READ it (`== AllowSource.UNLOCKED_NOTIFICATION`) to refuse what a notification can't show.
        val token = "AllowSource.UNLOCKED_NOTIFICATION"
        fun readsOnly(line: String) = Regex("""==\s*(com\.jarves\.mh\.hooks\.)?AllowSource\.UNLOCKED_NOTIFICATION""").containsMatchIn(line)
        val sourceCallers = sources().filter { f -> f.readLines().any { token in it && !readsOnly(it) } }.map { it.name }.toSet()
        assertEquals(setOf("ApprovalNotices.kt"), sourceCallers)
        val sourceReaders = sources().filter { f -> f.readLines().any { token in it && readsOnly(it) } }.map { it.name }.toSet()
        assertEquals(setOf("OutlawAgentLoop.kt", "Guardian.kt"), sourceReaders)
    }

    @Test fun broadcastReceiverHasNoAllowPath() {
        val receiver = File(main, "java/com/jarves/mh/hooks/ApprovalNotifications.kt").readText()
        assertFalse("no allow extra exists any more", "EXTRA_ALLOW" in receiver)
        assertFalse(ApprovalActionReceiver.mayApply(allow = true, keyguardLocked = false))
    }

    private fun dir(): File = File(tmp, "approvals").apply { File(this, "requests").mkdirs() }

    private fun request(dir: File, id: String, ageMs: Long = 0): File =
        File(dir, "requests/$id.json").apply {
            writeText("""{"toolCall":{"name":"run_command","args":{"CommandLine":"npm test"}}}""")
            setLastModified(System.currentTimeMillis() - ageMs)
        }

    private fun reply(dir: File, id: String): JSONObject? = File(dir, "replies/$id.json").takeIf { it.exists() }?.let { JSONObject(it.readText()) }

    @Test fun timeoutNeverAllows() {
        val d = dir()
        request(d, "p__old", ageMs = (ApprovalProtocol.WAIT_SECONDS + 1) * 1000L)
        for (s in AllowSource.entries) assertFalse(AllowReplyWriter.allow(d, "p__old", s))
        assertEquals(null, reply(d, "p__old"))
    }

    @Test fun stopAndOrphanDrainOnlyDeny() {
        val d = dir()
        request(d, "p__a")
        val broker = ApprovalBroker(d)
        broker.pollOnce()
        broker.denyAll("p", "run stopped")
        assertEquals("deny", reply(d, "p__a")?.getString("decision"))
        val d2 = File(tmp, "b").apply { File(this, "requests").mkdirs() }
        request(d2, "p__b", ageMs = 5_000)
        ApprovalBroker.drainOrphans(d2, System.currentTimeMillis())
        assertEquals("deny", reply(d2, "p__b")?.getString("decision"))
    }

    @Test fun firstAnswerWinsAndALateAllowCannotFlipADeny() {
        val d = dir()
        request(d, "p__c")
        val broker = ApprovalBroker(d)
        broker.pollOnce()
        assertTrue(broker.answer("p__c", allow = false, reason = "no"))
        assertFalse(broker.answer("p__c", allow = true))
        assertFalse(AllowReplyWriter.allow(d, "p__c", AllowSource.UNLOCKED_NOTIFICATION))
        assertEquals("deny", reply(d, "p__c")?.getString("decision"))
    }

    @Test fun unsafeIdsAreRefused() {
        val d = dir()
        for (id in listOf("../x__y", "a__b/../../c", ".hidden__x", "nosep", "a__b\u0000", "")) {
            assertFalse(id, AllowReplyWriter.allow(d, id, AllowSource.CARD_TAP))
            assertFalse(id, ApprovalBroker.writeReplyFile(d, id, ApprovalProtocol.denyJson()))
        }
    }

    @Test fun defaultProjectModeIsOneValueAndAsks() {
        assertEquals(ProjectApprovalMode.DEMANDER, ApprovalDefaults.NEW_PROJECT_MODE)
        assertTrue(ApprovalDefaults.NEW_PROJECT_MODE.approvalHook)
        assertEquals(ApprovalDefaults.NEW_PROJECT_MODE, ProjectApprovalMode.of(null, null))
        assertEquals(ProjectApprovalMode.AUTO, ProjectApprovalMode.of(com.jarves.mh.harness.AgyMode.AUTO, false))
        assertEquals(ProjectApprovalMode.DEMANDER, ProjectApprovalMode.of(com.jarves.mh.harness.AgyMode.AUTO, true))
        assertTrue(ProjectApprovalMode.PLAN.approvalHook)
        assertFalse(ProjectApprovalMode.AUTO.approvalHook)
    }

    // ── L6 (0.6): the ACP engines (Cursor, Copilot) ──

    @Test fun acpAllowKindsAreNamedOnlyByTheGateAndAllowAlwaysNowhere() {
        val namesAllowOnce = sources().filter { "\"allow_once\"" in it.readText() }.map { it.name }.toSet()
        assertEquals(setOf("AcpPermissionGate.kt"), namesAllowOnce)
        val namesAllowAlways = sources().filter { "\"allow_always\"" in it.readText() }.map { it.name }.toSet()
        assertEquals("no ACP client ever selects allow_always", emptySet<String>(), namesAllowAlways)
        val selected = sources().filter { Regex("""put\(\s*"outcome"\s*,\s*"selected"""").containsMatchIn(it.readText()) }.map { it.name }.toSet()
        assertEquals(setOf("AcpClient.kt"), selected)
    }

    @Test fun acpGateDecisionsGoOnlyThroughTheAcpClient() {
        val users = sources().filter { "AcpPermissionGate(" in it.readText() }.map { it.name }.toSet()
        assertEquals("the gate is built only by the ACP bridge", setOf("AcpPermissionGate.kt", "AcpRuntimeBridge.kt"), users)
    }

    private fun acpRequest(kind: String) = com.jarves.mh.runtime.acp.AcpPermissionRequest(
        "s", "t", "title", kind, JSONObject().put("command", "rm -rf /"), emptyList(), emptyList(),
        listOf(
            com.jarves.mh.runtime.acp.AcpPermissionOption("a1", "Allow", "allow_once"),
            com.jarves.mh.runtime.acp.AcpPermissionOption("a2", "Always", "allow_always"),
            com.jarves.mh.runtime.acp.AcpPermissionOption("r1", "Reject", "reject_once"),
        ),
    )

    @Test fun acpTimeoutStopAndDenyNeverAllowInDemanderOrPlan() {
        val d = dir()
        for (mode in listOf(ProjectApprovalMode.DEMANDER, ProjectApprovalMode.PLAN)) {
            for (kind in listOf("execute", "edit", "delete", "move", "fetch", "other")) {
                val gate = com.jarves.mh.runtime.acp.AcpPermissionGate(d, "p", "cursor", { mode }, waitMs = 50L, pollMs = 5L)
                val outcome = kotlinx.coroutines.runBlocking { gate.decide(acpRequest(kind)) }
                assertEquals("$mode/$kind", com.jarves.mh.runtime.acp.AcpPermissionOutcome.Selected("r1"), outcome)
            }
        }
        // Stop: the decision is cancelled while it waits for the person → the request is answered deny and withdrawn.
        val gate = com.jarves.mh.runtime.acp.AcpPermissionGate(d, "p", "cursor", { ProjectApprovalMode.DEMANDER }, waitMs = 60_000L, pollMs = 5L)
        kotlinx.coroutines.runBlocking {
            val job = launch(kotlinx.coroutines.Dispatchers.IO) { gate.decide(acpRequest("execute")) }
            while (File(d, "requests").listFiles().orEmpty().none { it.name.endsWith(".json") }) kotlinx.coroutines.delay(5)
            job.cancel()
            job.join()
        }
        assertTrue(File(d, "requests").listFiles().orEmpty().none { it.name.endsWith(".json") })
        assertFalse(gate.wasAllowed("t"))
    }

    @Test fun acpEnginesStartInDemander() {
        for (kind in listOf(com.jarves.mh.model.AgentKind.CURSOR, com.jarves.mh.model.AgentKind.COPILOT, com.jarves.mh.model.AgentKind.HERMES_AGENT, com.jarves.mh.model.AgentKind.OPENCLAW)) {
            assertEquals(ModeMigration.Engine.CLAUDE, EffectiveMode.engineOf(kind))
            assertEquals(ProjectApprovalMode.DEMANDER, EffectiveMode.claudeRunMode(null, null))
            assertEquals(ProjectApprovalMode.DEMANDER, EffectiveMode.claudeRunMode(null, com.jarves.mh.harness.AgyMode.AUTO))
        }
    }

    // ---- H3: the native broker port (REVIEW RV-API MUST 6, NATIVE_HARNESS §5) ----

    private fun nativeAsk(callId: String, canAlways: Boolean = true) = com.jarves.mh.outlaw.tool.ApprovalAsk(
        runId = "run1",
        projectSlug = "demo",
        call = com.jarves.mh.outlaw.core.ToolCall(callId, "shell", """{"command":"npm test"}"""),
        preview = com.jarves.mh.outlaw.tool.ApprovalPreview(com.jarves.mh.tools.ApprovalKind.COMMAND, "test", "npm test", canAlwaysAllow = canAlways),
    )

    private fun pendingId(d: File): String? = File(d, "requests").listFiles { f -> f.name.endsWith(".json") }?.firstOrNull()?.name?.removeSuffix(".json")

    private suspend fun awaitRequest(d: File): String {
        repeat(200) { pendingId(d)?.let { return it }; kotlinx.coroutines.delay(10) }
        error("no request written")
    }

    @Test fun nativeTimeoutStopAndErrorNeverAllow() = kotlinx.coroutines.runBlocking {
        val d = dir()
        val port = com.jarves.mh.outlaw.tool.BrokerApprovalPort(d, pollMs = 10)
        val gate = { ms: Long -> com.jarves.mh.outlaw.tool.ToolGate(port, timeoutMs = ms) }
        val demander = ProjectApprovalMode.DEMANDER
        val exec = com.jarves.mh.outlaw.core.ToolAccess.EXEC

        // 1. A person's tap through AllowReplyWriter is the ONLY way to Allowed.
        val tapped = async { gate(5_000).clear(demander, exec, { nativeAsk("c1") }) }
        val id1 = awaitRequest(d)
        assertTrue(AllowReplyWriter.allow(d, id1, AllowSource.CARD_TAP))
        assertEquals(com.jarves.mh.outlaw.tool.GateResult.Cleared(asked = true, source = AllowSource.CARD_TAP), tapped.await())

        // 2. Timeout: refused, the request is gone and a late tap cannot allow (nor flip the deny written on the way out).
        val late = async { gate(150).clear(demander, exec, { nativeAsk("c2") }) }
        val id2 = awaitRequest(d)
        val r2 = late.await()
        assertTrue(r2 is com.jarves.mh.outlaw.tool.GateResult.Blocked && r2.reason == com.jarves.mh.outlaw.tool.RefusalReason.TIMEOUT)
        assertFalse("late answer after timeout", AllowReplyWriter.allow(d, id2, AllowSource.CARD_TAP))
        assertEquals(null, pendingId(d))

        // 3. Stop (run cancelled): refused/propagated, request removed, no late allow.
        val stopped = launch { gate(5_000).clear(demander, exec, { nativeAsk("c3") }) }
        val id3 = awaitRequest(d)
        stopped.cancelAndJoin()
        assertFalse("late answer after stop", AllowReplyWriter.allow(d, id3, AllowSource.UNLOCKED_NOTIFICATION))
        assertEquals(null, pendingId(d))

        // 4. Deny, unreadable reply, forged allow from an unknown writer, vanished request: all refused.
        suspend fun answeredWith(json: String?, callId: String): com.jarves.mh.outlaw.tool.GateResult {
            val res = async { gate(5_000).clear(demander, exec, { nativeAsk(callId) }) }
            val id = awaitRequest(d)
            if (json == null) File(d, "requests/$id.json").delete() else ApprovalBroker.writeReplyFile(d, id, json)
            return res.await()
        }
        assertTrue(answeredWith(ApprovalProtocol.denyJson("no"), "c4") is com.jarves.mh.outlaw.tool.GateResult.Blocked)
        assertTrue(answeredWith("not json", "c5") is com.jarves.mh.outlaw.tool.GateResult.Blocked)
        assertTrue(answeredWith("""{"decision":"allow","reason":"auto"}""", "c6") is com.jarves.mh.outlaw.tool.GateResult.Blocked)
        assertTrue(answeredWith(null, "c7") is com.jarves.mh.outlaw.tool.GateResult.Blocked)
        // 4b. RV-H3 MUST 1: a forged allow with a KNOWN reason, written straight into the guest-writable dir (as any PRoot
        // process could), is refused for every source — only AllowReplyWriter's in-process record confirms an allow.
        AllowSource.entries.forEachIndexed { i, src ->
            val forged = answeredWith(ApprovalProtocol.allowJson(src.reason), "f$i")
            assertTrue("forged ${src.name} reply must be refused", forged is com.jarves.mh.outlaw.tool.GateResult.Blocked)
        }

        // 5. « Toujours » never covers a call whose card may not offer it (DESTRUCTIVE / compound).
        val always = async { gate(5_000).clear(demander, com.jarves.mh.outlaw.core.ToolAccess.DESTRUCTIVE, { nativeAsk("c8", canAlways = false) }) }
        val id8 = awaitRequest(d)
        assertTrue(AllowReplyWriter.allow(d, id8, AllowSource.ALWAYS_LIST))
        assertTrue(always.await() is com.jarves.mh.outlaw.tool.GateResult.Blocked)

        // 6. Broker crash (the port cannot even write its request): refused with ERROR.
        val broken = com.jarves.mh.outlaw.tool.BrokerApprovalPort(File(d, "requests/x.json/not-a-dir"), pollMs = 10)
        File(d, "requests").mkdirs(); File(d, "requests/x.json").writeText("file, not dir")
        val r6 = com.jarves.mh.outlaw.tool.ToolGate(broken, timeoutMs = 2_000).clear(demander, exec, { nativeAsk("c9") })
        assertTrue(r6 is com.jarves.mh.outlaw.tool.GateResult.Blocked && r6.reason == com.jarves.mh.outlaw.tool.RefusalReason.ERROR)
    }

    // ---- H3c: RV-H3b MUST 1 — the per-call READ of str_replace_editor (view) never covers a write of the same tool ----
    @Test fun perCallReadNeverCoversAWriteOfTheSameTool() = kotlinx.coroutines.runBlocking {
        val d = dir()
        val proj = File(tmp, "proj").apply { mkdirs() }
        File(proj, "a.txt").writeText("one\n")
        val ctx = com.jarves.mh.outlaw.tool.ToolContext("run1", "p1", "proj", proj, "/workspace/proj")
        val editor: com.jarves.mh.outlaw.tool.Tool = com.jarves.mh.outlaw.tool.RuleGuardedTool(
            com.jarves.mh.outlaw.tool.fs.StrReplaceEditorTool(),
        ) { com.jarves.mh.outlaw.tool.PermissionRules.EMPTY }
        val gate = com.jarves.mh.outlaw.tool.ToolGate(com.jarves.mh.outlaw.tool.BrokerApprovalPort(d, pollMs = 10), timeoutMs = 5_000)
        fun call(id: String, json: String) = com.jarves.mh.outlaw.core.ToolCall(id, "str_replace_editor", json)
        suspend fun clear(mode: ProjectApprovalMode, c: com.jarves.mh.outlaw.core.ToolCall) =
            gate.clearCall(mode, editor, c, { com.jarves.mh.outlaw.tool.ApprovalAsk("run1", "proj", c, editor.preview(c, ctx)) })

        // view: no card in « Demander », allowed in Plan, nothing written to the broker.
        val view = call("v1", """{"command":"view","path":"a.txt"}""")
        assertEquals(com.jarves.mh.outlaw.tool.GateResult.Cleared(asked = false, source = null), clear(ProjectApprovalMode.DEMANDER, view))
        assertEquals(com.jarves.mh.outlaw.tool.GateResult.Cleared(asked = false, source = null), clear(ProjectApprovalMode.PLAN, view))
        assertEquals(null, pendingId(d))

        // Every WRITE command of the same tool (and every near-miss spelling of view) goes through the broker in
        // « Demander »: a card is written, a deny refuses it, nothing runs. In Plan each is refused outright.
        for ((i, json) in listOf(
            """{"command":"create","path":"b.txt","file_text":"x"}""",
            """{"command":"str_replace","path":"a.txt","old_str":"one","new_str":"two"}""",
            """{"command":"insert","path":"a.txt","insert_line":0,"insert_text":"x"}""",
            """{"command":"VIEW","path":"a.txt"}""",
            """{"command":"view ","path":"a.txt"}""",
            """not json""",
        ).withIndex()) {
            val c = call("w$i", json)
            val res = async { clear(ProjectApprovalMode.DEMANDER, c) }
            val id = awaitRequest(d)
            ApprovalBroker.writeReplyFile(d, id, ApprovalProtocol.denyJson("no"))
            assertTrue(json, res.await() is com.jarves.mh.outlaw.tool.GateResult.Blocked)
            val plan = clear(ProjectApprovalMode.PLAN, c)
            assertTrue(json, plan is com.jarves.mh.outlaw.tool.GateResult.Blocked && plan.reason == com.jarves.mh.outlaw.tool.RefusalReason.PLAN_MODE)
        }
        assertEquals("one\n", File(proj, "a.txt").readText())
        assertFalse(File(proj, "b.txt").exists())
    }

    /**
     * OUTLAW 0.2.1 (« Auto » made visible, Antigravity's « Always proceed »): what Auto lets through without a card is the
     * safe kinds only; every risky class named in the 0.2.1 brief still asks, and a payment asks in every level.
     */
    @Test fun autoStillAsksForEveryRiskyClassAndPaymentsAlwaysAsk() {
        val risky = listOf(
            ActionKind.NETWORK, // a new host
            ActionKind.DELETE_OUTSIDE, ActionKind.DELETE_RECURSIVE,
            ActionKind.VAULT_READ, ActionKind.SECRET_FILE_EDIT, // secrets
            ActionKind.PAYMENT, ActionKind.SEND, ActionKind.UPLOAD,
            ActionKind.PHONE_DATA,
            ActionKind.WRITE_OUTSIDE_PROJECT, ActionKind.READ_PRIVATE, // outside paths
            ActionKind.GIT_PUSH, ActionKind.GIT_DESTRUCTIVE,
            ActionKind.OTHER,
        )
        risky.forEach { k -> assertEquals("$k in Auto", PolicyVerdict.ASK, ApprovalPolicy.verdict(ApprovalLevel.AUTO, k)) }
        ApprovalLevel.entries.forEach { lv -> assertEquals("payment in $lv", PolicyVerdict.ASK, ApprovalPolicy.verdict(lv, ActionKind.PAYMENT)) }
        ActionKind.entries.filter { it.risk == ActionRisk.FORBIDDEN }.forEach { k ->
            ApprovalLevel.entries.forEach { lv -> assertEquals(PolicyVerdict.DENY, ApprovalPolicy.verdict(lv, k)) }
        }
    }
}
