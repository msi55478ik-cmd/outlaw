package com.jarves.mh.outlaw.tool

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.outlaw.testing.FakeTool
import com.jarves.mh.outlaw.tool.web.DuckDuckGoHtml
import com.jarves.mh.outlaw.tool.web.GuardedUrlConnectionFetcher
import com.jarves.mh.outlaw.tool.web.HtmlText
import com.jarves.mh.outlaw.tool.web.SearchBackend
import com.jarves.mh.outlaw.tool.web.SearchHit
import com.jarves.mh.outlaw.tool.web.WebFetchTool
import com.jarves.mh.outlaw.tool.web.WebSearchTool
import com.jarves.mh.tools.impl.HostLinuxExec
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebAndRulesTest {
    private val k = ToolTestKit()
    @After fun tearDown() = k.close()

    /**
     * TinyHttp listens on 127.0.0.1, which the web_fetch AddressGuard (rightly) refuses. These tests exercise parsing and
     * redirects, not the guard (WebFetchGuardTest covers that), so the guard is fed a fake PUBLIC resolution; the guard
     * code itself is unchanged and still runs on every hop.
     */
    private val fakePublic = GuardedUrlConnectionFetcher(
        { listOf(java.net.InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))) },
        com.jarves.mh.outlaw.tool.net.RecordingLoopbackConnector(),
    )

    @Test fun webFetchExtractsTextFollowsRedirectsAndIsNetwork() = runBlocking {
        TinyHttp { req ->
            when (req.path) {
                "/old" -> TinyHttp.Response(301, "", mapOf("Location" to "/page"))
                "/page" -> TinyHttp.Response(200, "<html><head><title>Doc &amp; co</title><script>evil()</script></head><body><h1>Hello</h1><p>World <a href=\"https://x.y/z\">link</a></p></body></html>", mapOf("Content-Type" to "text/html; charset=utf-8"))
                "/json" -> TinyHttp.Response(200, """{"a":1}""", mapOf("Content-Type" to "application/json"))
                else -> TinyHttp.Response(404, "missing")
            }
        }.use { s ->
            val t = WebFetchTool(fetcher = fakePublic)
            // OUTLAW 0.2.2 A (Guest: reading the web never asks): was NETWORK — a page read is a plain GET, READ now.
            assertEquals(ToolAccess.READ, t.spec.access)
            val r = t.run(k.call("web_fetch", "url" to "${s.base}/old"), k.context)
            assertFalse(r.content, r.isError)
            assertTrue(r.content, r.content.contains("# Doc & co") && r.content.contains("Hello") && r.content.contains("link (https://x.y/z)") && !r.content.contains("evil"))
            assertTrue(r.content.contains("redirected to"))
            assertTrue(t.run(k.call("web_fetch", "url" to "${s.base}/json"), k.context).content.contains("""{"a":1}"""))
            assertTrue(t.run(k.call("web_fetch", "url" to "${s.base}/none"), k.context).isError)
            assertTrue(t.run(k.call("web_fetch", "url" to "file:///etc/passwd"), k.context).isError)
            assertFalse(t.preview(k.call("web_fetch", "url" to "https://a.b"), k.context).canAlwaysAllow)
        }
    }

    @Test fun webSearchParsesResults() = runBlocking {
        val html = """<div class="result"><a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fkotlinlang.org%2Fdocs&amp;rut=x">Kotlin <b>docs</b></a>
            <a class="result__snippet" href="#">Coroutines &amp; more</a></div>"""
        val hits = DuckDuckGoHtml.parse(html, 5)
        assertEquals(SearchHit("Kotlin docs", "https://kotlinlang.org/docs", "Coroutines & more"), hits.single())
        TinyHttp { TinyHttp.Response(200, html, mapOf("Content-Type" to "text/html")) }.use { s ->
            val backend = object : SearchBackend {
                override fun url(query: String) = "${s.base}/html?q=$query"
                override fun parse(html: String, max: Int) = DuckDuckGoHtml.parse(html, max)
            }
            val r = WebSearchTool(fetcher = fakePublic, backend = backend).run(k.call("web_search", "query" to "kotlin"), k.context)
            assertTrue(r.content, r.content.contains("1. Kotlin docs") && r.content.contains("https://kotlinlang.org/docs"))
        }
        assertEquals("a < b", HtmlText.decode("a &lt; b"))
    }

    @Test fun permissionRulesParsePrecedenceSegmentsDomainsAndAllowEntries() {
        val rules = PermissionRules.parse(
            """{"deny":["shell(rm -rf*)","web_fetch(domain:*.evil.com)","write_file(secrets/*)","mcp__*"],
               "allow":["shell(npm test*)","web_fetch(https://docs.x.y/page)","delete_file(a.txt)","web_fetch(domain:*.ok.com)"]}""",
        )
        val shell = FakeTool("shell", ToolAccess.EXEC).spec
        assertTrue(rules.denied(shell, k.call("shell", "command" to "npm test && rm -rf /")) != null)
        assertNull(rules.denied(shell, k.call("shell", "command" to "npm test")))
        val fetch = FakeTool("web_fetch", ToolAccess.NETWORK).spec
        assertTrue(rules.denied(fetch, k.call("web_fetch", "url" to "https://api.evil.com/x")) != null)
        assertNull(rules.denied(fetch, k.call("web_fetch", "url" to "https://good.com/x")))
        assertTrue(rules.denied(FakeTool("write_file", ToolAccess.WRITE).spec, k.call("write_file", "file_path" to "secrets/k")) != null)
        assertTrue(rules.denied(FakeTool("mcp__db__q", ToolAccess.EXEC).spec, k.raw("mcp__db__q", "{}")) != null)
        val specs = listOf(shell, fetch, FakeTool("delete_file", ToolAccess.DESTRUCTIVE).spec)
        val entries = rules.allowEntries(specs)
        assertEquals("npm test", entries.single { it.tool == "shell" }.display)
        assertEquals("https://docs.x.y/page", entries.single { it.tool == "web_fetch" }.display)
        assertTrue("destructive never allowable", entries.none { it.tool == "delete_file" })
        assertEquals(listOf("cd a", "rm -rf b", "echo 'x; y'"), ShellSplit.segments("cd a && rm -rf b; echo 'x; y'"))
        assertEquals("evil.com", PermissionRules.hostOf("https://user@Evil.com:8080/p"))
    }

    @Test fun allowSuggestionsOnlyForSimpleRepeatedCommands() {
        val s = AllowSuggestions(threshold = 3)
        repeat(3) { s.recordAllowed("shell", "npm test -- --watch") }
        repeat(5) { s.recordAllowed("shell", "rm -rf build") }
        repeat(5) { s.recordAllowed("shell", "curl https://x") }
        repeat(5) { s.recordAllowed("shell", "make && make install") }
        assertEquals(listOf("npm test"), s.suggestions().map { it.display })
        s.dismiss("shell", "npm test")
        assertTrue(s.suggestions().isEmpty())
    }

    @Test fun secretScanFindsTokensSkipsPlaceholdersAndRedacts() {
        val diff = """
            --- a/x
            +++ b/x
            @@ -0,0 +1,5 @@
            +aws = "AKIAIOSFODNN7EXAMPLA"
            +password = "changeme_placeholder_value"
            +token = "ghp_abcdefghijklmnopqrstuvwxyz0123456789AB"
            +-----BEGIN OPENSSH PRIVATE KEY-----
            +key = "AIzaSyD-1234567890abcdefghijklmnopqrstu" // outlaw:allow-secret
        """.trimIndent()
        val f = SecretScan.scanDiff(diff)
        assertEquals(listOf("AWS access key", "GitHub token", "private key"), f.map { it.rule })
        assertEquals(listOf(1, 3, 4), f.map { it.line })
        assertTrue(SecretScan.report(f).contains("x:1") && !SecretScan.report(f).contains("IOSFODNN"))
        assertTrue(SecretScan.scanText("c", "db_password = \"x9Kq2LmZ7vP4wR8tY3nB\"").isNotEmpty())
        assertTrue(SecretScan.scanText("c", "val password = readPassword()").isEmpty())
    }

    @Test fun ignoreRulesGitignoreSemantics() {
        val r = IgnoreRules(IgnoreRules.DEFAULT_SECRETS + listOf("build/", "*.log", "!keep.log", "/root-only.txt", "docs/**/draft*"))
        assertTrue(r.isIgnored(".env") && r.isIgnored("app/.env.local") && !r.isIgnored(".env.example"))
        assertTrue(r.isIgnored("app/build/x.class") && !r.isIgnored("build.gradle"))
        assertTrue(r.isIgnored("a/b.log") && !r.isIgnored("keep.log"))
        assertTrue(r.isIgnored("root-only.txt") && !r.isIgnored("sub/root-only.txt"))
        assertTrue(r.isIgnored("docs/a/b/draft1.md") && !r.isIgnored("docs/final.md"))
        assertTrue(r.isIgnored("secrets/x/y.txt"))
    }

    @Test fun outputClipKeepsHeadAndTail() {
        val text = (1..2000).joinToString("\n") { "line $it" }
        val c = OutputClip.clip(text, 1000)
        assertTrue(c.length <= 1000 && c.startsWith("line 1\n") && c.endsWith("line 2000") && c.contains("omitted"))
        assertEquals("short", OutputClip.clip("short", 1000))
        assertTrue(OutputClip.tailLines(text, 2).endsWith("line 1999\nline 2000"))
    }

    @Test fun toolSearchOffersDeferredToolsFromTheNextStep() = runBlocking {
        val core = listOf(FakeTool("read_file", ToolAccess.READ))
        val gh = FakeTool("mcp__github__list_issues", ToolAccess.NETWORK)
        val reg = OnDemandToolRegistry(core, listOf(gh, FakeTool("mcp__db__query", ToolAccess.EXEC)))
        assertEquals(listOf("read_file", "tool_search"), reg.specs.map { it.name })
        assertNull("not offered yet = unknown", reg["mcp__github__list_issues"])
        val out = reg["tool_search"]!!.run(k.call("tool_search", "query" to "github issues"), k.context)
        assertTrue(out.content.contains("mcp__github__list_issues"))
        assertTrue(reg.specs.any { it.name == "mcp__github__list_issues" })
        assertEquals(ToolAccess.NETWORK, reg["mcp__github__list_issues"]!!.spec.access)
        reg.setDeferred(emptyList())
        assertNull(reg["mcp__github__list_issues"])
    }

    @Test fun defaultToolsPerEditStyleAndNameMaps() {
        val exec = HostLinuxExec(File(k.tmp, "home"))
        fun names(style: EditStyle) = DefaultTools.tools(DefaultTools.Config(exec, style)).map { it.spec.name }
        assertTrue(names(EditStyle.STR_REPLACE).containsAll(listOf("str_replace_editor", "write_file")) && "apply_patch" !in names(EditStyle.STR_REPLACE))
        assertTrue("apply_patch" in names(EditStyle.APPLY_PATCH) && "edit_file" !in names(EditStyle.APPLY_PATCH))
        assertTrue(names(EditStyle.OLD_NEW_STRING).containsAll(listOf("edit_file", "write_file")))
        val all = DefaultTools.tools(DefaultTools.Config(exec, EditStyle.APPLY_PATCH))
        assertTrue("a shell is never READ", all.single { it.spec.name == "shell" }.spec.access == ToolAccess.EXEC)
        // OUTLAW 0.2.2 A: was NETWORK — web_search and web_fetch (plain GETs) never ask now.
        assertTrue(all.filter { it.spec.name.startsWith("web_") }.all { it.spec.access == ToolAccess.READ })
        assertEquals(ToolAccess.READ, all.single { it.spec.name == "git_inspect" }.spec.access)
        assertEquals(all.size, all.map { it.spec.name }.toSet().size)
        // every schema is a JSON object with additionalProperties false
        all.forEach { t -> assertFalse(t.spec.name, org.json.JSONObject(t.spec.parametersSchema).optBoolean("additionalProperties", true)) }
        val profile = com.jarves.mh.outlaw.testing.FakeModelProfiles.profile("claude", com.jarves.mh.outlaw.provider.ProviderId.ANTHROPIC, listOf("claude-"), edit = EditStyle.STR_REPLACE)
        assertEquals("str_replace_editor", DefaultTools.neutralName(profile.copy(toolNames = emptyMap()), "str_replace_based_edit_tool"))
        assertEquals("shell", DefaultTools.neutralName(profile.copy(toolNames = emptyMap()), "bash"))
        assertEquals("read_file", DefaultTools.neutralName(profile, "read_file"))
    }
}
