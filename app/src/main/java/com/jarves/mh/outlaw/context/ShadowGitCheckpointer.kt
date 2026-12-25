package com.jarves.mh.outlaw.context

import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.runtime.CheckpointStore
import com.jarves.mh.runtime.WorkspaceCheckpoints
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The result of one git command. */
data class GitResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    /** True when stdout passed the runner's cap and was cut (a parse of it would be wrong). */
    val truncated: Boolean = false,
) {
    val ok: Boolean get() = exitCode == 0
}

/**
 * Runs git. [gitDir] / [workTree] set GIT_DIR / GIT_WORK_TREE (null = git's own discovery from [cwd]); [env] is added.
 * The host implementation ([HostGit]) runs `git` from PATH (tests, and devices whose host has git); in the app, H6 wires
 * an adapter that runs git inside the PRoot Linux and maps the host paths to guest paths.
 */
interface GitExec {
    suspend fun available(): Boolean
    suspend fun run(args: List<String>, cwd: File, gitDir: File? = null, workTree: File? = null, env: Map<String, String> = emptyMap()): GitResult
}

/** `git` from PATH, with a timeout, output capped, cancellable (the process is destroyed). */
class HostGit(
    private val binary: String = "git",
    private val timeoutSeconds: Long = 120,
    private val maxOutputChars: Int = 2_000_000,
) : GitExec {
    @Volatile
    private var found = false

    @Volatile
    private var missingCheckedAt = 0L

    /** `true` is remembered; `false` is re-checked after a minute, so git installed later (PRoot setup) is seen (RV-H5 S3). */
    override suspend fun available(): Boolean {
        if (found) return true
        val now = System.currentTimeMillis()
        if (missingCheckedAt != 0L && now - missingCheckedAt < RECHECK_MS) return false
        val ok = runCatching { run(listOf("--version"), File(System.getProperty("java.io.tmpdir") ?: "/")).ok }.getOrDefault(false)
        if (ok) found = true else missingCheckedAt = now
        return ok
    }

    override suspend fun run(args: List<String>, cwd: File, gitDir: File?, workTree: File?, env: Map<String, String>): GitResult =
        runInterruptible(Dispatchers.IO) {
            val pb = ProcessBuilder(listOf(binary) + args).directory(cwd)
            val e = pb.environment()
            gitDir?.let { e["GIT_DIR"] = it.absolutePath }
            workTree?.let { e["GIT_WORK_TREE"] = it.absolutePath }
            e["GIT_TERMINAL_PROMPT"] = "0"
            e["LC_ALL"] = "C"
            e.putAll(env)
            val p = pb.start()
            try {
                p.outputStream.close()
                val out = StringBuilder()
                val err = StringBuilder()
                val to = Thread { drain(p.inputStream, out) }
                val te = Thread { drain(p.errorStream, err) }
                to.start()
                te.start()
                // waitFor is interruptible, so cancelling the caller ends the wait and the finally kills git.
                if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                    p.destroyForcibly()
                    return@runInterruptible GitResult(124, "", "git timed out after ${timeoutSeconds}s")
                }
                to.join(5_000)
                te.join(5_000)
                val text = synchronized(out) { out.toString() }
                GitResult(p.exitValue(), text, synchronized(err) { err.toString() }, truncated = text.length >= maxOutputChars)
            } finally {
                if (p.isAlive) p.destroyForcibly()
            }
        }

    private companion object {
        const val RECHECK_MS = 60_000L
    }

    private fun drain(input: java.io.InputStream, sink: StringBuilder) {
        runCatching {
            input.bufferedReader().use { r ->
                val buf = CharArray(8_192)
                while (true) {
                    val n = r.read(buf)
                    if (n < 0) break
                    synchronized(sink) {
                        if (sink.length < maxOutputChars) sink.appendRange(buf, 0, minOf(n, maxOutputChars - sink.length))
                    }
                }
            }
        }
    }
}

