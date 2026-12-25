package com.jarves.mh.outlaw.devtools

import com.jarves.mh.network.gitHubRedirectMessage
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.provider.codec.HttpErrors
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.OutputClip
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.Args
import com.jarves.mh.outlaw.tool.fs.badArgs
import com.jarves.mh.outlaw.tool.fs.boolProp
import com.jarves.mh.outlaw.tool.fs.enumProp
import com.jarves.mh.outlaw.tool.fs.intProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringArrayProp
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.outlaw.tool.fs.toolError
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.json.JSONArray
import org.json.JSONObject

/** One GitHub REST v3 answer. */
data class GitHubResponse(val status: Int, val body: String) {
    val ok: Boolean get() = status in 200..299
}

/** How a REST call reaches GitHub: the person's token over HTTPS, or the signed-in `gh` CLI in the Linux env. */
interface GitHubTransport {
    /** Short name for the tool reply ("token", "gh"). */
    val via: String
    suspend fun request(method: String, path: String, body: String? = null): GitHubResponse
}

/**
 * REST v3 over HTTPS with the token of the « Clés & moteurs » GitHub row. [baseUrl] is api.github.com (tests: a local
 * server; GitHub Enterprise: its /api/v3). The token only ever goes into the Authorization header; errors are cleaned
 * with H2's [HttpErrors.clean] before they reach the model.
 */
class RestGitHubTransport(
    private val token: suspend () -> String?,
    private val baseUrl: String = "https://api.github.com",
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
    private val maxBodyChars: Int = 2_000_000,
) : GitHubTransport {
    override val via = "token"

    override suspend fun request(method: String, path: String, body: String?): GitHubResponse {
        val secret = token()?.trim()?.takeIf { it.isNotEmpty() } ?: return GitHubResponse(401, """{"message":"no GitHub token"}""")
        val bytes = body?.toByteArray(Charsets.UTF_8)
        return runInterruptible(Dispatchers.IO) {
            val conn = URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = method
                conn.connectTimeout = connectTimeoutMs
                conn.readTimeout = readTimeoutMs
                // NET11-e (RV-GHFIX NIT-1/NIT-2): a call with a body never follows a redirect — not re-POSTed (JDK/OkHttp 307/308)
                // and not turned into a body-less GET whose answer would pose as the create_pr/comment result (OkHttp 302/303).
                conn.instanceFollowRedirects = bytes == null
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("X-GitHub-Api-Version", API_VERSION)
                conn.setRequestProperty("User-Agent", "Outlaw")
                conn.setRequestProperty("Authorization", "Bearer $secret")
                if (bytes != null) {
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    // GHFIX-a (RV-MCPFIX SHOULD-1): a streamed body of the exact UTF-8 bytes is never re-sent by the HTTP
                    // stack. Buffered, the JDK's HttpURLConnection silently POSTs a second time when the connection drops
                    // before the status line (sun.net.http.retryPost), and Android's OkHttp-based one can replay a
                    // buffered body on a connection failure: a PR, comment or review request could be created twice.
                    conn.setFixedLengthStreamingMode(bytes.size)
                    conn.outputStream.use { it.write(bytes) }
                }
                val status = conn.responseCode
                if (bytes != null && status in 300..399) {
                    // GHFIX-c / NET11-e: one clear French error; GitHub did not act on a redirected call, nothing was re-sent.
                    return@runInterruptible GitHubResponse(status, JSONObject().put("message", gitHubRedirectMessage(status)).toString())
                }
                val stream = if (status >= 400) conn.errorStream else conn.inputStream
                val text = stream?.bufferedReader()?.use { r ->
                    val buf = CharArray(8192)
                    val sb = StringBuilder()
                    while (sb.length < maxBodyChars) {
                        val n = r.read(buf)
                        if (n < 0) break
                        sb.append(buf, 0, n)
                    }
                    sb.toString()
                }.orEmpty()
                GitHubResponse(status, text)
            } catch (e: java.io.IOException) {
                // GHFIX-b: one clear error. For a call with a body, never the exception's own text (it can carry the
                // URL or host) and never a second attempt: GitHub may or may not have acted on the one request.
                val message = if (bytes != null) {
                    "the connection to GitHub failed before its full answer (${e.javaClass.simpleName}); the $method was " +
                        "sent at most once and was not repeated, so check on GitHub whether it took effect before trying again"
                } else {
                    HttpErrors.clean(e.message ?: e.javaClass.simpleName)
                }
                GitHubResponse(0, JSONObject().put("message", message).toString())
            } finally {
                conn.disconnect()
            }
        }
    }

    companion object {
        const val API_VERSION = "2022-11-28"
    }
}

