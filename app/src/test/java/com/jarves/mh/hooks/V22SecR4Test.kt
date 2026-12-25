package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2.2-C security, from the R4 security critic (all three latent or conditional, none a MUST), with the fast path ON
 * (Guest's setting) unless said otherwise. Red on 95d1e3f6 (2.2.0-beta1): each case below was allowed there.
 * S1 — a `cwd` inside a Claude Code tool_input is the model's word, not the session's: it must not narrow the search root.
 * S2 — a normal multi-module source file at depth 13 made every project-wide search ask; the walk now reaches 24 levels
 *      and still asks past them (the sh `deep` pattern is generated from [SecretPaths.WALK_DEPTH], so both walks agree).
 * S3 — Gemini's read_many_files reads relative globs (`include`, `paths`) from the workspace root: they are walked.
 */
class V22SecR4Test {
    private val tmp: File = Files.createTempDirectory("v22secr4").toFile()
    @After fun tearDown() { tmp.walkBottomUp().forEach { it.setReadable(true); it.setExecutable(true) }; tmp.deleteRecursively() }

    private val ws = File(tmp, "workspace").apply { File(this, "demo/src").mkdirs() }
    private val demo = File(ws, "demo")
    private fun q(f: File) = JSONObject.quote(f.absolutePath)

    private fun agy(fast: Boolean, tool: String, argsJson: String): String {
        File(demo, "src/a.kt").writeText("x")
        val script = File(tmp, "hook-$fast.sh").apply { writeText(ApprovalProtocol.script(0, fast = fast, workspaceRoot = ws.absolutePath)) }
        val pb = ProcessBuilder("sh", script.absolutePath, "demo").redirectErrorStream(true)
        pb.environment()["OUTLAW_APPROVAL_DIR"] = File(tmp, "approvals-sh").absolutePath
        val p = pb.start()
        p.outputStream.use { it.write("{\"toolCall\":{\"name\":\"$tool\",\"args\":$argsJson}}".toByteArray()) }
        assertTrue(p.waitFor(30, TimeUnit.SECONDS))
        return JSONObject(p.inputStream.bufferedReader().readText().trim()).getString("decision")
    }

    private val node: String = listOf("/usr/local/bin/node", "/usr/bin/node").firstOrNull { File(it).canExecute() } ?: "node"

    /** Claude Code's hook, forwarding to agy's script exactly as the app installs it. */
    private fun claude(fast: Boolean, tool: String, input: JSONObject): String {
        val home = File(tmp, "chome").apply { mkdirs() }
        val agyScript = File(tmp, "approval-hook-$fast.sh").apply { writeText(ApprovalProtocol.script(0, fast = fast, workspaceRoot = ws.absolutePath)) }
        val hook = File(tmp, "claude-hook-$fast.sh").apply {
            writeText(ClaudeApprovalHook.SCRIPT.replace(ApprovalProtocol.GUEST_SCRIPT, agyScript.absolutePath).replace("node=${ClaudeApprovalHook.NODE_GUEST_PATH}", "node=$node"))
        }
        val pb = ProcessBuilder("sh", hook.absolutePath).directory(demo)
        pb.environment()["OUTLAW_APPROVAL_DIR"] = File(home, "approvals").absolutePath
        pb.environment()["OUTLAW_APPROVAL_WAIT"] = "1"
        pb.environment()["OUTLAW_WS_ROOT"] = ws.absolutePath
        pb.environment()[ClaudeApprovalHook.SLUG_ENV] = "demo"
        val p = pb.start()
        p.outputStream.use { it.write(JSONObject().put("tool_name", tool).put("tool_input", input).put("cwd", demo.path).toString().toByteArray()) }
        assertTrue(p.waitFor(40, TimeUnit.SECONDS))
        return JSONObject(p.inputStream.bufferedReader().readText().trim().lines().last()).getJSONObject("hookSpecificOutput").getString("permissionDecision")
    }

    @Test fun s1_aCwdInTheToolInputDoesNotNarrowTheSearch() {
        File(demo, ".env").writeText("API_KEY=sk-live-123")
        val src = File(demo, "src")
        assertEquals("Claude Grep with a model cwd below the secret", "deny", claude(true, "Grep", JSONObject().put("pattern", "KEY").put("cwd", src.path)))
        assertEquals("the same, fast path off", "deny", claude(false, "Grep", JSONObject().put("pattern", "KEY").put("cwd", src.path)))
        assertEquals("two cwd keys (which one a CLI keeps is not ours to guess)", "deny",
            agy(true, "Grep", """{"pattern":"KEY","cwd":${q(src)},"cwd":${q(demo)}}"""))
        // Unchanged: a named clean folder still passes.
        assertEquals("allow", claude(true, "Grep", JSONObject().put("pattern", "KEY").put("path", src.path)))
        // No Claude Code tool takes a `cwd`: one in the tool_input asks even in a clean project (never allowed on it).
        File(demo, ".env").delete()
        assertEquals("deny", claude(true, "Grep", JSONObject().put("pattern", "KEY").put("cwd", src.path)))
    }

    @Test fun s2_aDepth13SourceFileDoesNotMakeEverySearchAsk() {
        val deep13 = File(demo, "feature/auth/src/main/java/com/company/app/feature/auth/data/remote").apply { mkdirs() }
        File(deep13, "Api.kt").writeText("class Api")
        assertEquals("agy Grep, fast", "allow", agy(true, "Grep", """{"pattern":"Api","path":${q(demo)}}"""))
        assertEquals("Claude Grep, fast", "allow", claude(true, "Grep", JSONObject().put("pattern", "Api").put("path", demo.path)))
        assertEquals("Claude Grep, strict", "allow", claude(false, "Grep", JSONObject().put("pattern", "Api").put("path", demo.path)))
        // Past the limit the walk still cannot tell, and asks (sh and node agree).
        val tooDeep = File(demo, (1..SecretPaths.WALK_DEPTH + 1).joinToString("/") { "d$it" }).apply { mkdirs() }
        File(tooDeep, "x.kt").writeText("x")
        assertEquals("agy past the limit", "deny", agy(true, "Grep", """{"pattern":"Api","path":${q(demo)}}"""))
        assertEquals("Claude past the limit", "deny", claude(true, "Grep", JSONObject().put("pattern", "Api").put("path", demo.path)))
    }

    @Test fun s3_readManyFilesRelativeGlobsAreWalkedFromTheProject() {
        File(demo, ".env").writeText("API_KEY=sk-live-123")
        val readme = File(demo, "README.md").apply { writeText("# demo") }
        assertEquals("include glob", "deny", agy(true, "read_many_files", """{"paths":[${q(readme)}],"include":["**/.env"]}"""))
        assertEquals("relative glob in paths", "deny", agy(true, "read_many_files", """{"paths":[${q(readme)},"**/.env"]}"""))
        File(demo, ".env").delete()
        assertEquals("a clean project still passes", "allow", agy(true, "read_many_files", """{"paths":[${q(readme)}],"include":["**/*.md"]}"""))
    }
}
