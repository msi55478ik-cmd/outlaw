package com.jarves.mh.outlaw.tool

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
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

/**
 * git, split by effect so each tool's declared access is exact (the gate reads ToolSpec.access):
 * - git_inspect: status / diff / log / show / branches — READ (runs in every mode, Plan included);
 * - git_commit: stage + commit — EXEC, blocked by [SecretScan] when the staged diff carries a secret (HARNESS_ALL 41);
 * - git_push: NETWORK (asks in every mode), blocked by the secret scan over the commits being pushed; never forced;
 * - git_history: reset --hard / rebase / discard / force-push / delete branch — DESTRUCTIVE, no « Toujours ».
 * All run through [LinuxExec] in the project folder, with the same scrubbed env as the shell.
 */
abstract class GitToolBase(protected val exec: LinuxExec) : Tool {
    protected suspend fun git(context: ToolContext, vararg args: String, timeoutMs: Long = 60_000): com.jarves.mh.tools.impl.ExecResult =
        exec.run(listOf("git", "-c", "core.quotepath=off", "-c", "color.ui=never", "-c", "core.fsmonitor=") + args, ExecDir(context.hostWorkspace, context.guestWorkspace), ShellTool.SCRUB_ENV + mapOf("GIT_TERMINAL_PROMPT" to "0", "GIT_PAGER" to "cat"), timeoutMs = timeoutMs)

    protected fun outcome(label: String, r: com.jarves.mh.tools.impl.ExecResult, max: Int = OutputClip.DEFAULT_MAX_CHARS): ToolOutcome = ToolOutcome(
        content = OutputClip.clip(r.output.trimEnd().ifEmpty { "(no output)" }, max) + if (r.ok) "" else "\n[exit code ${r.exitCode}]",
        summary = "$label${if (r.ok) "" else " (échec)"}",
        isError = !r.ok,
    )

    protected fun unavailable(): ToolOutcome? = if (!exec.available()) toolError(spec.name, "the Linux environment is not installed") else null
}

class GitInspectTool(exec: LinuxExec) : GitToolBase(exec) {
    override val spec = ToolSpec(
        name = NAME,
        description = "Read the git state: action status | diff (staged?, path?) | log (max?, path?) | show (target) | branches.",
        parametersSchema = objectSchema(
            listOf(
                "action" to enumProp("What to read", listOf("status", "diff", "log", "show", "branches")),
                "path" to stringProp("Limit to this path"),
                "staged" to boolProp("diff: staged changes"),
                "target" to stringProp("show: a commit, tag or branch"),
                "max" to intProp("log: how many commits (default 20)"),
            ),
            listOf("action"),
        ),
        access = ToolAccess.READ,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, "git", call.argumentsJson)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        unavailable()?.let { return it }
        val args = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", EXPECTED)
        val path = args.str("path")?.takeIf { it.isNotBlank() }
        val tail = if (path != null) arrayOf("--", path) else emptyArray()
        return when (args.str("action")) {
            "status" -> outcome("git status", git(context, "status", "--short", "--branch"))
            "diff" -> outcome("git diff", git(context, "diff", *(if (args.bool("staged") == true) arrayOf("--cached") else emptyArray()), "--stat", "--patch", *tail), 30_000)
            "log" -> outcome("git log", git(context, "log", "--oneline", "--decorate", "-n", (args.int("max") ?: 20).coerceIn(1, 200).toString(), *tail))
            "show" -> {
                val target = args.str("target")?.takeIf { it.isNotBlank() && !it.startsWith("-") } ?: "HEAD"
                outcome("git show $target", git(context, "show", "--stat", "--patch", target, *tail), 30_000)
            }
            "branches" -> outcome("git branches", git(context, "branch", "-vv", "--all"))
            else -> badArgs(NAME, "unknown action", EXPECTED)
        }
    }

    companion object {
        const val NAME = "git_inspect"
        private const val EXPECTED = """{"action": "status"} | {"action": "diff", "staged": true} | {"action": "log", "max": 10}"""
    }
}

class GitCommitTool(exec: LinuxExec) : GitToolBase(exec) {
    override val spec = ToolSpec(
        name = NAME,
        description = "Stage and commit. paths: files to stage (default: every change). Blocked if a key or password is in the diff.",
        parametersSchema = objectSchema(listOf("message" to stringProp("Commit message"), "paths" to stringArrayProp("Files to stage (default all)")), listOf("message")),
        access = ToolAccess.EXEC,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val args = Args.parse(call.argumentsJson)
        val paths = args?.strList("paths").orEmpty()
        return ApprovalPreview(
            ApprovalKind.COMMAND,
            "Commit : ${OutputClip.oneLine(args?.str("message").orEmpty(), 80)}",
            "git commit" + if (paths.isEmpty()) " -a (tout)" else " " + paths.joinToString(" "),
        )
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        unavailable()?.let { return it }
        val args = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", EXPECTED)
        val message = args.str("message")?.takeIf { it.isNotBlank() } ?: return badArgs(NAME, "message is missing", EXPECTED)
        val paths = args.strList("paths").orEmpty().filter { it.isNotBlank() && !it.startsWith("-") }
        val add = if (paths.isEmpty()) git(context, "add", "-A") else git(context, "add", "--", *paths.toTypedArray())
        if (!add.ok) return outcome("git add", add)
        val staged = git(context, "diff", "--cached", "--no-color", "--unified=0", timeoutMs = 60_000)
        val findings = SecretScan.scanDiff(staged.output)
        if (findings.isNotEmpty()) {
            git(context, "reset", "-q") // unstage only; the working tree is untouched
            return ToolOutcome(
                content = "refused: the commit would include secrets; nothing was committed (files left unstaged):\n" + SecretScan.report(findings) +
                    "\nMove the value to an untracked file (and .gitignore it) or mark the line with '${SecretScan.ALLOW_MARKER}' if it is not a secret.",
                summary = "commit bloqué : secret détecté",
                isError = true,
            )
        }
        val r = git(context, "commit", "-m", message)
        return outcome("git commit", r)
    }

