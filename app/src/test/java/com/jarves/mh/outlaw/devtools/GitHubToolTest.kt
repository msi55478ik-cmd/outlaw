package com.jarves.mh.outlaw.devtools

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.tool.TinyHttp
import com.jarves.mh.outlaw.tool.ToolTestKit
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** GitHub REST against a local fake server (no real call leaves the box). */
class GitHubToolTest {
    private val kit = ToolTestKit()
    private val seen = CopyOnWriteArrayList<TinyHttp.Request>()
    private var token: String? = "ghp_TESTTOKEN0123456789abcdefghijklmnopqrs"

    private val server = TinyHttp { r ->
        seen += r
        when {
            r.headers["authorization"] != "Bearer $token" -> TinyHttp.Response(401, """{"message":"Bad credentials"}""")
            r.method == "GET" && r.path == "/repos/acme/shop" -> TinyHttp.Response(200, """{"default_branch":"main"}""")
            r.method == "POST" && r.path == "/repos/acme/shop/pulls" -> {
                val b = JSONObject(r.body)
                if (b.getString("head") == "exists") TinyHttp.Response(422, """{"message":"Validation Failed","errors":[{"message":"A pull request already exists"}]}""")
                else TinyHttp.Response(201, JSONObject().put("number", 42).put("html_url", "https://github.com/acme/shop/pull/42").toString())
            }
            r.method == "GET" && r.path == "/repos/acme/shop/pulls/42" -> TinyHttp.Response(200, """{"number":42,"state":"open","title":"Fix cart","head":{"ref":"fix","sha":"abc123def4567890"},"base":{"ref":"main"},"body":"Closes #7","html_url":"u"}""")
            r.method == "GET" && r.path.startsWith("/repos/acme/shop/pulls/42/comments") -> TinyHttp.Response(200, """[{"id":9001,"user":{"login":"rev"},"path":"src/cart.ts","line":12,"body":"Use a constant here"}]""")
            r.method == "GET" && r.path.startsWith("/repos/acme/shop/pulls/42/reviews") -> TinyHttp.Response(200, """[{"user":{"login":"rev"},"state":"CHANGES_REQUESTED","body":"Two nits"}]""")
            r.method == "POST" && r.path == "/repos/acme/shop/pulls/42/comments/9001/replies" -> TinyHttp.Response(201, """{"html_url":"https://github.com/acme/shop/pull/42#r1"}""")
            r.method == "POST" && r.path == "/repos/acme/shop/pulls/42/requested_reviewers" -> TinyHttp.Response(201, "{}")
            r.method == "GET" && r.path == "/repos/acme/shop/issues/7" -> TinyHttp.Response(200, """{"number":7,"state":"open","title":"Cart total wrong","body":"Taxes are missing","labels":[{"name":"bug"}],"comments":0}""")
            r.method == "GET" && r.path.startsWith("/repos/acme/shop/commits/abc123def4567890/check-runs") ->
                TinyHttp.Response(200, """{"check_runs":[{"id":555,"name":"test","status":"completed","conclusion":"failure","output":{"title":"2 tests failed","summary":"CartTest > total"}},{"id":556,"name":"lint","status":"completed","conclusion":"success"}]}""")
            r.method == "GET" && r.path == "/repos/acme/shop/actions/jobs/555/logs" ->
                TinyHttp.Response(200, (1..300).joinToString("\n") { "2026-10-16T01:00:00.0000000Z line $it" } + "\n2026-10-16T01:00:01.0Z FAIL CartTest > total expected 12 but was 10\n2026-10-16T01:00:02.0Z done")
            else -> TinyHttp.Response(404, """{"message":"Not Found"}""")
        }
    }

    private val tool = GitHubTool { RestGitHubTransport({ token }, server.base) }

    init {
        File(kit.project, ".git").mkdirs()
        File(kit.project, ".git/config").writeText("[core]\n\tbare = false\n[remote \"origin\"]\n\turl = git@github.com:acme/shop.git\n\tfetch = +refs/heads/*:refs/remotes/origin/*\n")
        File(kit.project, ".git/HEAD").writeText("ref: refs/heads/fix-cart\n")
    }

    @After fun tearDown() { server.close(); kit.close() }

    @Test fun everyActionIsNetworkAndTheCardHidesAlways() = runBlocking {
        assertEquals(ToolAccess.NETWORK, tool.spec.access)
        val p = tool.preview(kit.call("github", "action" to "create_pr", "title" to "Fix cart"), kit.context)
        assertEquals(ApprovalKind.NETWORK, p.kind)
        assertFalse(p.canAlwaysAllow)
        assertTrue(p.commandOrPath, p.commandOrPath.contains("acme/shop") && p.commandOrPath.contains("fix-cart"))
        assertTrue(seen.isEmpty()) // preview never calls GitHub
    }

