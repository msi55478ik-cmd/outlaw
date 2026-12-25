package com.jarves.mh.git

import com.jarves.mh.tools.GitBranch
import com.jarves.mh.tools.GitCommit
import com.jarves.mh.tools.GitFileChange
import com.jarves.mh.tools.GitFileStatus
import com.jarves.mh.tools.GitStatus
import com.jarves.mh.tools.ToolError
import com.jarves.mh.tools.ToolErrorKind

/** Pure parsers for git's machine output (run with LC_ALL=C). Unit-tested on fixtures and real git. */
object GitParsing {
    const val FIELD = '\u001f'
    const val RECORD = '\u001e'
    const val LOG_FORMAT = "%H%x1f%s%x1f%an%x1f%ct%x1e"

    data class NumStat(val additions: Int?, val deletions: Int?)

    /** `git status --porcelain=v2 --branch -z`. A file changed both in the index and the tree gives two entries. */
    fun parseStatus(z: String, unstagedStats: Map<String, NumStat> = emptyMap(), stagedStats: Map<String, NumStat> = emptyMap(), hasRemote: Boolean = true): GitStatus {
        var head: String? = null
        var oid: String? = null
        var upstream: String? = null
        var ahead = 0
        var behind = 0
        val files = ArrayList<GitFileChange>()
        val parts = z.split('\u0000')
        var i = 0
        while (i < parts.size) {
            val line = parts[i]
            i++
            if (line.isEmpty()) continue
            when {
                line.startsWith("# branch.oid ") -> oid = line.removePrefix("# branch.oid ").trim()
                line.startsWith("# branch.head ") -> head = line.removePrefix("# branch.head ").trim()
                line.startsWith("# branch.upstream ") -> upstream = line.removePrefix("# branch.upstream ").trim()
                line.startsWith("# branch.ab ") -> {
                    val ab = line.removePrefix("# branch.ab ").trim().split(' ')
                    ahead = ab.getOrNull(0)?.removePrefix("+")?.toIntOrNull() ?: 0
                    behind = ab.getOrNull(1)?.removePrefix("-")?.toIntOrNull() ?: 0
                }
                line.startsWith("1 ") -> {
                    val f = line.split(' ', limit = 9)
                    if (f.size == 9) addEntries(files, f[1], f[8], null, unstagedStats, stagedStats)
                }
                line.startsWith("2 ") -> {
                    val f = line.split(' ', limit = 10)
                    val orig = parts.getOrNull(i)
                    i++
                    if (f.size == 10) addEntries(files, f[1], f[9], orig, unstagedStats, stagedStats)
                }
                line.startsWith("u ") -> {
                    val f = line.split(' ', limit = 11)
                    if (f.size == 11) files += GitFileChange(f[10], GitFileStatus.CONFLICTED, staged = false)
                }
                line.startsWith("? ") -> {
                    val path = line.removePrefix("? ")
                    files += GitFileChange(path, GitFileStatus.UNTRACKED, staged = false)
                }
            }
        }
        val detached = head == "(detached)"
        return GitStatus(
            branch = if (detached) null else head,
            upstream = upstream,
            ahead = ahead,
            behind = behind,
            files = files,
            hasRemote = hasRemote,
            detachedAt = if (detached) oid?.take(7) else null,
            conflicted = files.any { it.status == GitFileStatus.CONFLICTED },
        )
    }

    private fun addEntries(out: MutableList<GitFileChange>, xy: String, path: String, orig: String?, unstaged: Map<String, NumStat>, staged: Map<String, NumStat>) {
        val x = xy.getOrElse(0) { '.' }
        val y = xy.getOrElse(1) { '.' }
        statusOf(x)?.let { s ->
            val n = staged[path]
            out += GitFileChange(path, s, staged = true, oldPath = orig.takeIf { s == GitFileStatus.RENAMED }, additions = n?.additions, deletions = n?.deletions)
        }
        statusOf(y)?.let { s ->
            val n = unstaged[path]
            out += GitFileChange(path, s, staged = false, oldPath = orig.takeIf { s == GitFileStatus.RENAMED }, additions = n?.additions, deletions = n?.deletions)
        }
    }

    private fun statusOf(c: Char): GitFileStatus? = when (c) {
        'M', 'T' -> GitFileStatus.MODIFIED
        'A', 'C' -> GitFileStatus.ADDED
        'D' -> GitFileStatus.DELETED
        'R' -> GitFileStatus.RENAMED
        'U' -> GitFileStatus.CONFLICTED
        else -> null
    }

