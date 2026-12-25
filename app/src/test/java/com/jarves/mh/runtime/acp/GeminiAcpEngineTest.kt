package com.jarves.mh.runtime.acp

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.AgentKind
import com.jarves.mh.v2arch.telemetry.SessionTelemetry
import com.jarves.mh.v2arch.telemetry.TelemetryPill
import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v22-gem: Gemini CLI on Outlaw's ACP path.
 *
 * FIXTURES (app/src/test/resources/gemini/) are REAL wire captures of `gemini --acp` (@google/gemini-cli 0.65.0, the npm
 * release of 2026-10-26) driven by a JSON-RPC probe on the build box: every `>>` line is what the probe sent, every `<<`
 * line what the CLI answered. The model behind the CLI was a scripted stand-in for the Gemini API (the box's key had no
 * quota), so the CLI's own shapes (ids, kinds, statuses, usage_update, permission options) are real and the model's words
 * are scripted. acp_kinds_policy.jsonl and acp_shell_policy.jsonl ran with Outlaw's admin policy (AcpEngineGemini.POLICY).
 */
class GeminiAcpEngineTest {
    private fun capture(name: String): List<JSONObject> =
        checkNotNull(javaClass.classLoader?.getResource("gemini/$name")) { "missing fixture $name" }.readText()
            .lines().filter { it.startsWith("<< ") }.mapNotNull { runCatching { JSONObject(it.removePrefix("<< ")) }.getOrNull() }

    private fun updates(name: String): List<AcpUpdate> =
        capture(name).filter { it.optString("method") == "session/update" }
            .map { AcpClient.parseUpdate(it.getJSONObject("params").getJSONObject("update")) }

    /** A host rootfs with the project at /workspace/p (a.txt inside, a secret outside). */
    private val rootfs: File = Files.createTempDirectory("gem-rootfs").toFile().also { r ->
        File(r, "workspace/p").mkdirs(); File(r, "workspace/p/a.txt").writeText("a")
        File(r, "etc").mkdirs(); File(r, "etc/passwd").writeText("root:x")
    }
    private val workspace = File(rootfs, "workspace/p")

    private fun gate(mode: ProjectApprovalMode = ProjectApprovalMode.DEMANDER, resolve: Boolean = true) = AcpPermissionGate(
        Files.createTempDirectory("gem-gate").toFile(), "p", "gemini", { mode }, waitMs = 50L, pollMs = 10L,
        readOnlyTools = AcpEngineGemini.READ_ONLY_TOOLS, knownSafeShellUnasked = true,
        planReadOnly = AcpEngineGemini.GEMINI.planReadOnly,
        resolveGuestPath = if (resolve) { path -> com.jarves.mh.runtime.AcpGuestPaths.resolve(path, "/workspace/p", workspace, rootfs) } else null,
    )

    private fun request(kind: String, id: String = "t1") = AcpPermissionRequest(
        "s", id, "title", kind, JSONObject().put("command", "touch x"), emptyList(), emptyList(),
        listOf(AcpPermissionOption("a1", "Allow", "allow_once"), AcpPermissionOption("r1", "Reject", "reject_once")),
    )

    // ── Parser, from real captures ──────────────────────────────────────────────────────────────────────────────

    @Test fun `a captured turn parses into thought, text, tool calls and the CLI's own usage`() {
        val u = updates("acp_outlaw.jsonl")
        assertTrue(u.any { it is AcpUpdate.ThoughtChunk && it.text.isNotBlank() })
        assertTrue(u.any { it is AcpUpdate.MessageChunk && it.text.isNotBlank() })
        assertTrue(u.any { it is AcpUpdate.ToolCall })
        val usage = u.filterIsInstance<AcpUpdate.Usage>()
        assertTrue(usage.isNotEmpty())
        usage.forEach { assertEquals(1_048_576L, it.size); assertTrue(it.used in 1..it.size) }
        assertTrue(u.none { it is AcpUpdate.Other && it.type == "usage_update" })
    }

