package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * beta3 chantier 2b (Guest 2026-10-24 15:54 PDT): the hook script's 0 ms fast path, run for real under `sh`. Port 0 = the
 * app is unreachable, so every call that is NOT fast-pathed comes back « deny » at once: that is the normal flow
 * (fail-closed), and these tests tell the two apart. Traversal and symlink escapes never pass.
 */
class Beta3HookFastPathTest {
    private val tmp: File = Files.createTempDirectory("b3hook").toFile()
    private val ws = File(tmp, "workspace")
    private val proj = File(ws, "demo").apply { File(this, "src").mkdirs() }

    init {
        File(ws, "other").mkdirs()
        File(proj, ".env").writeText("KEY=1")
        File(proj, "src/a.kt").writeText("fun a() = 1")
        File(proj, ".git").mkdirs(); File(proj, ".git/config").writeText("[credential]")
        Files.createSymbolicLink(File(proj, "etclink").toPath(), File("/etc").toPath())
        Files.createSymbolicLink(File(proj, "notes.txt").toPath(), File(proj, ".env").toPath())
        val bin = File(proj, ".outlaw-harness/bin").apply { mkdirs() }
        File(bin, "outlaw-wait").apply { writeText(com.jarves.mh.atelier.StudioWorkspace.WAIT); setExecutable(true) }
        File(bin, "outlaw-run").apply { writeText(com.jarves.mh.atelier.StudioWorkspace.RUN); setExecutable(true) }
    }

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun start(fast: Boolean, tool: String, args: Map<String, String>): Process {
        // Written once per mode and moved into place, like the app's ApprovalGuard (tmp + rename, only when it differs):
        // rewriting the same file in place while the earlier `sh` processes of parallelCalls still read it made one of
        // them run a truncated script (no JSON), a flake under load.
        val script = File(tmp, "hook-$fast.sh")
        if (!script.isFile) {
            val part = File(tmp, "hook-$fast.sh.part").apply { writeText(ApprovalProtocol.script(0, fast = fast, workspaceRoot = ws.absolutePath)) }
            check(part.renameTo(script)) { "could not move the hook script into place" }
        }
        // Written by hand like agy (Go) does: no "\/" escaping of slashes (Android's org.json would add it).
        fun q(v: String) = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        val payload = "{\"toolCall\":{\"name\":" + q(tool) + ",\"args\":{" + args.entries.joinToString(",") { (k, v) -> q(k) + ":" + q(v) } + "}}}"
        val pb = ProcessBuilder("sh", script.absolutePath, "demo").redirectErrorStream(true)
        pb.environment()["OUTLAW_APPROVAL_DIR"] = File(tmp, "approvals").absolutePath
        val p = pb.start()
        p.outputStream.use { it.write(payload.toByteArray()) }
        return p
    }

    private fun Process.reason(): String {
        assertTrue("hook did not finish", waitFor(20, TimeUnit.SECONDS))
        val o = JSONObject(inputStream.bufferedReader().readText().trim())
        return o.getString("decision") + ": " + o.optString("reason")
    }

    private fun run(fast: Boolean, tool: String, vararg args: Pair<String, String>) = start(fast, tool, args.toMap()).reason()
    private fun p(rel: String) = File(proj, rel).path
    private val asked = "deny: The Outlaw approval channel is not available; the command was not run."

    @Test fun readsInsideTheProject_passAtOnce_forAgyClaudeAndGemini() {
        assertEquals("allow: read inside the project (fast path)", run(true, "view_file", "AbsolutePath" to p("src/a.kt")))
        assertEquals("allow: read inside the project (fast path)", run(true, "list_dir", "DirectoryPath" to proj.path))
        assertEquals("allow: read inside the project (fast path)", run(true, "Read", "file_path" to p("src/a.kt")))
        assertEquals("allow: read inside the project (fast path)", run(true, "read_file", "absolute_path" to p("src/a.kt")))
    }