/**
 * The same REST calls through `gh api` inside the Linux env, when gh is installed and signed in (the app's GitHub
 * sign-in): the token stays in gh's own config and never enters the app process. `-i` prints the status line.
 */
class GhCliTransport(private val exec: LinuxExec, private val dir: ExecDir, private val timeoutMs: Long = 60_000) : GitHubTransport {
    override val via = "gh"

    override suspend fun request(method: String, path: String, body: String?): GitHubResponse {
        val argv = buildList {
            addAll(listOf("gh", "api", "-i", "-X", method, "-H", "Accept: application/vnd.github+json", path.removePrefix("/")))
            if (body != null) addAll(listOf("--input", "-"))
        }
        val r = exec.run(argv, dir, emptyMap(), stdin = body, timeoutMs = timeoutMs)
        return parse(r.output)
    }

    companion object {
        /** `gh api -i` output: status line, headers, blank line, body (then on failure a `gh: …` line). */
        fun parse(output: String): GitHubResponse {
            val text = output.replace("\r\n", "\n")
            val m = Regex("(?m)^HTTP/[0-9.]+ (\\d{3})").find(text) ?: return GitHubResponse(0, JSONObject().put("message", HttpErrors.clean(text.take(400))).toString())
            val after = text.substring(m.range.first)
            val split = after.indexOf("\n\n")
            val body = if (split < 0) "" else after.substring(split + 2).substringBefore("\ngh: ").trim()
            return GitHubResponse(m.groupValues[1].toInt(), body)
        }

        /** True when gh is installed in the Linux env and has a github.com login. */
        suspend fun signedIn(exec: LinuxExec, dir: ExecDir): Boolean =
            exec.available() && runCatching { exec.run(listOf("gh", "auth", "status", "--hostname", "github.com"), dir, timeoutMs = 15_000).ok }.getOrDefault(false)
    }
}

/** owner/name of the project's GitHub remote, read from `.git/config` (no exec, works without the Linux env). */
object GitHubRepoRef {
    data class Ref(val owner: String, val name: String) {
        val slug: String get() = "$owner/$name"
    }

    fun parseRemote(url: String): Ref? {
        val u = url.trim()
        val m = Regex("^(?:https?://(?:[^@/]+@)?github\\.com/|git@github\\.com:|ssh://git@github\\.com(?::\\d+)?/)([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\\.git)?/?$").find(u)
            ?: return null
        return Ref(m.groupValues[1], m.groupValues[2])
    }

    fun parseSlug(slug: String): Ref? = Regex("^([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)$").find(slug.trim())?.let { Ref(it.groupValues[1], it.groupValues[2]) }

    /** origin first, then any remote pointing at github.com. */
    fun fromProject(root: File): Ref? {
        val cfg = gitDir(root)?.let { File(it, "config") }?.takeIf { it.isFile } ?: return null
        val remotes = LinkedHashMap<String, String>()
        var current: String? = null
        cfg.readLines().forEach { line ->
            val t = line.trim()
            Regex("^\\[remote \"([^\"]+)\"]$").find(t)?.let { current = it.groupValues[1]; return@forEach }
            if (t.startsWith("[")) { current = null; return@forEach }
            val r = current ?: return@forEach
            Regex("^url\\s*=\\s*(.+)$").find(t)?.let { remotes[r] = it.groupValues[1] }
        }
        return (listOfNotNull(remotes["origin"]) + remotes.values).firstNotNullOfOrNull { parseRemote(it) }
    }