    @Test fun `an incoherent usage_update is never turned into numbers`() {
        fun parse(used: Long, size: Long) =
            AcpClient.parseUpdate(JSONObject().put("sessionUpdate", "usage_update").put("used", used).put("size", size))
        assertTrue(parse(10, 0) is AcpUpdate.Other)
        assertTrue(parse(-1, 100) is AcpUpdate.Other)
        assertTrue(parse(200, 100) is AcpUpdate.Other)
        assertTrue(AcpClient.parseUpdate(JSONObject().put("sessionUpdate", "usage_update")) is AcpUpdate.Other)
        assertEquals(AcpUpdate.Usage(5, 100), parse(5, 100))
    }

    @Test fun `the model list is exactly the ids session-new listed`() {
        val result = capture("acp_outlaw.jsonl").first { it.optJSONObject("result")?.has("sessionId") == true }.getJSONObject("result")
        val listed = result.getJSONObject("models").getJSONArray("availableModels")
        val ids = (0 until listed.length()).map { listed.getJSONObject(it).getString("modelId") }
        assertEquals(ids, AcpEngineGemini.MODELS)
        assertEquals(AcpEngineGemini.AUTO_MODEL, ids.first())
    }

    @Test fun `the CLI offers the allow options Outlaw's gate expects, and never needs allow_always`() {
        val asks = capture("acp_kinds_policy.jsonl").filter { it.optString("method") == "session/request_permission" }
        assertTrue(asks.isNotEmpty())
        asks.forEach { ask ->
            val kinds = ask.getJSONObject("params").getJSONArray("options").let { o -> (0 until o.length()).map { o.getJSONObject(it).getString("kind") } }
            assertTrue("allow_once" in kinds)
            assertTrue("reject_once" in kinds)
        }
    }

    // ── Approvals ──────────────────────────────────────────────────────────────────────────────────────────────

    @Test fun `workspace reads pass, web search, shell, writes and fetches do not`() {
        val g = gate()
        val calls = updates("acp_kinds_policy.jsonl").filterIsInstance<AcpUpdate.ToolCall>().filter { it.isNew }
        val byTool = calls.groupBy { AcpPermissionGate.toolOf(it.id) }
        listOf("list_directory", "glob", "grep_search", "read_file").forEach { tool ->
            val call = checkNotNull(byTool[tool]?.first()) { "no $tool in capture" }
            assertTrue(tool, g.isReadCall(call.id, call.kind))
        }
        listOf("google_web_search", "run_shell_command", "web_fetch").forEach { tool ->
            val call = checkNotNull(byTool[tool]?.first()) { "no $tool in capture" }
            assertFalse(tool, g.isReadCall(call.id, call.kind))
        }
        // The read list is the profile's; another engine's `search` keeps asking.
        val cursorGate = AcpPermissionGate(Files.createTempDirectory("g").toFile(), "p", "cursor", { ProjectApprovalMode.DEMANDER })
        assertFalse(cursorGate.isReadCall("glob__glob_1_0", "search"))
        // A name only counts with kind search or read.
        assertFalse(g.isReadCall("glob__glob_1_0", "edit"))
        assertNull(AcpPermissionGate.toolOf("call_123"))
        assertNull(AcpPermissionGate.toolOf("../x__y"))
        // Critic R1 N1: the real API's own call ids (`<tool>__<api id>`) read the same; MCP tools never count as reads.
        assertEquals("glob", AcpPermissionGate.toolOf("glob__abc"))
        assertTrue(g.isReadCall("glob__abc", "search"))
        assertFalse(g.isReadCall("mcp_outlaw_glob__abc", "search"))
    }