    @Test fun createPrUsesCurrentBranchAndDefaultBase() = runBlocking {
        val out = tool.run(kit.call("github", "action" to "create_pr", "title" to "Fix cart", "body" to "Closes #7"), kit.context)
        assertFalse(out.content, out.isError)
        assertTrue(out.content.contains("#42") && out.content.contains("https://github.com/acme/shop/pull/42"))
        val post = seen.last { it.method == "POST" }
        val b = JSONObject(post.body)
        assertEquals("fix-cart", b.getString("head"))
        assertEquals("main", b.getString("base"))
        assertEquals("Closes #7", b.getString("body"))
        assertEquals("application/vnd.github+json", post.headers["accept"])
    }

    @Test fun reviewCommentsReplyAndRequestReview() = runBlocking {
        val list = tool.run(kit.call("github", "action" to "list_review_comments", "number" to 42), kit.context)
        assertTrue(list.content, list.content.contains("comment 9001") && list.content.contains("src/cart.ts:12") && list.content.contains("CHANGES_REQUESTED"))
        val reply = tool.run(kit.call("github", "action" to "reply_review_comment", "number" to 42, "comment_id" to 9001, "body" to "Done in abc123"), kit.context)
        assertFalse(reply.content, reply.isError)
        assertEquals("Done in abc123", JSONObject(seen.last().body).getString("body"))
        val rr = tool.run(kit.call("github", "action" to "request_review", "number" to 42, "reviewers" to JSONArray(listOf("octocat"))), kit.context)
        assertFalse(rr.content, rr.isError)
        assertEquals("octocat", JSONObject(seen.last().body).getJSONArray("reviewers").getString(0))
    }

    @Test fun issueAndCiFailures() = runBlocking {
        val issue = tool.run(kit.call("github", "action" to "get_issue", "number" to 7), kit.context)
        assertTrue(issue.content, issue.content.contains("Cart total wrong") && issue.content.contains("[bug]") && issue.content.contains("Closes #7"))
        val ci = tool.run(kit.call("github", "action" to "ci_failures", "number" to 42), kit.context)
        assertTrue(ci.content, ci.content.contains("test: failure (job_id 555)") && !ci.content.contains("lint:"))
        val log = tool.run(kit.call("github", "action" to "ci_log", "job_id" to 555), kit.context)
        assertTrue(log.content, log.content.contains("FAIL CartTest > total expected 12 but was 10"))
        assertFalse(log.content.contains("2026-10-16T01:00:01"))
    }

    @Test fun errorsAreExplainedAndTokensNeverEcho() = runBlocking {
        val dup = tool.run(kit.call("github", "action" to "create_pr", "title" to "x", "head" to "exists", "base" to "main"), kit.context)
        assertTrue(dup.isError)
        assertTrue(dup.content, dup.content.contains("HTTP 422") && dup.content.contains("already exists"))
        token = null
        val none = tool.run(kit.call("github", "action" to "get_pr", "number" to 42), kit.context)
        assertTrue(none.isError)
        assertTrue(none.content, none.content.contains("401"))
        assertTrue(seen.none { it.path.contains("ghp_") })
    }

    @Test fun notConnectedAndBadArguments() = runBlocking {
        val off = GitHubTool { null }
        assertTrue(off.run(kit.call("github", "action" to "get_pr", "number" to 1), kit.context).content.contains("not connected"))
        assertTrue(tool.run(kit.call("github", "action" to "nuke"), kit.context).isError)
        assertTrue(tool.run(kit.call("github", "action" to "get_pr"), kit.context).isError)
        assertTrue(tool.run(kit.call("github", "action" to "get_pr", "number" to 1, "repo" to "not a slug"), kit.context).isError)
    }

    @Test fun remotesAndGhOutputParse() {
        assertEquals("acme/shop", GitHubRepoRef.parseRemote("https://github.com/acme/shop.git")?.slug)
        assertEquals("acme/shop", GitHubRepoRef.parseRemote("https://x-access-token:abc@github.com/acme/shop")?.slug)
        assertEquals("a-b/c.d", GitHubRepoRef.parseRemote("ssh://git@github.com/a-b/c.d.git")?.slug)
        assertNull(GitHubRepoRef.parseRemote("https://gitlab.com/acme/shop.git"))
        assertEquals("fix-cart", GitHubRepoRef.currentBranch(kit.project))
        val r = GhCliTransport.parse("HTTP/2.0 201 Created\r\nContent-Type: application/json\r\n\r\n{\"number\":5}")
        assertEquals(201, r.status)
        assertEquals("{\"number\":5}", r.body)
        val e = GhCliTransport.parse("HTTP/2.0 404 Not Found\nX: y\n\n{\"message\":\"Not Found\"}\ngh: Not Found (HTTP 404)")
        assertEquals(404, e.status)
        assertEquals("{\"message\":\"Not Found\"}", e.body)
        assertEquals(0, GhCliTransport.parse("gh: command not found").status)
    }
}