    /** The checked-out branch (from HEAD), or null when detached. */
    fun currentBranch(root: File): String? {
        val head = worktreeGitDir(root)?.let { File(it, "HEAD") }?.takeIf { it.isFile } ?: return null
        return Regex("^ref: refs/heads/(.+)$").find(head.readText().trim())?.groupValues?.get(1)
    }

    /** The folder holding HEAD: `.git`, or the folder a worktree's `.git` file points to. */
    private fun worktreeGitDir(root: File): File? {
        val g = File(root, ".git")
        if (g.isDirectory) return g
        if (!g.isFile) return null
        val p = Regex("^gitdir:\\s*(.+)$").find(g.readText().trim())?.groupValues?.get(1) ?: return null
        return File(p).let { if (it.isAbsolute) it else File(root, p) }
    }

    /** The folder holding config: for a worktree, its `commondir`. */
    private fun gitDir(root: File): File? {
        val wt = worktreeGitDir(root) ?: return null
        val common = File(wt, "commondir").takeIf { it.isFile }?.readText()?.trim() ?: return wt
        return File(common).let { if (it.isAbsolute) it else File(wt, common) }
    }
}

/**
 * github (NETWORK, FINAL_SCOPE 31, HARNESS_ALL 62/63): pull requests, review comments, review requests, issues and CI
 * failures through GitHub REST v3. Every action leaves the phone, so the gate asks in every mode (« Règle de deux »);
 * nothing here is ever auto-approved. Uses the signed-in `gh` CLI when present, else the « Clés & moteurs » GitHub token.
 *
 * HA 62 (issue → branch + PR) is `get_issue` + the git tools + `create_pr` with "Closes #n"; HA 63 (fix CI) is
 * `ci_failures` (failing checks of the PR's head) + `ci_log` (the failing job's log tail) + a normal fix + push.
 */