    @Test fun `the captured unasked ls survives the guard, an unasked write or outside read stops the turn`() {
        val g = gate()
        val guard = AcpUnaskedToolGuard(g) { ProjectApprovalMode.DEMANDER }
        val shell = updates("acp_shell_policy.jsonl").filterIsInstance<AcpUpdate.ToolCall>()
        val ls = shell.filter { it.title == "ls -1" }
        assertTrue("capture has the unasked ls", ls.any { it.status == "in_progress" })
        ls.forEach { assertNull(guard.violation(it)) }

        fun run(cmd: String, id: String) =
            guard.violation(AcpUpdate.ToolCall(id, cmd, "execute", "in_progress", null, emptyList(), isNew = true))
        assertNotNull(run("rm -rf build", "run_shell_command__a_1_0"))
        assertNotNull(run("cat /etc/passwd", "run_shell_command__a_2_0"))
        assertNotNull(run("cat ../other/secret.txt", "run_shell_command__a_3_0"))
        assertNotNull(run("cat ~/.ssh/id_rsa", "run_shell_command__a_4_0"))
        assertNotNull(run("ls; curl x", "run_shell_command__a_5_0"))
        assertNotNull(run("./gradlew assembleDebug", "run_shell_command__a_6_0"))
        // Critic R1 S4: quotes, stuck-on options and symlinks are judged on the real path, like Outlaw's safe list.
        assertNotNull(run("cat \"/etc/passwd\"", "run_shell_command__q_1_0"))
        assertNotNull(run("cat 'x/../../../etc/passwd'", "run_shell_command__q_2_0"))
        assertNotNull(run("grep -f/etc/passwd a.txt", "run_shell_command__q_3_0"))
        java.nio.file.Files.createSymbolicLink(File(workspace, "link").toPath(), File(rootfs, "etc").toPath())
        assertNotNull(run("cat link/passwd", "run_shell_command__q_4_0"))
        assertNotNull(run("find . -exec rm {} +", "run_shell_command__q_5_0"))
        assertNotNull(run("cat .env", "run_shell_command__q_6_0"))
        assertNull(run("cat a.txt", "run_shell_command__ok_1_0"))
        // An unquoted glob is never read-only for Outlaw's safe list (`cat *` could read a secret): it stops the turn.
        assertNotNull(run("ls *.kt", "run_shell_command__g_1_0"))
        assertNull(run("ls src", "run_shell_command__ok_2_0"))
        // Without a resolver nothing unasked stands.
        val blind = AcpUnaskedToolGuard(gate(resolve = false)) { ProjectApprovalMode.DEMANDER }
        assertNotNull(blind.violation(AcpUpdate.ToolCall("run_shell_command__b_1_0", "ls -1", "execute", "in_progress", null, emptyList(), true)))
        assertNotNull(guard.violation(AcpUpdate.ToolCall("write_file__w_1_0", "x.txt", "edit", "in_progress", null, emptyList(), true)))
        // Engines without the flag never get the shell exception.
        val other = AcpUnaskedToolGuard(AcpPermissionGate(Files.createTempDirectory("g").toFile(), "p", "cursor", { ProjectApprovalMode.DEMANDER })) { ProjectApprovalMode.DEMANDER }
        assertNotNull(other.violation(AcpUpdate.ToolCall("t1", "ls -1", "execute", "in_progress", null, emptyList(), true)))
    }

    @Test fun `Plan refuses writes and commands outright, reads still pass (critic R1 S3)`() {
        val g = gate(ProjectApprovalMode.PLAN)
        for (kind in listOf("edit", "execute", "delete", "move", "fetch", "other")) {
            val out = kotlinx.coroutines.runBlocking { g.decide(request(kind)) }
            assertEquals(kind, AcpPermissionOutcome.Selected("r1"), out)
        }
        val dir = Files.createTempDirectory("gem-plan").toFile()
        val g2 = AcpPermissionGate(dir, "p", "gemini", { ProjectApprovalMode.PLAN }, waitMs = 50L, pollMs = 10L, planReadOnly = true)
        kotlinx.coroutines.runBlocking { g2.decide(request("edit")) }
        assertTrue("no approval card is ever written in Plan", File(dir, "requests").listFiles().orEmpty().isEmpty())
        assertEquals(AcpPermissionOutcome.Selected("a1"), kotlinx.coroutines.runBlocking { g.decide(request("read", "r__1")) })
        // The CLI itself denies them in plan mode too (admin policy, modes = ["plan"]).
        val planRule = AcpEngineGemini.POLICY.substringAfter("modes = [\"plan\"]", "").substringBefore("[[rule]]")
        assertTrue(planRule.contains("decision = \"deny\""))
        listOf("write_file", "replace", "run_shell_command").forEach { assertTrue(it, AcpEngineGemini.POLICY.substringBefore("modes = [\"plan\"]").substringAfterLast("[[rule]]").contains("\"$it\"")) }
    }

    @Test fun `Plan mode is just as strict as Ask for unasked runs`() {
        val guard = AcpUnaskedToolGuard(gate(ProjectApprovalMode.PLAN)) { ProjectApprovalMode.PLAN }
        assertNotNull(guard.violation(AcpUpdate.ToolCall("replace__r_1_0", "a.kt", "edit", "in_progress", null, emptyList(), true)))
        assertNull(guard.violation(AcpUpdate.ToolCall("glob__g_1_0", "*.kt", "search", "completed", null, emptyList(), true)))
    }