    companion object {
        const val NAME = "git_commit"
        private const val EXPECTED = """{"message": "fix: …", "paths": ["src/A.kt"]}"""
    }
}

class GitPushTool(exec: LinuxExec) : GitToolBase(exec) {
    override val spec = ToolSpec(
        name = NAME,
        description = "Push the current branch (never forced). The person is always asked. Blocked if a pushed commit carries a secret.",
        parametersSchema = objectSchema(listOf("remote" to stringProp("Remote (default origin)"), "branch" to stringProp("Branch (default: current)"), "set_upstream" to boolProp("Set upstream"))),
        access = ToolAccess.NETWORK,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val a = Args.parse(call.argumentsJson)
        return ApprovalPreview(ApprovalKind.NETWORK, "Envoyer sur ${a?.str("remote") ?: "origin"}", "git push ${a?.str("remote") ?: "origin"} ${a?.str("branch").orEmpty()}".trim(), canAlwaysAllow = false)
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        unavailable()?.let { return it }
        val args = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", """{"remote": "origin"}""")
        val remote = args.str("remote")?.takeIf { it.isNotBlank() && !it.startsWith("-") } ?: "origin"
        val branch = args.str("branch")?.takeIf { it.isNotBlank() && !it.startsWith("-") }
            ?: git(context, "rev-parse", "--abbrev-ref", "HEAD").output.trim().ifEmpty { return toolError(NAME, "no current branch") }
        // SHOULD 3: the card says "never forced" — no `+branch` / `src:dst` refspec, and only a configured remote NAME (no URL).
        if (branch.any { it == '+' || it == ':' || it.isWhitespace() || it == '*' }) {
            return toolError(NAME, "branch must be a plain branch name (no '+', ':' or '*'); forced pushes go through git_history")
        }
        val remotes = git(context, "remote").output.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (remote !in remotes) return toolError(NAME, "unknown remote '$remote' (configured: ${remotes.joinToString().ifEmpty { "none" }})")
        // What would be pushed: commits not on the remote branch yet (whole history when it does not exist there).
        val upstream = git(context, "rev-parse", "--verify", "--quiet", "refs/remotes/$remote/$branch")
        val range = if (upstream.ok) "refs/remotes/$remote/$branch..$branch" else branch
        val patch = git(context, "log", "-p", "--no-color", "--unified=0", "--format=commit %H", "-n", "200", range, timeoutMs = 60_000)
        val findings = SecretScan.scanDiff(patch.output)
        if (findings.isNotEmpty()) {
            return ToolOutcome(
                content = "refused: a commit to push carries secrets; nothing was pushed:\n" + SecretScan.report(findings) +
                    "\nRewrite those commits (the person must approve git_history) before pushing.",
                summary = "push bloqué : secret détecté",
                isError = true,
            )
        }
        val argv = buildList {
            add("push")
            if (args.bool("set_upstream") == true || !upstream.ok) add("--set-upstream")
            add(remote)
            add(branch)
        }
        return outcome("git push $remote $branch", git(context, *argv.toTypedArray(), timeoutMs = 300_000))
    }

    companion object { const val NAME = "git_push" }
}

class GitHistoryTool(exec: LinuxExec) : GitToolBase(exec) {
    override val spec = ToolSpec(
        name = NAME,
        description = "Rewrite or discard history (the person is always asked, no « always »): reset_hard <target>, rebase <onto>, " +
            "discard <path> (drop uncommitted changes), delete_branch <name>, force_push <branch> (with lease).",
        parametersSchema = objectSchema(
            listOf(
                "action" to enumProp("Operation", listOf("reset_hard", "rebase", "discard", "delete_branch", "force_push")),
                "target" to stringProp("Commit, branch or path the action applies to"),
                "remote" to stringProp("force_push: remote (default origin)"),
            ),
            listOf("action", "target"),
        ),
        access = ToolAccess.DESTRUCTIVE,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val a = Args.parse(call.argumentsJson)
        return ApprovalPreview(ApprovalKind.COMMAND, "Réécrire l’historique : ${a?.str("action")}", argv(a)?.joinToString(" ", prefix = "git ") ?: call.argumentsJson, canAlwaysAllow = false)
    }

    private fun argv(a: Args?): List<String>? {
        if (a == null) return null
        val target = a.str("target")?.takeIf { it.isNotBlank() && !it.startsWith("-") } ?: return null
        return when (a.str("action")) {
            "reset_hard" -> listOf("reset", "--hard", target)
            "rebase" -> listOf("rebase", target)
            "discard" -> listOf("checkout", "--", target)
            "delete_branch" -> listOf("branch", "-D", target)
            "force_push" -> listOf("push", "--force-with-lease", a.str("remote")?.takeIf { it.isNotBlank() && !it.startsWith("-") } ?: "origin", target)
            else -> null
        }
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        unavailable()?.let { return it }
        val a = Args.parse(call.argumentsJson)
        val argv = argv(a) ?: return badArgs(NAME, "action and target are required", """{"action": "reset_hard", "target": "HEAD~1"}""")
        return outcome("git ${argv.first()}", git(context, *argv.toTypedArray(), timeoutMs = 300_000))
    }

    companion object { const val NAME = "git_history" }
}