class GitHubTool(
    /** Picks the transport per call (gh when signed in, else the token); null = not connected. */
    private val transport: suspend (ToolContext) -> GitHubTransport?,
) : Tool {
    override val spec = ToolSpec(
        NAME,
        "GitHub for this project's repository (REST v3): create_pr, get_pr, list_review_comments, reply_review_comment, " +
            "request_review, get_issue, comment, ci_failures (failing checks of a PR), ci_log (tail of a failing job's log). " +
            "Every call asks the person first. repo defaults to the project's github.com remote.",
        objectSchema(
            listOf(
                "action" to enumProp("What to do", ACTIONS),
                "repo" to stringProp("owner/name (default: the project's GitHub remote)"),
                "number" to intProp("PR or issue number"),
                "title" to stringProp("create_pr: PR title"),
                "body" to stringProp("create_pr / reply_review_comment / comment: text (Markdown)"),
                "head" to stringProp("create_pr: branch with the changes (default: current branch)"),
                "base" to stringProp("create_pr: target branch (default: the repo's default branch)"),
                "draft" to boolProp("create_pr: open as draft"),
                "comment_id" to intProp("reply_review_comment: the review comment to answer"),
                "reviewers" to stringArrayProp("request_review: GitHub logins"),
                "job_id" to intProp("ci_log: the job id from ci_failures"),
            ),
            listOf("action"),
        ),
        ToolAccess.NETWORK,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val a = Args.parse(call.argumentsJson)
        val action = a?.str("action").orEmpty()
        val repo = a?.str("repo") ?: GitHubRepoRef.fromProject(context.hostWorkspace)?.slug ?: "?"
        val n = a?.int("number")?.let { " #$it" }.orEmpty()
        val (summary, detail) = when (action) {
            "create_pr" -> "Ouvrir une pull request sur GitHub" to "« ${a?.str("title").orEmpty()} » ${a?.str("head") ?: GitHubRepoRef.currentBranch(context.hostWorkspace) ?: ""} → ${a?.str("base") ?: "branche par défaut"}"
            "reply_review_comment" -> "Répondre à un commentaire de revue" to OutputClip.oneLine(a?.str("body").orEmpty(), 160)
            "comment" -> "Commenter sur GitHub" to OutputClip.oneLine(a?.str("body").orEmpty(), 160)
            "request_review" -> "Demander une revue" to (a?.strList("reviewers")?.joinToString(", ").orEmpty())
            else -> "Lire GitHub ($action)" to ""
        }
        return ApprovalPreview(
            kind = ApprovalKind.NETWORK,
            summary = summary,
            commandOrPath = "github $action $repo$n" + if (detail.isNotBlank()) "\n$detail" else "",
            canAlwaysAllow = false,
        )
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", EXPECTED)
        val action = a.str("action") ?: return badArgs(NAME, "action is missing", EXPECTED)
        if (action !in ACTIONS) return badArgs(NAME, "unknown action \"$action\"", EXPECTED)
        val repo = a.str("repo")?.let { GitHubRepoRef.parseSlug(it) ?: return badArgs(NAME, "repo must be owner/name", EXPECTED) }
            ?: GitHubRepoRef.fromProject(context.hostWorkspace)
            ?: return toolError(NAME, "this project has no github.com remote; pass repo as owner/name")
        val t = transport(context) ?: return toolError(NAME, "GitHub is not connected: sign in to GitHub or add a GitHub token in « Clés & moteurs »")
        val base = "/repos/${enc(repo.owner)}/${enc(repo.name)}"
        fun need(key: String): Int? = a.int(key)
        return when (action) {
            "create_pr" -> {
                val title = a.str("title")?.takeIf { it.isNotBlank() } ?: return badArgs(NAME, "title is missing", """{"action":"create_pr","title":"Fix login","body":"Closes #12"}""")
                val head = a.str("head") ?: GitHubRepoRef.currentBranch(context.hostWorkspace) ?: return badArgs(NAME, "head is missing (detached HEAD)", EXPECTED)
                val baseBranch = a.str("base") ?: defaultBranch(t, base) ?: return toolError(NAME, "could not read the repository's default branch; pass base")
                val body = JSONObject().put("title", title).put("head", head).put("base", baseBranch).put("body", a.str("body").orEmpty()).put("draft", a.bool("draft") == true)
                val r = t.request("POST", "$base/pulls", body.toString())
                if (!r.ok) return failure(r, "create the pull request")
                val o = JSONObject(r.body)
                ToolOutcome("created PR #${o.optInt("number")}: ${o.optString("html_url")}\n$head → $baseBranch (via ${t.via})", "PR #${o.optInt("number")} ouverte")
            }
            "get_pr" -> {
                val n = need("number") ?: return badArgs(NAME, "number is missing", """{"action":"get_pr","number":7}""")
                val r = t.request("GET", "$base/pulls/$n")
                if (!r.ok) return failure(r, "read PR #$n")
                val o = JSONObject(r.body)
                ToolOutcome(
                    "PR #$n ${o.optString("state")}${if (o.optBoolean("draft")) " (draft)" else ""}${if (o.optBoolean("merged")) " merged" else ""}: ${o.optString("title")}\n" +
                        "${o.optJSONObject("head")?.optString("ref")} → ${o.optJSONObject("base")?.optString("ref")}  head ${o.optJSONObject("head")?.optString("sha")?.take(12)}\n" +
                        "mergeable: ${o.optString("mergeable_state", "?")}  ${o.optString("html_url")}\n\n" + OutputClip.clip(o.optString("body"), 4_000),
                    "PR #$n lue",
                )
            }
            "list_review_comments" -> {
                val n = need("number") ?: return badArgs(NAME, "number is missing", """{"action":"list_review_comments","number":7}""")
                val r = t.request("GET", "$base/pulls/$n/comments?per_page=100")
                if (!r.ok) return failure(r, "read the review comments of PR #$n")
                val arr = JSONArray(r.body)
                val reviews = t.request("GET", "$base/pulls/$n/reviews?per_page=50").takeIf { it.ok }?.let { JSONArray(it.body) }
                val lines = ArrayList<String>()
                if (reviews != null) {
                    for (i in 0 until reviews.length()) {
                        val o = reviews.getJSONObject(i)
                        if (o.optString("body").isBlank() && o.optString("state") != "CHANGES_REQUESTED") continue
                        lines += "review by ${o.optJSONObject("user")?.optString("login")} ${o.optString("state")}: ${OutputClip.clip(o.optString("body"), 800)}"
                    }
                }
                for (i in 0 until arr.length()) {
                    val c = arr.getJSONObject(i)
                    val reply = if (c.has("in_reply_to_id")) " (reply to ${c.optLong("in_reply_to_id")})" else ""
                    val line = c.optInt("line", 0).takeIf { it > 0 } ?: c.optInt("original_line", 0)
                    lines += "comment ${c.optLong("id")}$reply by ${c.optJSONObject("user")?.optString("login")} on ${c.optString("path")}:$line\n  " +
                        OutputClip.clip(c.optString("body"), 1_200).replace("\n", "\n  ")
                }
                ToolOutcome(if (lines.isEmpty()) "no review comments on PR #$n" else lines.joinToString("\n"), "PR #$n : ${arr.length()} commentaires")
            }
            "reply_review_comment" -> {
                val n = need("number") ?: return badArgs(NAME, "number is missing", """{"action":"reply_review_comment","number":7,"comment_id":123,"body":"Fixed in abc123"}""")
                val id = a.long("comment_id") ?: return badArgs(NAME, "comment_id is missing", """{"action":"reply_review_comment","number":7,"comment_id":123,"body":"Fixed"}""")
                val text = a.str("body")?.takeIf { it.isNotBlank() } ?: return badArgs(NAME, "body is missing", """{"action":"reply_review_comment","number":7,"comment_id":123,"body":"Fixed"}""")
                val r = t.request("POST", "$base/pulls/$n/comments/$id/replies", JSONObject().put("body", text).toString())
                if (!r.ok) return failure(r, "reply to comment $id")
                ToolOutcome("replied to comment $id on PR #$n: ${JSONObject(r.body).optString("html_url")}", "réponse publiée sur #$n")
            }
            "comment" -> {
                val n = need("number") ?: return badArgs(NAME, "number is missing", """{"action":"comment","number":7,"body":"…"}""")
                val text = a.str("body")?.takeIf { it.isNotBlank() } ?: return badArgs(NAME, "body is missing", """{"action":"comment","number":7,"body":"…"}""")
                val r = t.request("POST", "$base/issues/$n/comments", JSONObject().put("body", text).toString())
                if (!r.ok) return failure(r, "comment on #$n")
                ToolOutcome("commented on #$n: ${JSONObject(r.body).optString("html_url")}", "commentaire publié sur #$n")
            }
            "request_review" -> {
                val n = need("number") ?: return badArgs(NAME, "number is missing", """{"action":"request_review","number":7,"reviewers":["octocat"]}""")
                val who = a.strList("reviewers")?.filter { it.isNotBlank() }.orEmpty()
                if (who.isEmpty()) return badArgs(NAME, "reviewers is empty", """{"action":"request_review","number":7,"reviewers":["octocat"]}""")
                val r = t.request("POST", "$base/pulls/$n/requested_reviewers", JSONObject().put("reviewers", JSONArray(who)).toString())
                if (!r.ok) return failure(r, "request a review on PR #$n")
                ToolOutcome("review requested from ${who.joinToString(", ")} on PR #$n", "revue demandée sur #$n")
            }
            "get_issue" -> {
                val n = need("number") ?: return badArgs(NAME, "number is missing", """{"action":"get_issue","number":12}""")
                val r = t.request("GET", "$base/issues/$n")
                if (!r.ok) return failure(r, "read issue #$n")
                val o = JSONObject(r.body)
                val labels = o.optJSONArray("labels")?.let { l -> (0 until l.length()).joinToString(", ") { l.getJSONObject(it).optString("name") } }.orEmpty()
                val comments = if (o.optInt("comments") > 0) t.request("GET", "$base/issues/$n/comments?per_page=30").takeIf { it.ok }?.let { c ->
                    val arr = JSONArray(c.body)
                    (0 until arr.length()).joinToString("\n") { i -> arr.getJSONObject(i).let { "— ${it.optJSONObject("user")?.optString("login")}: ${OutputClip.clip(it.optString("body"), 800)}" } }
                } else null
                ToolOutcome(
                    "issue #$n ${o.optString("state")}: ${o.optString("title")}" + (if (labels.isNotEmpty()) "  [$labels]" else "") + "\n" +
                        OutputClip.clip(o.optString("body"), 6_000) + (comments?.let { "\n\nComments:\n$it" } ?: "") +
                        "\n\nTo work on it: create a branch (e.g. outlaw/issue-$n), fix, commit, push, then create_pr with \"Closes #$n\" in the body.",
                    "issue #$n lue",
                )
            }
            "ci_failures" -> {
                val n = need("number") ?: return badArgs(NAME, "number is missing", """{"action":"ci_failures","number":7}""")
                val pr = t.request("GET", "$base/pulls/$n")
                if (!pr.ok) return failure(pr, "read PR #$n")
                val sha = JSONObject(pr.body).optJSONObject("head")?.optString("sha").orEmpty()
                if (sha.isEmpty()) return toolError(NAME, "PR #$n has no head commit")
                val r = t.request("GET", "$base/commits/$sha/check-runs?per_page=100")
                if (!r.ok) return failure(r, "read the checks of PR #$n")
                val runs = JSONObject(r.body).optJSONArray("check_runs") ?: JSONArray()
                val bad = (0 until runs.length()).map { runs.getJSONObject(it) }.filter { it.optString("conclusion") in FAILED }
                val pending = (0 until runs.length()).count { runs.getJSONObject(it).optString("status") != "completed" }
                if (bad.isEmpty()) return ToolOutcome("no failing check on PR #$n (head ${sha.take(12)}; ${runs.length()} checks, $pending still running)", "CI : rien en échec")
                ToolOutcome(
                    "failing checks on PR #$n (head ${sha.take(12)}):\n" + bad.joinToString("\n") { c ->
                        val out = c.optJSONObject("output")
                        "- ${c.optString("name")}: ${c.optString("conclusion")} (job_id ${c.optLong("id")})" +
                            (out?.optString("title")?.takeIf { it.isNotBlank() }?.let { "\n  $it" } ?: "") +
                            (out?.optString("summary")?.takeIf { it.isNotBlank() }?.let { "\n  " + OutputClip.clip(it, 600).replace("\n", "\n  ") } ?: "")
                    } + "\nRead a log with ci_log {\"job_id\": …}.",
                    "CI : ${bad.size} en échec",
                )
            }
            "ci_log" -> {
                val id = a.long("job_id") ?: return badArgs(NAME, "job_id is missing", """{"action":"ci_log","job_id":123456}""")
                val r = t.request("GET", "$base/actions/jobs/$id/logs")
                if (!r.ok) return failure(r, "read the log of job $id")
                ToolOutcome(failureExcerpt(r.body), "journal CI du job $id")
            }
            else -> badArgs(NAME, "unknown action \"$action\"", EXPECTED)
        }
    }

    private suspend fun defaultBranch(t: GitHubTransport, base: String): String? =
        t.request("GET", base).takeIf { it.ok }?.let { runCatching { JSONObject(it.body).optString("default_branch") }.getOrNull() }?.takeIf { it.isNotBlank() }

    private fun failure(r: GitHubResponse, what: String): ToolOutcome {
        val msg = runCatching { JSONObject(r.body).let { o -> o.optString("message") + (o.optJSONArray("errors")?.let { e -> " " + (0 until e.length()).joinToString("; ") { i -> e.optJSONObject(i)?.optString("message") ?: e.opt(i).toString() } } ?: "") } }
            .getOrDefault(r.body.take(300))
        val hint = when (r.status) {
            0 -> if (r.body.contains("not repeated")) "" else " (no network?)"
            401 -> " (the GitHub token is missing, wrong or expired: « Clés & moteurs »)"
            403 -> " (the token lacks the permission, or the rate limit is reached)"
            404 -> " (repository, PR or issue not found, or no access)"
            422 -> " (GitHub refused the content)"
            else -> ""
        }
        return toolError(NAME, "could not $what: HTTP ${r.status} ${HttpErrors.clean(msg).trim()}$hint")
    }

    companion object {
        const val NAME = "github"
        val ACTIONS = listOf("create_pr", "get_pr", "list_review_comments", "reply_review_comment", "comment", "request_review", "get_issue", "ci_failures", "ci_log")
        private val FAILED = setOf("failure", "timed_out", "cancelled", "action_required", "startup_failure")
        private const val EXPECTED = """{"action": "create_pr", "title": "Fix login", "body": "Closes #12"}"""

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        /** The useful part of a CI log: error lines with a little context, then the tail. */
        fun failureExcerpt(log: String, maxChars: Int = 6_000): String {
            val lines = log.replace("\r\n", "\n").lines().map { it.replace(Regex("^\\d{4}-\\d\\d-\\d\\dT[0-9:.]+Z "), "") }
            val err = Regex("(?i)(error|failed|failure|exception|fatal|✗|FAIL\\b)")
            val picked = sortedSetOf<Int>()
            lines.forEachIndexed { i, l -> if (err.containsMatchIn(l)) (maxOf(0, i - 2)..minOf(lines.lastIndex, i + 3)).forEach { picked += it } }
            val errorPart = picked.toList().takeLast(120).joinToString("\n") { lines[it] }
            val tail = lines.takeLast(40).joinToString("\n")
            return OutputClip.clip(if (errorPart.isBlank()) tail else "$errorPart\n…\n$tail", maxChars)
        }

        /**
         * The run's transport: `gh` when signed in inside the Linux env, else the token, else null. `gh auth status`
         * (up to 15 s) runs once per run, not on every call.
         */
        fun transportFor(
            exec: LinuxExec?,
            token: suspend () -> String?,
            baseUrl: String = "https://api.github.com",
            signedIn: suspend (LinuxExec, ExecDir) -> Boolean = { e, d -> GhCliTransport.signedIn(e, d) },
        ): suspend (ToolContext) -> GitHubTransport? {
            val ghByRun = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
            return { ctx ->
                val dir = ExecDir(ctx.hostWorkspace, ctx.guestWorkspace)
                val ghExec = exec?.takeIf { e -> ghByRun[ctx.runId] ?: signedIn(e, dir).also { if (ghByRun.size > 64) ghByRun.clear(); ghByRun[ctx.runId] = it } }
                when {
                    ghExec != null -> GhCliTransport(ghExec, dir)
                    !token().isNullOrBlank() -> RestGitHubTransport(token, baseUrl)
                    else -> null
                }
            }
        }
    }
}