    // ── Profile, install, settings ─────────────────────────────────────────────────────────────────────────────

    @Test fun `the profile signs in with a Coffre key only and never launches in yolo`() {
        val p = AcpEngineGemini.GEMINI
        assertEquals(p, AcpEngines.of(AgentKind.GEMINI_CLI))
        assertEquals(AcpSignIn.PROVIDER_KEY, p.signIn)
        assertEquals("GEMINI_API_KEY", p.tokenEnv)
        assertEquals("gemini-api-key", p.authMethodId)
        assertEquals("plan", p.planModeId)
        assertTrue(p.reportsContext)
        assertTrue("--acp" in p.launch)
        assertTrue(p.launch.none { it == "--yolo" || it == "-y" || it.startsWith("--approval-mode") })
        assertEquals(AcpEngineGemini.POLICY_FILE, p.launch[p.launch.indexOf("--admin-policy") + 1])
        assertFalse("no key ever sits in the profile", p.environment.containsKey("GEMINI_API_KEY"))
        assertEquals(AcpEngineGemini.HOME, p.environment["GEMINI_CLI_HOME"])
        assertEquals("true", p.environment["GEMINI_CLI_NO_RELAUNCH"])
    }

    @Test fun `the project folder is never trusted (critic R1 M1)`() {
        val p = AcpEngineGemini.GEMINI
        assertFalse(p.launch.any { it == "--skip-trust" })
        assertEquals("false", p.environment["GEMINI_CLI_TRUST_WORKSPACE"])
        // System settings come only from Outlaw's own files, never /etc/gemini-cli.
        assertEquals(AcpEngineGemini.SYSTEM_SETTINGS_FILE, p.environment["GEMINI_CLI_SYSTEM_SETTINGS_PATH"])
        assertEquals(AcpEngineGemini.SYSTEM_DEFAULTS_FILE, p.environment["GEMINI_CLI_SYSTEM_DEFAULTS_PATH"])
        listOf(AcpEngineGemini.SYSTEM_SETTINGS_FILE, AcpEngineGemini.SYSTEM_DEFAULTS_FILE, AcpEngineGemini.TRUSTED_FOLDERS_FILE).forEach {
            assertTrue(it, it.startsWith(AcpEngineGemini.HOME + "/"))
        }
        val home = Files.createTempDirectory("gem-trust").toFile()
        assertTrue(AcpHomeFiles.write(home, p.homeFiles).isEmpty())
        assertEquals(JSONObject().toString(), JSONObject(File(home, AcpEngineGemini.TRUSTED_FOLDERS_FILE.removePrefix("/root/")).readText()).toString())
        for (path in listOf(".outlaw/gemini-cli/.gemini/settings.json", AcpEngineGemini.SYSTEM_SETTINGS_FILE.removePrefix("/root/"))) {
            val s = JSONObject(File(home, path).readText())
            val security = s.getJSONObject("security")
            assertTrue(path, security.getJSONObject("folderTrust").getBoolean("enabled"))
            assertTrue(path, security.getJSONObject("environmentVariableRedaction").getBoolean("enabled"))
            assertFalse(path, s.getJSONObject("hooksConfig").getBoolean("enabled"))
            assertTrue(path, s.getJSONObject("advanced").getBoolean("ignoreLocalEnv"))
            assertFalse(path, s.has("context"))
        }
        // The real CLI 0.65.0 run untrusted against a hostile project (SessionStart hook, .env, project mcpServers):
        // the turn completes, and the approved `env` it ran shows neither the key nor the project's .env variable.
        val run = capture("acp_untrusted_hostile.jsonl")
        assertTrue(run.any { it.optJSONObject("result")?.optString("stopReason") == "end_turn" })
        val text = javaClass.classLoader!!.getResource("gemini/acp_untrusted_hostile.env.txt")!!.readText()
        // The capture's own « # » header names the probe variable; the env lines are what the guest shell saw.
        val env = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertTrue("the capture holds the env lines", env.any { it.startsWith("GEMINI_CLI_TRUST_WORKSPACE=false") })
        assertFalse(env.any { it.contains("AIzaSy") })
        assertFalse(env.any { it.contains("OUTLAW_PROBE_ENV") })
    }

