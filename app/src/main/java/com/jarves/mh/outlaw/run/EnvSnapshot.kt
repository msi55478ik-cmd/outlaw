package com.jarves.mh.outlaw.run

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.tool.accessFor
import com.jarves.mh.outlaw.tool.fs.Args
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** One dependency ecosystem: the lock files that define it and the folders the install fills (inside the project). */
data class EnvEcosystem(val name: String, val lockFiles: List<String>, val depDirs: List<String>)

/** What [EnvSnapshot.restore] did. */
enum class EnvRestore { NO_DEPS, NO_SNAPSHOT, UP_TO_DATE, RESTORED, FAILED }

/**
 * Per-project environment snapshot (HA 45, scope 10, shell rewind of scope 16): the dependency folders an install fills
 * (node_modules, .venv, vendor, .dart_tool…) are archived ONCE per content of the project's lock files, kept app-side
 * (never inside the project), and restored when they are missing or belong to other lock files — so a dependency set
 * already downloaded is never downloaded again on 4G, and rewinding a checkpoint (the shadow checkpoints ignore these
 * folders) also rewinds them to the set that matches the restored lock files. A marker file inside each restored
 * folder records its key. Symlinks are archived as links and never followed; entries that would leave the project are
 * skipped. At most [keepPerProject] snapshots per project, oldest dropped.
 */