/**
 * Checkpoints before every write batch (FINAL_SCOPE item 8, NATIVE_HARNESS §10): a SHADOW git repository per project,
 * `GIT_DIR=<shadowRoot>/<slug>.git` with `GIT_WORK_TREE=<project>`, an empty dedicated git config and no hooks, so the
 * person's own `.git` (history, index, stash, config) is never touched. The design is the one Gemini CLI (gitService)
 * and OpenCode (snapshot) use, written for Outlaw.
 *
 * - [snapshot]: `add -A` + one commit (empty allowed, so every step has a ref). Ignored: dependency/build folders.
 * - [list]: newest first. [diff]: name-status of a checkpoint against the files now. [patch]: the text diff, capped.
 * - [restore]: first snapshots the current state (« avant retour », so a rewind can itself be undone), then puts every
 *   tracked file back as it was and deletes only files the shadow repo itself recorded as created after the checkpoint
 *   (a file it never stored is never deleted — the CheckpointStore lesson). Returns the paths it changed.
 * - Without git (PRoot not installed yet, or git missing), it falls back to [CheckpointStore] under `<slug>.store`, and the
 *   refs say which store they came from (`git:` / `cs:`).
 * Shell side effects outside the project folder are not covered (the UI says so); H6 adds the shell-state rewind.
 */