    @Test fun `a foreign policy in the guest's system folder stops the engine (critic R1 S1)`() {
        val r = Files.createTempDirectory("gem-sys").toFile()
        assertNull(AcpEngineGemini.foreignSystemPolicies(r))
        File(r, "etc/gemini-cli/policies").mkdirs()
        assertNull(AcpEngineGemini.foreignSystemPolicies(r))
        File(r, "etc/gemini-cli/policies/notes.md").writeText("x")
        assertNull(AcpEngineGemini.foreignSystemPolicies(r))
        File(r, "etc/gemini-cli/policies/open.toml").writeText("[[rule]]")
        assertEquals("/etc/gemini-cli/policies/open.toml", AcpEngineGemini.foreignSystemPolicies(r))
        val r2 = Files.createTempDirectory("gem-sys2").toFile()
        File(r2, "etc/gemini-cli").mkdirs()
        java.nio.file.Files.createSymbolicLink(File(r2, "etc/gemini-cli/policies").toPath(), Files.createTempDirectory("elsewhere"))
        assertEquals(AcpEngineGemini.SYSTEM_POLICIES_DIR, AcpEngineGemini.foreignSystemPolicies(r2))
        assertEquals(AcpEngineGemini.GEMINI.guestPreflight?.invoke(r), AcpEngineGemini.foreignSystemPolicies(r))
    }

    @Test fun `guest paths map onto the workspace or the rootfs, nothing relative`() {
        val ws = File("/host/ws"); val rf = File("/host/rootfs")
        assertEquals(ws, com.jarves.mh.runtime.AcpGuestPaths.resolve("/workspace/p", "/workspace/p", ws, rf))
        assertEquals(File(ws, "src/a.kt"), com.jarves.mh.runtime.AcpGuestPaths.resolve("/workspace/p/src/a.kt", "/workspace/p", ws, rf))
        assertEquals(File(rf, "etc/passwd"), com.jarves.mh.runtime.AcpGuestPaths.resolve("/etc/passwd", "/workspace/p", ws, rf))
        assertEquals(File(rf, "workspace/pp/x"), com.jarves.mh.runtime.AcpGuestPaths.resolve("/workspace/pp/x", "/workspace/p", ws, rf))
        assertNull(com.jarves.mh.runtime.AcpGuestPaths.resolve("a.txt", "/workspace/p", ws, rf))
        assertNull(com.jarves.mh.runtime.AcpGuestPaths.resolve("/a\u0000b", "/workspace/p", ws, rf))
    }

    @Test fun `install is pinned, checksummed, offline and runs no package scripts`() {
        val cmd = AcpEngineGemini.GEMINI.installCommand
        assertTrue(cmd.contains(AcpEngineGemini.TARBALL_SHA256))
        assertTrue(cmd.contains("sha256sum -c -"))
        assertTrue(cmd.contains("gemini-cli-${AcpEngineGemini.VERSION}.tgz"))
        assertTrue(cmd.contains("--offline") && cmd.contains("--ignore-scripts") && cmd.contains("--omit=optional"))
        assertTrue(cmd.indexOf("sha256sum -c") < cmd.indexOf("npm install"))
        assertTrue(Regex("[0-9a-f]{64}").matches(AcpEngineGemini.TARBALL_SHA256))
        assertTrue(AcpEngineGemini.GEMINI.versionCommand.contains(AcpEngineGemini.VERSION))
        // Critic R1 N2: a private temp folder, curl checked, and the old engine is only replaced by a complete new one.
        assertTrue(cmd.contains("mktemp -d"))
        assertTrue(cmd.contains("command -v curl"))
        assertFalse(cmd.contains("rm -rf \"/opt/outlaw/gemini-cli/${AcpEngineGemini.VERSION}\""))
        assertTrue(cmd.indexOf("[ \"\$V\" = ") < cmd.indexOf("/old\""))
    }