class EnvSnapshot(
    private val root: File,
    private val ecosystems: List<EnvEcosystem> = DEFAULT_ECOSYSTEMS,
    private val keepPerProject: Int = 3,
    private val maxBytes: Long = 600L * 1024 * 1024,
    /** PB2-10: every project's snapshots together stay under this; the oldest go first. */
    private val maxTotalBytes: Long = 2048L * 1024 * 1024,
) {
    private fun storeOf(projectDir: File) = File(root, safe(projectDir.name) + "-" + sha(projectDir.absolutePath).take(8))

    /** The project's dependency key (lock files' content), null when it has no known lock file. */
    fun key(projectDir: File): String? {
        val md = MessageDigest.getInstance("SHA-256")
        var any = false
        for (eco in ecosystems) for (lock in eco.lockFiles) {
            val f = File(projectDir, lock)
            if (f.isFile) { any = true; md.update(lock.toByteArray()); md.update(0); md.update(f.readBytes()) }
        }
        return if (any) md.digest().joinToString("") { "%02x".format(it) }.take(24) else null
    }

    fun depDirs(projectDir: File): List<File> = ecosystems
        .filter { eco -> eco.lockFiles.any { File(projectDir, it).isFile } }
        .flatMap { eco -> eco.depDirs.map { File(projectDir, it) } }
        .distinct()

    fun hasSnapshot(projectDir: File, key: String? = key(projectDir)): Boolean = key != null && File(storeOf(projectDir), "$key.tgz").isFile

    /** The folders are present and carry [key]'s marker. */
    fun upToDate(projectDir: File, key: String? = key(projectDir)): Boolean {
        if (key == null) return true
        val dirs = depDirs(projectDir).filter { Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
        return dirs.isNotEmpty() && dirs.all { File(it, MARKER).takeIf(File::isFile)?.readText()?.trim() == key }
    }

    /** Archives the dependency folders under the current key (once; a no-op when that key is already kept). */
    fun capture(projectDir: File): Boolean {
        val key = key(projectDir) ?: return false
        val dirs = depDirs(projectDir).filter { Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
        if (dirs.isEmpty()) return false
        dirs.forEach { runCatching { File(it, MARKER).writeText(key) } }
        val store = storeOf(projectDir).apply { mkdirs() }
        runCatching { File(store, PROJECT_FILE).writeText(projectDir.absolutePath) }
        val out = File(store, "$key.tgz")
        if (out.isFile) return true
        val tmp = File(store, "$key.tgz.tmp")
        val ok = runCatching {
            TarArchiveOutputStream(GZIPOutputStream(tmp.outputStream().buffered())).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
                var bytes = 0L
                for (d in dirs) {
                    Files.walk(d.toPath()).use { stream ->
                        for (p in stream.iterator()) {
                            val rel = projectDir.toPath().relativize(p).toString().replace(File.separatorChar, '/')
                            val entry = when {
                                Files.isSymbolicLink(p) -> TarArchiveEntry(rel, TarConstants.LF_SYMLINK).apply { linkName = Files.readSymbolicLink(p).toString() }
                                Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS) -> TarArchiveEntry("$rel/")
                                Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS) -> TarArchiveEntry(p.toFile(), rel).apply {
                                    mode = if (p.toFile().canExecute()) 0x1ED else 0x1A4
                                }
                                else -> null
                            }
                            if (entry != null) {
                                tar.putArchiveEntry(entry)
                                // A symlink entry reports isFile too (commons-compress): its 0-byte header must get no content.
                                if (entry.isFile && !entry.isSymbolicLink) {
                                    bytes += entry.size
                                    check(bytes <= maxBytes) { "snapshot too large" }
                                    Files.newInputStream(p).use { it.copyTo(tar) }
                                }
                                tar.closeArchiveEntry()
                            }
                        }
                    }
                }
                tar.finish()
            }
            tmp.renameTo(out)
        }.getOrDefault(false)
        if (!ok) { tmp.delete(); return false }
        prune(store)
        runCatching { sweepOrphans() }
        runCatching { pruneGlobal(out) }
        return true
    }

    /** PB2-10: the snapshots of a project that no longer exists (deleted, moved away) are removed. */
    fun sweepOrphans() {
        stores().forEach { d ->
            val path = projectOf(d) ?: return@forEach
            val f = File(path)
            // RV-PB2 SHOULD-3: a project whose volume is not there right now (external storage unmounted) is kept — only a
            // cache, but a 4G re-download; and a store is deleted without following any link out of it.
            // RV-PB2 delta SHOULD-2: one store that cannot be deleted does not stop the sweep of the others.
            if (path.isNotEmpty() && !f.exists() && f.parentFile?.isDirectory == true) runCatching { deleteNoFollow(d) }
        }
    }

    /** PB2-10: the project [projectDir] is deleted — its snapshots and those of any project folder inside it go too. */
    fun forget(projectDir: File) {
        val base = projectDir.absolutePath.trimEnd('/')
        // RV-PB2 delta SHOULD-2: each store is deleted on its own — one that throws does not leave the others behind.
        runCatching { deleteNoFollow(storeOf(projectDir)) }
        stores().forEach { d ->
            val path = projectOf(d) ?: return@forEach
            if (path == base || path.startsWith("$base/")) runCatching { deleteNoFollow(d) }
        }
    }

    /** Bytes kept by every project's snapshots. */
    fun totalBytes(): Long = stores().sumOf { d -> d.listFiles { f -> f.name.endsWith(".tgz") }.orEmpty().sumOf { it.length() } }

    private fun stores(): List<File> = root.listFiles()?.filter { Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS) }.orEmpty()

    private fun projectOf(store: File): String? = runCatching { File(store, PROJECT_FILE).takeIf { it.isFile }?.readText()?.trim() }.getOrNull()

    /** PB2-10: newest first, a snapshot that would take the total past [maxTotalBytes] is deleted ([keep] never is). */
    private fun pruneGlobal(keep: File) {
        val all = stores().flatMap { d -> d.listFiles { f -> f.name.endsWith(".tgz") }.orEmpty().toList() }.sortedByDescending { it.lastModified() }
        var total = keep.length()
        for (f in all) {
            if (f.absolutePath == keep.absolutePath) continue
            val len = f.length()
            if (total + len <= maxTotalBytes) total += len else f.delete()
        }
    }

    /** Restores the folders for the current key when they are missing or stale. */
    fun restore(projectDir: File): EnvRestore {
        val key = key(projectDir) ?: return EnvRestore.NO_DEPS
        if (upToDate(projectDir, key)) return EnvRestore.UP_TO_DATE
        val archive = File(storeOf(projectDir), "$key.tgz")
        if (!archive.isFile) return EnvRestore.NO_SNAPSHOT
        return runCatching {
            depDirs(projectDir).forEach { deleteNoFollow(it) }
            val base = projectDir.canonicalFile.toPath()
            val realBase = base.toRealPath()
            TarArchiveInputStream(GZIPInputStream(archive.inputStream().buffered())).use { tar ->
                var e = tar.nextEntry
                while (e != null) {
                    val target = base.resolve(e.name).normalize()
                    // RV-H6b SHOULD 1: lexical check AND a real-path check — nothing is written through a symlink (one
                    // restored earlier in the same archive included) to a place outside the project; files open NOFOLLOW.
                    if (target.startsWith(base) && e.name.split('/').none { it == ".." } && target != base) {
                        when {
                            e.isDirectory -> if (realInside(target, realBase)) Files.createDirectories(target)
                            e.isSymbolicLink -> {
                                val link = Paths.get(e.linkName)
                                val dest = target.parent.resolve(link).normalize()
                                if (!link.isAbsolute && dest.startsWith(base) && realInside(target.parent, realBase)) {
                                    Files.createDirectories(target.parent); Files.deleteIfExists(target); Files.createSymbolicLink(target, link)
                                }
                            }
                            e.isFile -> if (realInside(target.parent, realBase) && !Files.isSymbolicLink(target)) {
                                Files.createDirectories(target.parent)
                                if (realInside(target.parent, realBase)) {
                                    Files.newOutputStream(
                                        target, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                                        StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS,
                                    ).use { tar.copyTo(it) }
                                    if (e.mode and 0x40 != 0) target.toFile().setExecutable(true, true)
                                }
                            }
                        }
                    }
                    e = tar.nextEntry
                }
            }
            archive.setLastModified(System.currentTimeMillis())
            EnvRestore.RESTORED
        }.getOrDefault(EnvRestore.FAILED)
    }

    /** Shell rewind (scope 16): after a checkpoint restore, the dependency folders follow the restored lock files. */
    fun rewind(projectDir: File): EnvRestore = restore(projectDir)

    private fun prune(store: File) {
        val all = store.listFiles { f -> f.name.endsWith(".tgz") }?.sortedByDescending { it.lastModified() } ?: return
        all.drop(keepPerProject).forEach { it.delete() }
    }

    /** The first existing ancestor of [p] (itself included), resolved through every link, lies inside [realBase]. */
    private fun realInside(p: java.nio.file.Path, realBase: java.nio.file.Path): Boolean = runCatching {
        var a: java.nio.file.Path? = p
        while (a != null && !Files.exists(a, LinkOption.NOFOLLOW_LINKS)) a = a.parent
        a != null && a.toRealPath().startsWith(realBase)
    }.getOrDefault(false)

    private fun deleteNoFollow(f: File) {
        val p = f.toPath()
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) return
        if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(p)) f.listFiles()?.forEach { deleteNoFollow(it) }
        Files.deleteIfExists(p)
    }

    companion object {
        const val MARKER = ".outlaw-env-key"
        /** Inside each project's store: the project folder it belongs to (PB2-10 cleanup). */
        const val PROJECT_FILE = "project.path"
        val DEFAULT_ECOSYSTEMS = listOf(
            EnvEcosystem("node", listOf("package-lock.json", "yarn.lock", "pnpm-lock.yaml"), listOf("node_modules")),
            EnvEcosystem("python", listOf("requirements.txt", "poetry.lock", "Pipfile.lock", "uv.lock"), listOf(".venv")),
            EnvEcosystem("php", listOf("composer.lock"), listOf("vendor")),
            EnvEcosystem("ruby", listOf("Gemfile.lock"), listOf("vendor/bundle")),
            EnvEcosystem("dart", listOf("pubspec.lock"), listOf(".dart_tool")),
        )
        // PB2f (RV-PB2 delta-2 SHOULD-3): every installer alternative ends on a boundary (`poetry installx` is no install), and
        // blanks inside the patterns are the shell's own blanks — ASCII space and tab, never Java's \s (VT, FF).
        private const val END = """(?=[ \t;&|]|$)"""
        private val INSTALL = Regex(
            """(^|[;&|\n][ \t\n]*)(npm[ \t]+(ci|install|i)$END|yarn([ \t]+install)?[ \t]*($|[;&|])|pnpm[ \t]+(install|i)$END""" +
                """|pip3?[ \t]+install[ \t]+(-r|--requirement)(?=[ \t=]|$)|python3?[ \t]+-m[ \t]+pip[ \t]+install[ \t]+(-r|--requirement)(?=[ \t=]|$)""" +
                """|poetry[ \t]+install$END|uv[ \t]+sync$END|bundle[ \t]+install$END|composer[ \t]+install$END|(flutter|dart)[ \t]+pub[ \t]+get$END)""",
        )

        private val INSTALLER_START = Regex("""^(npm|pnpm|yarn|pip3?|python3?|poetry|uv|bundle|composer|flutter|dart)([ \t]|$)""")
        private val ELSEWHERE = Regex(
            """(^|[ \t])(--prefix|--cwd|-C|--dir|--directory|--project|--working-dir|-d|--gemfile|--target|-t|--root)(=|[ \t]|$)""" +
                """|(^|[ \t])(-r|--requirement)(=|[ \t]+)[^ \t]*/""",
        )
        /** PB2f (RV-PB2 delta-2 SHOULD-1): the only requirement file restore() keys on (DEFAULT_ECOSYSTEMS' python lock). */
        private val REQUIREMENT_ARG = Regex("""(?:^|[ \t])(?:-r|--requirement)(?:=|[ \t]+)([^ \t;&|]*)""")
        private val ROOT_REQUIREMENTS = setOf("requirements.txt", "./requirements.txt")

        /**
         * PB2f (RV-PB2 delta-2 MUST-1, C68 root-cause directive): an ALLOWLIST, not a blocklist. A command is split only
         * when ALL of it is plain ASCII words of [A-Za-z0-9_./@:=+%,~^-] separated by the shell's own blanks (ASCII space,
         * tab) and joined by `&&`. Anything else — any char above 0x7E, any control char (VT, FF, NUL, CR, LF), any
         * Unicode space (NBSP, NNBSP, U+2007, U+3000, ZWSP…), quotes, `$`, backslash, `#`, `!`, globs, braces, redirections,
         * a lone or triple `&` — is never split: the command runs whole through the normal card path. Matched with
         * [Regex.matches] (the whole input; no `$` that could stop before a final line terminator).
         */
        private const val WORD = "[A-Za-z0-9_./@:=+%,~^-]+"
        private val SPLITTABLE = Regex("[ \t]*$WORD(?:[ \t]+$WORD)*(?:[ \t]*&&[ \t]*$WORD(?:[ \t]+$WORD)*)*[ \t]*")
        /** A part whose first word is a shell reserved word is never split (its meaning depends on the whole command). */
        private val RESERVED = setOf(
            "if", "then", "else", "elif", "fi", "do", "done", "case", "esac", "while", "until", "for", "in", "function",
            "select", "time", "coproc",
        )
        private fun blankTrim(s: String) = s.trim(' ', '\t')

        /** True for a plain dependency install of the project's lock files (not `npm install left-pad`). */
        fun isInstall(command: String): Boolean {
            val c = command.trim(' ', '\t', '\n', '\r')
            if (!INSTALL.containsMatchIn(c)) return false
            // RV-PB2 delta SHOULD-1: restore() keys on the workspace ROOT lock files; an installer flag that points at another
            // folder or lock file (`npm ci --prefix web`, `poetry install -C web`, `pip install -r web/requirements.txt`…) is
            // not a plain install of those files — never skipped (the safe direction: the whole command runs).
            if (ELSEWHERE.containsMatchIn(c)) return false
            // PB2f (RV-PB2 delta-2 SHOULD-1): `-r requirements-dev.txt` is not the lock file restore() keyed on — never skipped.
            if (REQUIREMENT_ARG.findAll(c).any { it.groupValues[1] !in ROOT_REQUIREMENTS }) return false
            // RV-PB2 SHOULD-1: a non-flag word ANYWHERE after `npm/pnpm i|install` adds a package (`npm install -D typescript`,
            // `--prefix web`): not a plain install of the lock files, so never skipped (the safe direction).
            return Regex("""(?<![\w-])p?npm[ \t]+(install|i)(?=[ \t]|$)((?:[ \t]+[^ \t&;|]+)*)""").findAll(c).none { m ->
                m.groupValues[2].trim(' ', '\t').split(Regex("""[ \t]+""")).any { it.isNotEmpty() && !it.startsWith("-") }
            }
        }

        /** PB2-11: an install inside a plain `a && b` chain — what was skipped and what is left to run (null: not such a chain). */
        data class InstallSplit(val skipped: String, val rest: String)

        fun splitInstall(command: String): InstallSplit? {
            // PB2f: the allowlist replaces the earlier blocklists (RV-PB2 MUST-1, delta MUST-1, delta-2 MUST-1 — quotes, `$`,
            // `#`, `!`, `{}`, Unicode/VT/FF blanks): nothing outside the grammar is ever rewritten. No Kotlin trim(), no \s.
            if (!SPLITTABLE.matches(command)) return null
            val parts = command.split("&&").map { blankTrim(it) }
            if (parts.any { it.isEmpty() }) return null
            if (parts.any { it.split(' ', '\t').first() in RESERVED }) return null
            val lastInst = parts.indexOfLast { isInstall(it) }
            if (lastInst < 0) return null
            // RV-PB2 delta MUST-1: a part counts as the install only when it STARTS with the installer word. Any prefix
            // (`exec npm ci`, `echo npm ci`, `time`, `env`, `sudo`, `FOO=1 npm ci`…) — the whole command runs.
            if (parts.any { isInstall(it) && !INSTALLER_START.containsMatchIn(it) }) return null
            // RV-PB2 SHOULD-1: restore() keys on the workspace ROOT lock files; a `cd`/`pushd` before an install points it at
            // another folder whose dependencies were never restored — the whole command runs.
            if (parts.take(lastInst).any { Regex("""(cd|pushd)([ \t].*)?""").matches(it) }) return null
            val (inst, rest) = parts.partition { isInstall(it) }
            // `npm ci && cd app`: a lone trailing cd left over runs nothing worth a shell.
            val left = if (rest.all { Regex("""cd([ \t]+[^ \t]+)?""").matches(it) }) "" else rest.joinToString(" && ")
            return InstallSplit(inst.joinToString(" && "), left)
        }

        private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9._-]"), "_").take(60)
        private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/**
 * The shell tool under the env snapshot (HA 45): a dependency install the person approved (the gate runs BEFORE [run],
 * the per-call access is forwarded unchanged) first restores the kept folders; on a metered network, when they are
 * restored for the exact lock files, the download is skipped and the model is told so. A successful install is archived.
 */