class ShadowGitCheckpointer(
    private val shadowRoot: File,
    private val git: GitExec = HostGit(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxListed: Int = 200,
) : Checkpointer {
    private val locks = HashMap<String, Mutex>()

    private fun lockFor(slug: String): Mutex = synchronized(locks) { locks.getOrPut(slug) { Mutex() } }

    fun gitDir(context: ToolContext): File = File(shadowRoot, safeSlug(context.projectSlug) + ".git")

    private fun store(context: ToolContext): CheckpointStore = CheckpointStore(File(shadowRoot, safeSlug(context.projectSlug) + ".store"), clock = clock)

    override suspend fun snapshot(context: ToolContext, label: String): CheckpointRef = lockFor(context.projectSlug).withLock {
        snapshotLocked(context, label)
    }

    private suspend fun snapshotLocked(context: ToolContext, label: String): CheckpointRef {
        val clean = label.replace(Regex("\\s+"), " ").trim().ifEmpty { "checkpoint" }.take(MAX_LABEL)
        if (ensureRepo(context)) {
            val add = g(context, "add", "-A", "--", ".")
            if (add.ok) {
                val now = clock()
                val date = "@${now / 1000} +0000"
                val commit = g(
                    context, "commit", "-q", "--allow-empty", "--no-verify", "-m", clean,
                    env = mapOf("GIT_AUTHOR_DATE" to date, "GIT_COMMITTER_DATE" to date),
                )
                val head = g(context, "rev-parse", "HEAD")
                if (commit.ok && head.ok) return CheckpointRef(GIT_PREFIX + head.stdout.trim(), clean, now / 1000 * 1000)
            }
        }
        val c = store(context).snapshot(context.hostWorkspace, clean)
        return CheckpointRef(STORE_PREFIX + c.id, c.label, c.createdAtMillis)
    }

    override suspend fun list(context: ToolContext): List<CheckpointRef> = lockFor(context.projectSlug).withLock {
        val out = ArrayList<CheckpointRef>()
        if (gitDir(context).isDirectory && git.available()) {
            val log = g(context, "log", "-n", maxListed.toString(), "--format=%H%x1f%ct%x1f%s")
            if (log.ok) {
                log.stdout.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                    val p = line.split('\u001f')
                    if (p.size >= 3) out += CheckpointRef(GIT_PREFIX + p[0], p[2], (p[1].toLongOrNull() ?: 0L) * 1000)
                }
            }
        }
        val storeDir = File(shadowRoot, safeSlug(context.projectSlug) + ".store")
        if (storeDir.isDirectory) {
            store(context).list().forEach { out += CheckpointRef(STORE_PREFIX + it.id, it.label, it.createdAtMillis) }
        }
        out.sortedByDescending { it.createdAtMillis }
    }

    override suspend fun restore(context: ToolContext, ref: CheckpointRef): List<String> = lockFor(context.projectSlug).withLock {
        if (ref.id.startsWith(STORE_PREFIX)) {
            val r = store(context).restore(ref.id.removePrefix(STORE_PREFIX), context.hostWorkspace)
            return@withLock (r.written + r.deleted).distinct().sorted()
        }
        val sha = ref.id.removePrefix(GIT_PREFIX)
        require(SHA.matches(sha)) { "not a checkpoint id: ${ref.id}" }
        check(ensureRepo(context)) { "git is not available to restore ${ref.id}" }
        check(g(context, "cat-file", "-e", "$sha^{commit}").ok) { "checkpoint expired: ${ref.id}" }
        // 1. Save the present, so the rewind can be undone. If that snapshot fell back to the store, HEAD is stale and the
        //    diff below would miss everything since the last git snapshot: stop instead of a partial rewind (RV-H5 S4).
        val before = snapshotLocked(context, "avant retour à « ${ref.label} »")
        check(before.id.startsWith(GIT_PREFIX)) { "could not save the present state in git; nothing was rewound" }
        // 2. What differs between the checkpoint and the present (both are commits now).
        val diff = g(context, "diff", "--name-status", "--no-renames", "-z", sha, "HEAD")
        check(diff.ok) { "git diff failed: ${diff.stderr.take(200)}" }
        check(!diff.truncated) { "too many changes to rewind safely in one go; nothing was rewound" }
        val changed = ArrayList<String>()
        val created = ArrayList<String>()
        val fields = diff.stdout.split('\u0000').filter { it.isNotEmpty() }
        var i = 0
        while (i + 1 < fields.size) {
            val status = fields[i]
            val path = fields[i + 1]
            i += 2
            if (status.startsWith("A")) created += path else changed += path
        }
        // 3. Put back modified and deleted files from the checkpoint.
        for (chunk in changed.chunked(CHUNK)) {
            // `:(literal)` so names like `app/[id]/page.tsx` or `:x` are paths, not patterns (RV-H5 S5).
            val co = g(context, *(listOf("checkout", sha, "--") + chunk.map { ":(literal)$it" }).toTypedArray())
            check(co.ok) { "git checkout failed: ${co.stderr.take(200)}" }
        }
        // 4. Remove files the shadow repo recorded as created after the checkpoint (never an untracked/ignored file).
        val root = context.hostWorkspace.canonicalFile
        for (path in created) {
            val f = File(root, path)
            if (OutlawMemoryFile.inside(root, f) && f.isFile) f.delete()
            pruneEmptyParents(root, f.parentFile)
        }
        // Keep the shadow index in step with the files now on disk.
        g(context, "reset", "-q", sha, "--", ".")
        (changed + created).distinct().sorted()
    }

    /** Name-status lines ("M\tpath") of [ref] against the files now; empty when nothing changed. */
    suspend fun diff(context: ToolContext, ref: CheckpointRef): List<String> = lockFor(context.projectSlug).withLock {
        if (ref.id.startsWith(STORE_PREFIX)) return@withLock store(context).diff(ref.id.removePrefix(STORE_PREFIX), context.hostWorkspace)
        if (!ensureRepo(context)) return@withLock emptyList()
        val sha = ref.id.removePrefix(GIT_PREFIX)
        if (!SHA.matches(sha)) return@withLock emptyList()
        g(context, "add", "-A", "--", ".")
        val r = g(context, "diff", "--cached", "--name-status", "--no-renames", sha)
        if (!r.ok) emptyList() else r.stdout.lines().filter { it.isNotBlank() }
    }

    /** The unified diff of [ref] against now, at most [maxChars] (the « Voir » sheet). */
    suspend fun patch(context: ToolContext, ref: CheckpointRef, maxChars: Int = 64_000): String = lockFor(context.projectSlug).withLock {
        val sha = ref.id.removePrefix(GIT_PREFIX)
        if (!ref.id.startsWith(GIT_PREFIX) || !SHA.matches(sha) || !ensureRepo(context)) return@withLock ""
        g(context, "add", "-A", "--", ".")
        val r = g(context, "diff", "--cached", "--no-color", "--no-renames", sha)
        if (r.stdout.length > maxChars) r.stdout.take(maxChars) + "\n[… diff cut]" else r.stdout
    }

    private fun pruneEmptyParents(root: File, start: File?) {
        var d = start
        while (d != null && d.canonicalPath != root.canonicalPath && OutlawMemoryFile.inside(root, d)) {
            val kids = d.list() ?: break
            if (kids.isNotEmpty() || !d.delete()) break
            d = d.parentFile
        }
    }

    /** Creates the shadow repo once (empty config, no hooks, excludes); false = no git, use the fallback store. */
    private suspend fun ensureRepo(context: ToolContext): Boolean {
        if (!git.available()) return false
        val dir = gitDir(context)
        if (File(dir, "HEAD").isFile) {
            // Callers hold this project's mutex, so no git of ours is running on this repo: an index.lock left by a git
            // killed on timeout, OOM or app kill is stale and would make every later add fail (RV-H5 S3).
            File(dir, "index.lock").takeIf { it.exists() }?.delete()
            return true
        }
        shadowRoot.mkdirs()
        File(shadowRoot, EMPTY_CONFIG).let { if (!it.exists()) it.writeText("") }
        if (!g(context, "init", "-q").ok) return false
        val cfg = listOf(
            "core.autocrlf" to "false", "core.fileMode" to "false", "core.hooksPath" to "/dev/null",
            "commit.gpgsign" to "false", "user.name" to "Outlaw", "user.email" to "outlaw@localhost", "gc.auto" to "256",
        )
        for ((k, v) in cfg) g(context, "config", k, v)
        File(dir, "info").mkdirs()
        File(dir, "info/exclude").writeText(EXCLUDES.joinToString("\n", postfix = "\n"))
        File(dir, "hooks").deleteRecursively()
        return true
    }

    private suspend fun g(context: ToolContext, vararg args: String, env: Map<String, String> = emptyMap()): GitResult =
        git.run(
            args.toList(),
            cwd = context.hostWorkspace,
            gitDir = gitDir(context),
            workTree = context.hostWorkspace,
            env = mapOf(
                "GIT_CONFIG_NOSYSTEM" to "1",
                "GIT_CONFIG_GLOBAL" to File(shadowRoot, EMPTY_CONFIG).absolutePath,
                "HOME" to shadowRoot.absolutePath,
            ) + env,
        )

    companion object {
        const val GIT_PREFIX = "git:"
        const val STORE_PREFIX = "cs:"
        private const val EMPTY_CONFIG = "empty.gitconfig"
        private const val MAX_LABEL = 200
        private const val CHUNK = 200
        private val SHA = Regex("[0-9a-f]{40,64}")

        /** Folders never checkpointed: the person's .git and the dependency/build folders of CheckpointStore. */
        val EXCLUDES = listOf(
            ".git/", ".gradle/", ".idea/", ".next/", ".dart_tool/", ".venv/", "venv/", "node_modules/", "build/", "dist/",
            "target/", "__pycache__/", ".outlaw/vaccins-counts.tsv", "*.apk", "*.aab",
        )

        fun safeSlug(slug: String): String = slug.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.').ifEmpty { "project" }.take(80)

        /** Same rule as the checkpoint store, for callers that pre-filter paths. */
        fun isIgnored(path: String): Boolean = WorkspaceCheckpoints.isIgnoredPath(path)
    }
}