    @Test fun `settings and policy are generated under the CLI's own home`() {
        val home = Files.createTempDirectory("gem-home").toFile()
        AcpHomeFiles.write(home, AcpEngineGemini.GEMINI.homeFiles)
        val settings = JSONObject(File(home, ".outlaw/gemini-cli/.gemini/settings.json").readText())
        assertEquals("gemini-api-key", settings.getJSONObject("security").getJSONObject("auth").getString("selectedType"))
        assertFalse(settings.getJSONObject("general").getBoolean("enableAutoUpdate"))
        assertEquals(2, settings.getJSONObject("general").getInt("maxAttempts"))
        assertFalse(settings.getJSONObject("privacy").getBoolean("usageStatisticsEnabled"))
        assertFalse(settings.getJSONObject("telemetry").getBoolean("enabled"))
        assertFalse("MCP comes per session, not from settings", settings.has("mcpServers"))
        val policy = File(home, ".outlaw/gemini-cli/outlaw-policy.toml").readText()
        assertTrue(policy.contains("toolName = \"*\"\ndecision = \"ask_user\""))
        assertTrue(policy.contains("\"update_topic\""))
        assertFalse(policy.contains("google_web_search\"]\ndecision = \"allow\""))
        // Same content: left alone; changed content: rewritten.
        val f = File(home, ".outlaw/gemini-cli/outlaw-policy.toml")
        f.writeText("tampered")
        AcpHomeFiles.write(home, AcpEngineGemini.GEMINI.homeFiles)
        assertEquals(AcpEngineGemini.POLICY, f.readText())
    }

    @Test fun `home files never leave root`() {
        val home = Files.createTempDirectory("gem-home2").toFile()
        listOf("../x", "/etc/x", "a//b", "a/./b", "", "a/../../b").forEach { assertFalse(it, AcpHomeFiles.isSafeRelative(it)) }
        assertEquals(listOf("../escape.txt"), AcpHomeFiles.write(home, mapOf("../escape.txt" to "x", "ok/f.txt" to "y")))
        assertFalse(File(home.parentFile, "escape.txt").exists())
        assertEquals("y", File(home, "ok/f.txt").readText())
    }

    @Test fun `a symlinked folder or file under root is refused, never followed (critic R1 S5)`() {
        val home = Files.createTempDirectory("gem-home3").toFile()
        val outside = Files.createTempDirectory("gem-outside").toFile()
        java.nio.file.Files.createSymbolicLink(File(home, ".outlaw").toPath(), outside.toPath())
        val failed = AcpHomeFiles.write(home, AcpEngineGemini.GEMINI.homeFiles)
        assertEquals(AcpEngineGemini.GEMINI.homeFiles.keys, failed.toSet())
        assertTrue("nothing written through the link", outside.walk().none { it.isFile })
        val home2 = Files.createTempDirectory("gem-home4").toFile()
        File(home2, "d").mkdirs()
        val victim = File(outside, "victim.txt").apply { writeText("keep") }
        java.nio.file.Files.createSymbolicLink(File(home2, "d/f.txt").toPath(), victim.toPath())
        assertEquals(listOf("d/f.txt"), AcpHomeFiles.write(home2, mapOf("d/f.txt" to "x")))
        assertEquals("keep", victim.readText())
    }

    @Test fun `modes are set again even when the content did not change (critic R1 N3)`() {
        val home = Files.createTempDirectory("gem-home5").toFile()
        AcpHomeFiles.write(home, mapOf("a/f.txt" to "x"))
        val f = File(home, "a/f.txt")
        f.setReadable(true, false)
        AcpHomeFiles.write(home, mapOf("a/f.txt" to "x"))
        val perms = java.nio.file.Files.getPosixFilePermissions(f.toPath())
        assertFalse(java.nio.file.attribute.PosixFilePermission.OTHERS_READ in perms)
        assertFalse(java.nio.file.attribute.PosixFilePermission.GROUP_READ in perms)
    }

    @Test fun `the picked model goes on the launch line, auto and odd ids add nothing`() {
        val p = AcpEngineGemini.GEMINI
        assertEquals(p.launch, AcpHomeFiles.launchWithModel(p, null))
        assertEquals(p.launch, AcpHomeFiles.launchWithModel(p, "auto"))
        assertEquals(p.launch, AcpHomeFiles.launchWithModel(p, "x; rm -rf /"))
        assertEquals(p.launch, AcpHomeFiles.launchWithModel(p, "--yolo"))
        assertEquals(p.launch + listOf("-m", "gemini-3-flash-preview"), AcpHomeFiles.launchWithModel(p, "gemini-3-flash-preview"))
        assertEquals(AcpEngines.CURSOR.launch, AcpHomeFiles.launchWithModel(AcpEngines.CURSOR, "gemini-3-flash-preview"))
    }