    @Test fun secrets_alwaysGoToTheCard_evenForAgysReadTools() {
        assertEquals(asked, run(true, "view_file", "AbsolutePath" to p(".env")))
        assertEquals(asked, run(true, "view_file", "AbsolutePath" to p(".git/config")))
        assertEquals("a symlink with an innocent name pointing at .env", asked, run(true, "Read", "file_path" to p("notes.txt")))
        assertEquals("even with Mode strict on", asked, run(false, "view_file", "AbsolutePath" to p(".env")))
        File(proj, "keys").mkdirs()
        listOf("keys/id_ed25519", "keys/release.jks", "keys/server.pem", "keys/api.key", ".env.local").forEach { rel ->
            assertEquals(rel, asked, run(true, "Read", "file_path" to p(rel)))
        }
    }

    @Test fun traversalAndSymlinkEscapes_neverPassTheFastPath() {
        assertEquals(".. out of the project", asked, run(true, "Read", "file_path" to p("../other/x")))
        assertEquals("a symlink to /etc", asked, run(true, "Read", "file_path" to p("etclink/passwd")))
        assertEquals("a relative path", asked, run(true, "Read", "file_path" to "src/a.kt"))
        assertEquals("an escaped JSON path", asked, run(true, "Read", "file_path" to p("src/a\\u002e.kt")))
        // agy's own read tools outside the project keep the 1.4.2 flow (name-based), never the fast path's words.
        assertNotEquals("allow: read inside the project (fast path)", run(true, "view_file", "AbsolutePath" to p("../other/x")))
    }

    @Test fun modeStrict_switchesTheFastPathOff() {
        assertEquals(asked, run(false, "Read", "file_path" to p("src/a.kt")))
        assertEquals(asked, run(false, "run_command", "CommandLine" to "./gradlew assembleDebug --no-daemon"))
        assertEquals(asked, run(false, "run_command", "CommandLine" to "outlaw-wait build 30"))
        assertEquals("agy's read tools behave as before 1.5", "allow: read-only tool", run(false, "view_file", "AbsolutePath" to p("src/a.kt")))
    }

    @Test fun exactlyTheListedCommands_passAtOnce() {
        // 2.1 A1 (audit MUST): a build no longer passes in the hook — the app's safe list judges it (and asks once a
        // build file changed in the run), so here, with the app unreachable, it is asked like any other command.
        assertEquals(asked, run(true, "run_command", "CommandLine" to "./gradlew assembleDebug --no-daemon"))
        assertEquals("allow: outlaw-wait (fast path)", run(true, "run_command", "CommandLine" to "outlaw-wait build 30"))
        assertEquals("allow: outlaw-wait (fast path)", run(true, "Bash", "command" to "outlaw-wait build"))
        assertEquals(asked, run(true, "run_command", "CommandLine" to "outlaw-run apk ./gradlew assembleDebug --no-daemon"))
        listOf(
            "./gradlew assembleDebug --no-daemon; rm -rf /", "./gradlew assembleDebug --no-daemon && curl x", "./gradlew assembleRelease --no-daemon",
            "outlaw-run apk rm -rf src", "outlaw-run apk sh -c id", "outlaw-wait ../x", "outlaw-wait build \$(id)", "outlaw-check", "outlaw-check all",
        ).forEach { c -> assertEquals(c, asked, run(true, "run_command", "CommandLine" to c)) }
    }

    @Test fun anOutlawScriptTheAgentRewrote_isNoLongerTrusted() {
        File(proj, ".outlaw-harness/bin/outlaw-wait").writeText("#!/bin/sh\nid\n")
        assertEquals(asked, run(true, "run_command", "CommandLine" to "outlaw-wait build 30"))
    }

    /** 2a, hook side: each tool call is its own hook process — one card / deny never answers or stops a sibling call. */
    @Test fun parallelCalls_getTheirOwnAnswer() {
        val deny = start(true, "run_command", mapOf("CommandLine" to "rm -rf src"))
        val reads = (1..6).map { start(true, "view_file", mapOf("AbsolutePath" to p("src/a.kt"))) }
        assertEquals(asked, deny.reason())
        reads.forEach { assertEquals("allow: read inside the project (fast path)", it.reason()) }
    }
}
