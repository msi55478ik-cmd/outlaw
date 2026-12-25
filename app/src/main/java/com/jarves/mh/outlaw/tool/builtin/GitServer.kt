package com.jarves.mh.outlaw.tool.builtin


import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.OutputClip
import com.jarves.mh.outlaw.tool.ShellTool
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.intProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringArrayProp
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.LinuxExec

/**
 * Built-in « Git »: the git of the PRoot Linux (same [LinuxExec], scrubbed env and flags as the native git tools), in
 * the project folder. status/log/diff/show are READ; add/commit/branch/checkout/reset (unstage) ask (EXEC, checkout
 * and reset DESTRUCTIVE: no « Toujours »). Revisions and branch names are validated: never an option (`-…`), files after `--`.
 */
object GitServer {
    const val ID = "git"
    private val REF = Regex("^[A-Za-z0-9._/@~^{}:-]{1,200}$")

    /** A revision/branch the person or the model typed: refused when it could be read as an option. */
    fun safeRef(ref: String?): Boolean = ref != null && !ref.startsWith("-") && REF.matches(ref) && ".." !in ref.removePrefix("HEAD")

    fun tools(exec: LinuxExec): List<Tool> = listOf(
        Read(exec, "git_status", "Working tree status.", objectSchema(emptyList())) { _ -> listOf("status", "--short", "--branch") },
        Read(exec, "git_log", "Recent commits (max_count, default 10).", objectSchema(listOf("max_count" to intProp("Default 10")))) { a -> listOf("log", "--oneline", "--decorate", "-n", ((a?.int("max_count") ?: 10).coerceIn(1, 100)).toString()) },
        Read(exec, "git_diff_unstaged", "Diff of unstaged changes.", objectSchema(emptyList())) { _ -> listOf("diff", "--no-ext-diff", "--no-textconv") },
        Read(exec, "git_diff_staged", "Diff of staged changes.", objectSchema(emptyList())) { _ -> listOf("diff", "--cached", "--no-ext-diff", "--no-textconv") },
        Read(exec, "git_diff", "Diff between the working tree and a target revision.", objectSchema(listOf("target" to stringProp("Revision, e.g. main")), listOf("target"))) { a -> a?.str("target")?.takeIf(::safeRef)?.let { listOf("diff", "--no-ext-diff", "--no-textconv", it, "--") } },
        Read(exec, "git_show", "Show one commit.", objectSchema(listOf("revision" to stringProp("Revision")), listOf("revision"))) { a -> a?.str("revision")?.takeIf(::safeRef)?.let { listOf("show", "--stat", "--patch", "--no-ext-diff", "--no-textconv", it, "--") } },
        Write(exec, "git_add", "Stage files.", objectSchema(listOf("files" to stringArrayProp("Paths")), listOf("files")), ToolAccess.EXEC) { a -> a?.strList("files")?.takeIf { it.isNotEmpty() }?.let { listOf("add", "--") + it } },
        Write(exec, "git_commit", "Commit the staged changes.", objectSchema(listOf("message" to stringProp("Commit message")), listOf("message")), ToolAccess.EXEC) { a -> a?.str("message")?.takeIf { it.isNotBlank() }?.let { listOf("commit", "-m", it) } },
        Write(exec, "git_create_branch", "Create a branch (from base_branch or HEAD).", objectSchema(listOf("branch_name" to stringProp("New branch"), "base_branch" to stringProp("Base")), listOf("branch_name")), ToolAccess.EXEC) { a ->
            val b = a?.str("branch_name")?.takeIf(::safeRef) ?: return@Write null
            val base = a.str("base_branch")
            if (base != null && !safeRef(base)) null else listOf("branch", b) + listOfNotNull(base)
        },
        Write(exec, "git_checkout", "Switch branch.", objectSchema(listOf("branch_name" to stringProp("Branch")), listOf("branch_name")), ToolAccess.DESTRUCTIVE) { a -> a?.str("branch_name")?.takeIf(::safeRef)?.let { listOf("checkout", it, "--") } },
        Write(exec, "git_reset", "Unstage everything (keeps the changes in the files).", objectSchema(emptyList()), ToolAccess.DESTRUCTIVE) { _ -> listOf("reset", "--mixed", "-q") },
    )

    private suspend fun git(exec: LinuxExec, context: ToolContext, args: List<String>) =
        exec.run(listOf("git", "-c", "core.quotepath=off", "-c", "color.ui=never", "-c", "core.fsmonitor=") + args, ExecDir(context.hostWorkspace, context.guestWorkspace), ShellTool.SCRUB_ENV + mapOf("GIT_TERMINAL_PROMPT" to "0", "GIT_PAGER" to "cat"), timeoutMs = 60_000)

    open class Read(
        private val exec: LinuxExec,
        name: String,
        description: String,
        schema: String,
        access: ToolAccess = ToolAccess.READ,
        val argv: (com.jarves.mh.outlaw.tool.fs.Args?) -> List<String>?,
    ) : BuiltinTool(ID, name, description, schema, access) {
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            if (!exec.available()) return err("the Linux environment is not installed")
            val cmd = argv(args(call)) ?: return bad("missing or invalid argument (a revision/branch may not start with '-')", spec.parametersSchema)
            val r = git(exec, context, cmd)
            return ToolOutcome(
                OutputClip.clip(r.output.trimEnd().ifEmpty { "(no output)" }, OutputClip.DEFAULT_MAX_CHARS) + if (r.ok) "" else "\n[exit code ${r.exitCode}]",
                "git ${cmd.first()}${if (r.ok) "" else " (échec)"}",
                isError = !r.ok,
            )
        }
    }

    class Write(exec: LinuxExec, name: String, description: String, schema: String, access: ToolAccess, argv: (com.jarves.mh.outlaw.tool.fs.Args?) -> List<String>?) :
        Read(exec, name, description, schema, access, argv) {
        override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
            val line = argv(args(call))?.joinToString(" ") { if (it.any(Char::isWhitespace)) "'$it'" else it }
            return ApprovalPreview(ApprovalKind.COMMAND, "Git · ${tool.removePrefix("git_")}", "git ${line ?: "(invalid)"}", canAlwaysAllow = spec.access != ToolAccess.DESTRUCTIVE)
        }
    }
}