    /** `git diff --numstat -z`: "a\td\tpath\0", renames "a\td\t\0old\0new\0", binary "-\t-". Keyed by new path. */
    fun parseNumStat(z: String): Map<String, NumStat> {
        val out = HashMap<String, NumStat>()
        val parts = z.split('\u0000')
        var i = 0
        while (i < parts.size) {
            val p = parts[i]
            i++
            if (p.isBlank()) continue
            val f = p.split('\t', limit = 3)
            if (f.size < 3) continue
            val stat = NumStat(f[0].toIntOrNull(), f[1].toIntOrNull())
            if (f[2].isEmpty()) {
                val newPath = parts.getOrNull(i + 1)
                i += 2
                if (newPath != null) out[newPath] = stat
            } else out[f[2]] = stat
        }
        return out
    }

    fun parseLog(text: String): List<GitCommit> = text.split(RECORD).mapNotNull { rec ->
        val f = rec.trim('\n', '\r', ' ').split(FIELD)
        if (f.size < 4 || f[0].length < 7) null
        else GitCommit(hash = f[0], subject = f[1], author = f[2], timeMillis = (f[3].trim().toLongOrNull() ?: 0L) * 1000L)
    }

    /** `git for-each-ref --format=%(HEAD)%09%(refname) refs/heads refs/remotes`. */
    fun parseBranches(text: String): List<GitBranch> = text.lines().mapNotNull { line ->
        val f = line.split('\t', limit = 2)
        if (f.size < 2) return@mapNotNull null
        val ref = f[1].trim()
        when {
            ref.startsWith("refs/heads/") -> GitBranch(ref.removePrefix("refs/heads/"), current = f[0].trim() == "*")
            ref.startsWith("refs/remotes/") && !ref.endsWith("/HEAD") -> GitBranch(ref.removePrefix("refs/remotes/"), current = false, remote = true)
            else -> null
        }
    }

    private val PROGRESS = Regex("""^(?:remote:\s*)?([A-Za-z][A-Za-z ]+?):\s+(\d{1,3})%""")

    /** One progress line of `--progress` output ("Receiving objects:  45% (9/20)") → phase and percent. */
    fun parseProgress(line: String): Pair<String, Int>? =
        PROGRESS.find(line.trim())?.let { m -> m.groupValues[1].trim() to m.groupValues[2].toInt().coerceIn(0, 100) }

    /** git's English stderr (LC_ALL=C) → a typed error. Order matters: auth before network. */
    fun classify(output: String, exitCode: Int, timedOut: Boolean = false): ToolError {
        val o = output
        val tail = o.lines().map { it.trim() }.filter { it.isNotEmpty() }.takeLast(6).joinToString("\n")
        fun e(kind: ToolErrorKind) = ToolError(kind, tail.lineSequence().lastOrNull().orEmpty(), tail.ifBlank { null })
        return when {
            timedOut -> e(ToolErrorKind.TIMEOUT)
            exitCode == 127 || "git: not found" in o || "command not found" in o -> e(ToolErrorKind.COMMAND_NOT_FOUND)
            "not a git repository" in o -> e(ToolErrorKind.GIT_NOT_A_REPO)
            listOf("Authentication failed", "could not read Username", "could not read Password", "Permission denied (publickey)",
                "terminal prompts disabled", "returned error: 401", "returned error: 403", "Invalid username or password").any { it in o } -> e(ToolErrorKind.AUTH_REQUIRED)
            listOf("CONFLICT", "Merge conflict", "fix conflicts", "unmerged files", "would be overwritten", "Your local changes").any { it in o } -> e(ToolErrorKind.GIT_CONFLICT)
            listOf("[rejected]", "non-fast-forward", "Updates were rejected", "fetch first", "divergent branches").any { it in o } -> e(ToolErrorKind.GIT_REJECTED)
            listOf("No configured push destination", "no tracking information", "No remote repository specified", "has no upstream branch",
                "does not appear to be a git repository", "No such remote").any { it in o } -> e(ToolErrorKind.GIT_NO_REMOTE)
            listOf("Could not resolve host", "unable to access", "Connection timed out", "Network is unreachable", "Connection refused",
                "Operation timed out", "Could not read from remote repository", "early EOF", "Connection reset", "SSL").any { it in o } -> e(ToolErrorKind.NETWORK)
            "nothing to commit" in o || "nothing added to commit" in o || "no changes added to commit" in o -> e(ToolErrorKind.GIT_NOTHING_TO_COMMIT)
            else -> e(ToolErrorKind.OTHER)
        }
    }
}
