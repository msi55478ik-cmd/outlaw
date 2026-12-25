package com.jarves.mh.mcp

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** beta2: the REA registration writer (idempotent, keeps the person's keys, writes no secret). */
class ReaRegistrationTest {
    private val launcher = "/usr/local/lib/nodejs/bin/rea"

    private fun text(p: ReaRegistration.Patch): String = (p as ReaRegistration.Patch.Text).text

    @Test fun jsonEntryIsTheAlignedShapeWithCompactProfile() {
        val out = JSONObject(text(ReaRegistration.patchJson(null, launcher, claude = false)))
        val rea = out.getJSONObject("mcpServers").getJSONObject("rea")
        assertEquals(launcher, rea.getString("command"))
        assertEquals(listOf("mcp"), (0 until rea.getJSONArray("args").length()).map { rea.getJSONArray("args").getString(it) })
        assertEquals("compact", rea.getJSONObject("env").getString("REA_MCP_INPUT_SCHEMA_PROFILE"))
        assertFalse("no type key outside Claude", rea.has("type"))
        assertTrue("command is absolute (bare `rea` is doctor's drift)", rea.getString("command").startsWith("/"))
    }

    @Test fun claudeEntryCarriesStdioType() {
        val rea = JSONObject(text(ReaRegistration.patchJson("{}", launcher, claude = true))).getJSONObject("mcpServers").getJSONObject("rea")
        assertEquals("stdio", rea.getString("type"))
    }

    @Test fun idempotent() {
        for (claude in listOf(false, true)) {
            val first = text(ReaRegistration.patchJson("""{"theme":"dark"}""", launcher, claude))
            assertEquals(ReaRegistration.Patch.Same, ReaRegistration.patchJson(first, launcher, claude))
        }
        val y1 = text(ReaRegistration.patchDsh(null, launcher))
        assertEquals(ReaRegistration.Patch.Same, ReaRegistration.patchDsh(y1, launcher))
    }

    @Test fun bareCommandDriftIsRepairedAndUserKeysKept() {
        val before = """{
          "security": {"auth": {"selectedType": "oauth-personal"}},
          "mcpServers": {
            "github": {"command": "npx", "args": ["-y", "gh-mcp"], "env": {"GITHUB_TOKEN": "ghp_secret123"}},
            "rea": {"command": "rea", "args": ["mcp"], "timeout": 600000, "trust": false,
                    "env": {"REA_MCP_INPUT_SCHEMA_PROFILE": "full", "REA_MCP_MAX_RESPONSE_BYTES": "200000"}}
          }
        }"""
        val out = JSONObject(text(ReaRegistration.patchJson(before, launcher, claude = false)))
        assertEquals("oauth-personal", out.getJSONObject("security").getJSONObject("auth").getString("selectedType"))
        val gh = out.getJSONObject("mcpServers").getJSONObject("github")
        assertEquals("ghp_secret123", gh.getJSONObject("env").getString("GITHUB_TOKEN"))
        val rea = out.getJSONObject("mcpServers").getJSONObject("rea")
        assertEquals(launcher, rea.getString("command"))
        assertEquals(600000, rea.getInt("timeout"))
        assertFalse(rea.getBoolean("trust"))
        val env = rea.getJSONObject("env")
        assertEquals("the person's explicit choice is kept", "full", env.getString("REA_MCP_INPUT_SCHEMA_PROFILE"))
        assertEquals("200000", env.getString("REA_MCP_MAX_RESPONSE_BYTES"))
        assertEquals(setOf("REA_MCP_INPUT_SCHEMA_PROFILE", "REA_MCP_MAX_RESPONSE_BYTES"), env.keys().asSequence().toSet())
    }

    @Test fun noSecretEverEntersTheReaEntry() {
        val before = """{"mcpServers": {"a": {"command": "x", "env": {"OPENAI_API_KEY": "sk-abc", "TOKEN": "t0k"}}}, "apiKey": "zz"}"""
        val out = text(ReaRegistration.patchJson(before, launcher, claude = true))
        val rea = JSONObject(out).getJSONObject("mcpServers").getJSONObject("rea")
        val reaText = rea.toString()
        listOf("sk-abc", "t0k", "zz", "OPENAI_API_KEY", "TOKEN").forEach { assertFalse(it, reaText.contains(it)) }
        assertEquals(setOf("REA_MCP_INPUT_SCHEMA_PROFILE"), rea.getJSONObject("env").keys().asSequence().toSet())
    }

    @Test fun nonStrictJsonIsLeftAlone() {
        assertTrue(ReaRegistration.patchJson("{ // comment\n \"a\": 1, }", launcher, false) is ReaRegistration.Patch.Refused)
        assertTrue(ReaRegistration.patchJson("""{"mcpServers": []}""", launcher, false) is ReaRegistration.Patch.Refused)
    }

    @Test fun dshAppendsKeepingOtherPatchesAndComments() {
        val before = """# my harness patches
- insert:
    - id: other
      name: "@deepseek-ai/dsh-something"
      config:
        foo: bar
"""
        val out = text(ReaRegistration.patchDsh(before, launcher))
        assertTrue(out.startsWith(before))
        assertTrue(out.contains("    - id: rea-mcp\n"))
        assertTrue(out.contains("name: \"@deepseek-ai/dsh-mcp-client\""))
        assertTrue(out.contains("serverName: rea\n") && out.contains("transport: stdio\n"))
        assertTrue(out.contains("command: $launcher\n"))
        assertTrue(out.contains("args: [mcp]\n"))
        assertTrue(out.contains("REA_MCP_INPUT_SCHEMA_PROFILE: compact\n"))
        assertEquals(1, Regex("id: rea-mcp").findAll(out).count())
    }

    @Test fun dshReplacesAStaleEntryKeepingUserEnvAndNeighbours() {
        val before = """- insert:
    - id: first
      name: "x"
# keep me
- insert:
    - id: rea-mcp
      name: "@deepseek-ai/dsh-mcp-client"
      config:
        serverName: rea
        transport: stdio
        command: rea
        args: [mcp]
        env:
          REA_MCP_MAX_RESPONSE_BYTES: "100000"
          REA_GHIDRA_HOME: !!js env.HOME + "/ghidra"
- insert:
    - id: last
      name: "y"
"""
        val out = text(ReaRegistration.patchDsh(before, launcher))
        assertTrue(out.contains("- id: first") && out.contains("# keep me") && out.contains("- id: last"))
        assertTrue(out.contains("command: $launcher\n"))
        assertFalse(out.contains("command: rea\n"))
        assertTrue(out.contains("REA_MCP_MAX_RESPONSE_BYTES: \"100000\""))
        assertTrue("a Cordis expression stays unevaluated", out.contains("REA_GHIDRA_HOME: !!js env.HOME + \"/ghidra\""))
        assertTrue(out.contains("REA_MCP_INPUT_SCHEMA_PROFILE: compact"))
        assertEquals(1, Regex("id: rea-mcp").findAll(out).count())
        assertEquals(ReaRegistration.Patch.Same, ReaRegistration.patchDsh(out, launcher))
    }

    @Test fun dshGroupedInsertIsNotEdited() {
        val before = """- insert:
    - id: rea-mcp
      name: "@deepseek-ai/dsh-mcp-client"
    - id: other
      name: "z"
"""
        assertTrue(ReaRegistration.patchDsh(before, launcher) is ReaRegistration.Patch.Refused)
    }

    @Test fun ensureWritesOnlyForPresentEnginesAndOnlyWhenReaIsInstalled() {
        val root = Files.createTempDirectory("rea-root").toFile()
        try {
            File(root, "root/.gemini/config").mkdirs()
            File(root, "root/.claude").mkdirs()
            assertTrue("no rea launcher: nothing registered", ReaRegistration.ensure(root).isEmpty())
            File(root, "usr/local/lib/nodejs/bin").mkdirs(); File(root, "usr/local/lib/nodejs/bin/rea").writeText("#!/usr/bin/env node\n")
            File(root, "root/.claude.json").writeText("""{"numStartups": 7, "userID": "abc"}""")
            val r = ReaRegistration.ensure(root).associate { it.target.client to it.outcome }
            assertEquals(ReaRegistration.Outcome.WRITTEN, r["antigravity"])
            assertEquals(ReaRegistration.Outcome.WRITTEN, r["claude_code"])
            assertEquals(ReaRegistration.Outcome.WRITTEN, r["gemini_cli"])
            assertEquals(ReaRegistration.Outcome.ENGINE_ABSENT, r["dsh"])
            val claude = JSONObject(File(root, "root/.claude.json").readText())
            assertEquals(7, claude.getInt("numStartups")); assertEquals("abc", claude.getString("userID"))
            val again = ReaRegistration.ensure(root).associate { it.target.client to it.outcome }
            assertEquals(ReaRegistration.Outcome.ALREADY_ALIGNED, again["antigravity"])
            assertEquals(ReaRegistration.Outcome.ALREADY_ALIGNED, again["claude_code"])
            assertEquals(ReaRegistration.Outcome.ALREADY_ALIGNED, again["gemini_cli"])
            assertFalse(File(root, "root/.dsh").exists())
        } finally { root.deleteRecursively() }
    }

    @Test fun guidanceNamesThePortableCommandsAndNoPath() {
        val g = ReaRegistration.toolGuidance()
        ReaRegistration.PORTABLE_COMMANDS.forEach { assertTrue(g.contains(it)) }
        assertFalse(g.contains("/root"))
    }
}