class EnvAwareShellTool(
    private val inner: Tool,
    private val env: EnvSnapshot,
    private val metered: () -> Boolean,
) : Tool, CallAccess {
    override val spec = inner.spec
    override fun accessFor(call: ToolCall) = inner.accessFor(call)
    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview = inner.preview(call, context)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val command = Args.parse(call.argumentsJson)?.str("command").orEmpty()
        val dir = context.hostWorkspace
        if (!EnvSnapshot.isInstall(command)) return inner.run(call, context)
        val restored = runCatching { env.restore(dir) }.getOrDefault(EnvRestore.FAILED)
        if (metered() && (restored == EnvRestore.RESTORED || restored == EnvRestore.UP_TO_DATE)) {
            // PB2-11: only the install itself is skipped. `npm ci && npm test` runs `npm test`; a command whose shape is
            // not a plain `&&` chain (`;`, pipes, redirections…) runs whole — nothing the model asked for is silently dropped.
            val split = EnvSnapshot.splitInstall(command)
            if (split != null && split.rest.isEmpty()) {
                return ToolOutcome(
                    content = "Dependencies for these exact lock files were restored from the phone's local snapshot; the install " +
                        "was not run, to save mobile data. Run it again on Wi-Fi only if you need newer packages.",
                    summary = "dépendances restaurées (instantané local, pas de téléchargement en 4G)",
                )
            }
            val restArgs = split?.let { runCatching { org.json.JSONObject(call.argumentsJson).put("command", it.rest).toString() }.getOrNull() }
            if (split != null && restArgs != null) {
                val out = inner.run(call.copy(argumentsJson = restArgs), context)
                return out.copy(
                    content = "Dependencies for these exact lock files were restored from the phone's local snapshot; the install " +
                        "step `${split.skipped}` was NOT run, to save mobile data. The rest of the command WAS run: `${split.rest}`.\n" +
                        out.content,
                    summary = "dépendances restaurées (pas de téléchargement en 4G) · lancé : ${split.rest}",
                )
            }
        }
        val outcome = inner.run(call, context)
        if (!outcome.isError) runCatching { env.capture(dir) }
        return outcome
    }
}

/** A registry whose `shell` tool is [EnvAwareShellTool]; every other tool is the same object. */
class EnvAwareRegistry(private val base: ToolRegistry, env: EnvSnapshot, metered: () -> Boolean) : ToolRegistry {
    private val shell: Tool? = base[SHELL]?.let { EnvAwareShellTool(it, env, metered) }
    override val specs get() = base.specs
    override fun get(name: String): Tool? = if (name == SHELL && base[name] != null) shell else base[name]

    companion object { const val SHELL = "shell" }
}