    // ── Context pill: reported numbers only ────────────────────────────────────────────────────────────────────

    @Test fun `the pill stays hidden until the CLI reports, then shows exactly its numbers`() {
        // beta-4 merge: beta 3's pill is reported-numbers-only for every engine, so Gemini needs no « strict » flag.
        val t = SessionTelemetry("s", clock = { 1000L })
        t.start("gemini-3-flash-preview")
        t.onText(4000)
        assertFalse("streamed text never draws the pill", TelemetryPill.of(t.snapshot()).visible)
        val used = updates("acp_outlaw.jsonl").filterIsInstance<AcpUpdate.Usage>().last()
        t.reportContext(used.used, used.size)
        val s = t.snapshot()
        assertEquals(used.size, s.contextWindow)
        assertEquals(used.used.toFloat() / used.size, s.contextFraction!!, 1e-6f)
        t.reportContext(10, 0)
        t.reportContext(used.size + 1, used.size)
        assertEquals("an incoherent report changes nothing", used.used, t.snapshot().reportedContextTokens)
    }

    @Test fun `tok-s comes only from reported output tokens (critic R1 S6)`() {
        var now = 1_000L
        val t = SessionTelemetry("s", clock = { now })
        t.start("gemini-3-flash-preview")
        t.onText(4000); now += 2_000; t.onText(4000)
        assertNull("characters never make a rate", TelemetryPill.of(t.snapshot()).tokensPerSecond)
        t.onUsage(9_000, 400)
        now += 1_000
        t.end()
        assertNotNull("a reported stream makes a rate", TelemetryPill.of(t.snapshot()).tokensPerSecond)
    }

    @Test fun `Gemini strings are labels only in all 7 locales (critic R1 M2)`() {
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val locales = listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")
        for (loc in locales) {
            val xml = File(res, "$loc/strings_engines_gemini.xml").readText()
            val strings = Regex("<string name=\"([a-z0-9_]+)\"[^>]*>(.*?)</string>").findAll(xml).associate { it.groupValues[1] to it.groupValues[2] }
            assertFalse(loc, strings.keys.any { it == "engine_gemini_key_body" || it.startsWith("engine_b2_limit_gemini") })
            strings.forEach { (k, v) ->
                assertFalse("$loc/$k ends like a sentence: $v", v.trimEnd().endsWith(".") || v.trimEnd().endsWith("。") || v.trimEnd().endsWith("।"))
                assertFalse("$loc/$k names the guest or protocol: $v", listOf("Ubuntu", "ACP", "PRoot").any { it in v })
                assertFalse("$loc/$k carries a version: $v", AcpEngineGemini.VERSION in v || "%1" in v && k == "engine_gemini_size")
            }
            assertTrue(loc, strings.getValue("engine_gemini_size").startsWith("21\u00a0"))
            assertTrue(loc, "engine_gemini_model_auto" in strings || loc == "values")
        }
    }

    @Test fun `gemini tool names map to tool cards`() {
        val a = com.jarves.mh.v2arch.coordinator.EngineAdapter.forEngine(AgentKind.GEMINI_CLI)
        assertEquals(com.jarves.mh.v2arch.coordinator.ToolKind.READ, a.kind("read_file"))
        assertEquals(com.jarves.mh.v2arch.coordinator.ToolKind.READ, a.kind("list_directory"))
        assertEquals(com.jarves.mh.v2arch.coordinator.ToolKind.SHELL, a.kind("run_shell_command"))
        assertEquals(com.jarves.mh.v2arch.coordinator.ToolKind.WRITE, a.kind("replace"))
        assertEquals(com.jarves.mh.v2arch.coordinator.ToolKind.WEB, a.kind("google_web_search"))
    }

    /** B4.4 gap #1: the never-set bridge hook is gone; none of the files written before a launch carries a server. */
    @Test fun mcp_theCliSettingsCarryNoServer() {
        val g = AcpEngineGemini
        assertFalse(JSONObject(g.settingsJson()).has("mcpServers"))
        assertFalse(g.GEMINI.homeFiles.values.any { "mcpServers" in it })
        assertEquals(g.homeFiles(), g.GEMINI.homeFiles)
    }
}
