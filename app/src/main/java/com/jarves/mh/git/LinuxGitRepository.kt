package com.jarves.mh.git

import com.jarves.mh.tools.GitBranch
import com.jarves.mh.tools.GitCommit
import com.jarves.mh.tools.GitPanelState
import com.jarves.mh.tools.GitRepository
import com.jarves.mh.tools.GitStatus
import com.jarves.mh.tools.GitSyncEvent
import com.jarves.mh.tools.GitSyncOp
import com.jarves.mh.tools.ToolError
import com.jarves.mh.tools.ToolErrorKind
import com.jarves.mh.tools.ToolResult
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecOutput
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.LinuxExec
import com.jarves.mh.tools.impl.runSplit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.update

/**
 * [GitRepository] for one project, running git inside the Linux environment (LC_ALL=C so errors are
 * classified by [GitParsing.classify]; never prompts). Status is one spawn (status + both numstats +
 * remotes), since every PRoot spawn costs on a low-end phone.
 *
 * @param identity name and email for commits when git has none configured (from the signed-in account).
 */
class LinuxGitRepository(
    private val exec: LinuxExec,
    private val dir: ExecDir,
    private val identity: () -> Pair<String, String>? = { null },
    private val ghPath: String? = null,
) : GitRepository {
    private val _state = MutableStateFlow(GitPanelState())
    override val state: StateFlow<GitPanelState> = _state.asStateFlow()

    private val env = mapOf("LC_ALL" to "C", "LANG" to "C", "GIT_TERMINAL_PROMPT" to "0", "GIT_OPTIONAL_LOCKS" to "0")

    private fun gitArgs(vararg args: String): List<String> = buildList {
        add("git")
        addAll(listOf("-c", "core.quotepath=false", "-c", "color.ui=false"))
        // GitHub over https uses the gh login the app already has, when gh is installed.
        ghPath?.let { addAll(listOf("-c", "credential.https://github.com.helper=", "-c", "credential.https://github.com.helper=!$it auth git-credential")) }
        addAll(args)
    }

    private suspend fun git(vararg args: String, timeoutMs: Long = 60_000): ExecResult =
        exec.runSplit(gitArgs(*args), dir, env, timeoutMs)

    private fun <T> tooLong(): ToolResult<T> {
        // Code critic r3 S3: the detail is the marker the error note shows in the person's language (tool_output_too_long).
        val err = ToolError(ToolErrorKind.OTHER, ExecOutput.TOO_LONG_SUMMARY, detail = ExecOutput.TOO_LONG_SUMMARY)
        _state.update { it.copy(loading = false, error = err) }
        return ToolResult.Err(err)
    }

    private fun <T> fail(r: ExecResult): ToolResult<T> {
        // C1 (code critic r2 N-S3): output read head+tail (or cut at the guest cap) must never reach a parser spliced.
        // Code critic r3 S3: that is « too long » only when the cut is the whole story (stopped at the cap, or a command
        // that succeeded). A command that failed keeps its reason: stderr comes first and bounded, so it survives the cut,
        // and it alone is classified (never the spliced stdout).
        if (r.outputTooLong || (r.truncated && r.exitCode == 0 && !r.timedOut)) return tooLong()
        val err = GitParsing.classify(if (r.truncated) r.stderr else r.stderr + "\n" + r.output, r.exitCode, r.timedOut)
        _state.update { it.copy(loading = false, error = err) }
        return ToolResult.Err(err)
    }

    private fun <T> unavailable(): ToolResult<T> {
        val err = ToolError(ToolErrorKind.RUNTIME_UNAVAILABLE)
        _state.update { it.copy(loading = false, error = err) }
        return ToolResult.Err(err)
    }

    override suspend fun status(): ToolResult<GitStatus> {
        if (!exec.available()) return unavailable()
        _state.update { it.copy(loading = true) }
        val q = gitArgs().joinToString(" ") { shellQuote(it) }
        val script = "$q status --porcelain=v2 --branch -z --untracked-files=all || exit \$?; printf '\\035'; " +
            "$q diff --numstat -z; printf '\\035'; $q diff --cached --numstat -z 2>/dev/null; printf '\\035'; $q remote"
        val r = exec.runSplit(listOf("sh", "-c", script), dir, env)
        if (r.exitCode != 0 || r.timedOut || r.truncated) return fail(r)
        val parts = r.output.split('\u001d')
        val status = GitParsing.parseStatus(
            parts[0],
            unstagedStats = GitParsing.parseNumStat(parts.getOrElse(1) { "" }),
            stagedStats = GitParsing.parseNumStat(parts.getOrElse(2) { "" }),
            hasRemote = parts.getOrElse(3) { "" }.isNotBlank(),
        )
        _state.update { it.copy(loading = false, status = status, error = null) }
        return ToolResult.Ok(status)
    }

    override suspend fun diff(path: String, staged: Boolean): ToolResult<String> {
        if (!exec.available()) return unavailable()
        val r = if (staged) git("diff", "--cached", "--", path) else git("diff", "--", path)
        if (r.exitCode != 0) return fail(r)
        if (r.output.isNotBlank() || staged) return ToolResult.Ok(r.output)
        // Untracked file: diff against nothing (exit 1 = "there are differences").
        val n = git("diff", "--no-index", "--", "/dev/null", path)
        return if (n.exitCode == 0 || n.exitCode == 1) ToolResult.Ok(n.output) else fail(n)
    }

    override suspend fun stage(paths: List<String>): ToolResult<GitStatus> {
        if (!exec.available()) return unavailable()
        if (paths.isEmpty()) return status()
        val r = git("add", "-A", "--", *paths.toTypedArray())
        return if (r.exitCode != 0) fail(r) else status()
    }

    override suspend fun unstage(paths: List<String>): ToolResult<GitStatus> {
        if (!exec.available()) return unavailable()
        if (paths.isEmpty()) return status()
        var r = git("restore", "--staged", "--", *paths.toTypedArray())
        // No commit yet: there is no HEAD to restore from.
        if (r.exitCode != 0) r = git("rm", "--cached", "-r", "-q", "--", *paths.toTypedArray())
        return if (r.exitCode != 0) fail(r) else status()
    }

    override suspend fun commit(message: String): ToolResult<GitCommit> {
        if (!exec.available()) return unavailable()
        if (message.isBlank()) return ToolResult.Err(ToolError(ToolErrorKind.INVALID_INPUT, "message"))
        val who = buildList {
            val configured = git("config", "user.email").output.isNotBlank()
            if (!configured) identity()?.let { (name, email) -> addAll(listOf("-c", "user.name=$name", "-c", "user.email=$email")) }
        }
        val r = git(*(who + listOf("commit", "-m", message.trim())).toTypedArray())
        if (r.exitCode != 0) {
            val text = r.stderr + r.output
            if ("Please tell me who you are" in text || "empty ident" in text) {
                return ToolResult.Err(ToolError(ToolErrorKind.INVALID_INPUT, "identity", text.takeLast(400)))
                    .also { e -> _state.update { it.copy(error = e.error) } }
            }
            return fail(r)
        }
        val head = log(1)
        status()
        return (head as? ToolResult.Ok)?.value?.firstOrNull()?.let { ToolResult.Ok(it) }
            ?: ToolResult.Err(ToolError(ToolErrorKind.OTHER, "commit not found"))
    }

    override suspend fun log(limit: Int): ToolResult<List<GitCommit>> {
        if (!exec.available()) return unavailable()
        val r = git("log", "-n", limit.coerceIn(1, 500).toString(), "--format=${GitParsing.LOG_FORMAT}")
        if (r.exitCode != 0) {
            val text = r.stderr + r.output
            if ("does not have any commits" in text || "bad default revision" in text) {
                _state.update { it.copy(history = emptyList()) }
                return ToolResult.Ok(emptyList())
            }
            return fail(r)
        }
        if (r.truncated) return tooLong()
        val list = GitParsing.parseLog(r.output)
        if (limit > 1) _state.update { it.copy(history = list) }
        return ToolResult.Ok(list)
    }

    override suspend fun branches(): ToolResult<List<GitBranch>> {
        if (!exec.available()) return unavailable()
        val r = git("for-each-ref", "--format=%(HEAD)%09%(refname)", "refs/heads", "refs/remotes")
        return if (r.exitCode != 0 || r.truncated) fail(r) else ToolResult.Ok(GitParsing.parseBranches(r.output))
    }

    override suspend fun checkout(branch: String): ToolResult<GitStatus> {
        if (!exec.available()) return unavailable()
        val all = (branches() as? ToolResult.Ok)?.value.orEmpty()
        val remote = all.firstOrNull { it.remote && it.name == branch }
        val localName = remote?.name?.substringAfter('/')
        val r = when {
            remote != null && all.none { !it.remote && it.name == localName } -> git("checkout", "--track", branch)
            remote != null -> git("checkout", localName!!)
            else -> git("checkout", branch)
        }
        return if (r.exitCode != 0) fail(r) else status()
    }

    override fun pull(): Flow<GitSyncEvent> = sync(GitSyncOp.PULL)

    override fun push(): Flow<GitSyncEvent> = sync(GitSyncOp.PUSH)

    private fun sync(op: GitSyncOp): Flow<GitSyncEvent> = channelFlow {
        fun progress(p: GitSyncEvent.Progress) { _state.update { it.copy(sync = p, error = null) }; trySend(p) }
        if (!exec.available()) {
            send(GitSyncEvent.Failed(op, ToolError(ToolErrorKind.RUNTIME_UNAVAILABLE)))
            return@channelFlow
        }
        progress(GitSyncEvent.Progress(op, "start", null))
        val current = (status() as? ToolResult.Ok)?.value
        val args = when {
            current != null && !current.hasRemote -> null
            op == GitSyncOp.PULL -> gitArgs("pull", "--progress", "--no-rebase", "--no-edit")
            current?.upstream == null && current?.branch != null -> {
                val remote = git("remote").output.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "origin"
                gitArgs("push", "--progress", "-u", remote, "HEAD")
            }
            else -> gitArgs("push", "--progress")
        }
        if (args == null) {
            val err = ToolError(ToolErrorKind.GIT_NO_REMOTE)
            _state.update { it.copy(sync = null, error = err) }
            send(GitSyncEvent.Failed(op, err))
            return@channelFlow
        }
        val buffer = StringBuilder()
        val r = exec.run(args, dir, env, timeoutMs = SYNC_TIMEOUT_MS, onOutput = { chunk ->
            buffer.append(chunk)
            chunk.split('\r', '\n').forEach { line ->
                GitParsing.parseProgress(line)?.let { (phase, pct) -> progress(GitSyncEvent.Progress(op, phase, pct)) }
            }
        })
        if (r.exitCode != 0 || r.timedOut) {
            val err = GitParsing.classify(r.output, r.exitCode, r.timedOut)
            _state.update { it.copy(sync = null, error = err) }
            send(GitSyncEvent.Failed(op, err))
        } else {
            val after = (status() as? ToolResult.Ok)?.value ?: current ?: GitStatus(branch = null)
            log(30)
            _state.update { it.copy(sync = null) }
            send(GitSyncEvent.Done(op, after))
        }
    }

    override fun dismissError() { _state.update { it.copy(error = null) } }

    companion object {
        const val SYNC_TIMEOUT_MS = 10 * 60_000L
        fun shellQuote(s: String): String = if (s.matches(Regex("[A-Za-z0-9_./=:@+-]+"))) s else "'" + s.replace("'", "'\\''") + "'"
    }
}
