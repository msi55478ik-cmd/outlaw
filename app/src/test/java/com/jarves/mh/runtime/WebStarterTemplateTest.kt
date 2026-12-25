package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Outlaw 0.2 item 2: the web-app starter works offline with no install step — index.html + style.css + app.js, a
 * dependency-free server (Node's own modules only), an AGENTS.md telling the agent how to serve it, nothing fetched from
 * the internet (no CDN, no package.json to install). RED on fee097c7 + stub.
 */
class WebStarterTemplateTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun theStarterIsCompleteOfflineAndInstallFree() {
        val dir = File(tmp.root, "courses").apply { mkdirs() }
        WebStarterTemplate.generate(dir, "Liste de courses")
        for (name in listOf("index.html", "style.css", "app.js", "serve.mjs", "AGENTS.md")) assertTrue("$name exists", File(dir, name).isFile)
        val html = File(dir, "index.html").readText()
        assertTrue("the title is the app's", "<title>Liste de courses</title>" in html)
        assertTrue("the page loads its own css", "href=\"style.css\"" in html)
        assertTrue("the page loads its own js", "src=\"app.js\"" in html)
        assertTrue("a phone viewport", "width=device-width" in html)
        for (name in listOf("index.html", "style.css", "app.js")) {
            assertFalse("$name fetches nothing from the internet", Regex("https?://").containsMatchIn(File(dir, name).readText()))
        }
        assertFalse("nothing to install", File(dir, "package.json").exists())
        val serve = File(dir, "serve.mjs").readText()
        val imports = Regex("""from\s+['"]([^'"]+)['"]""").findAll(serve).map { it.groupValues[1] }.toList()
        assertTrue("the server imports something", imports.isNotEmpty())
        assertTrue("only Node's own modules: $imports", imports.all { it.startsWith("node:") })
        assertTrue("it listens on this phone only", "127.0.0.1" in serve)
        val agents = File(dir, "AGENTS.md").readText()
        assertTrue("the agent learns how to serve it", WebStarterTemplate.SERVE_COMMAND in agents)
        assertTrue("and not to install anything", "npm install" in agents)
        assertEquals("node serve.mjs --port 8080", WebStarterTemplate.SERVE_COMMAND)
    }

    /** The 30-second demo has no approval card: serving the starter on the loopback runs in Auto (the internet still asks). */
    @Test fun servingTheStarterRunsInAutoWithoutACard() {
        val ctx = com.jarves.mh.hooks.ApprovalPolicy.Context("demo")
        fun verdict(c: String) = com.jarves.mh.hooks.ApprovalPolicy.decide(
            com.jarves.mh.hooks.ApprovalLevel.AUTO, "Bash",
            org.json.JSONObject().put("command", c).put("cwd", "/workspace/demo"), ctx,
        ).verdict
        assertEquals(com.jarves.mh.hooks.PolicyVerdict.ALLOW, verdict(WebStarterTemplate.SERVE_COMMAND))
        // 0.2.2 B (Guest): reading the web never asks any more; SENDING over the network still does, in Auto too.
        assertEquals(com.jarves.mh.hooks.PolicyVerdict.ASK, verdict("curl -X POST -d hello=1 https://example.com"))
    }

    @Test fun aTitleIsEscapedInTheHtml() {
        val dir = File(tmp.root, "x").apply { mkdirs() }
        WebStarterTemplate.generate(dir, "<Tom & Jerry>")
        assertTrue("<title>&lt;Tom &amp; Jerry&gt;</title>" in File(dir, "index.html").readText())
    }
}
