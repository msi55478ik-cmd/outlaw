package com.jarves.mh.outlaw.tool.fs

import com.jarves.mh.outlaw.tool.IgnoreRules
import com.jarves.mh.outlaw.tool.ToolContext
import java.io.File

/**
 * The project folder as the file tools see it. Paths from the model may be project-relative, guest-absolute
 * (`/workspace/<slug>/src/A.kt`, what the shell prints) or host-absolute; anything that resolves outside the project
 * (`..`, a symlink pointing out, `/etc/passwd`) is refused. Text files keep their line ending and final newline.
 */
class Workspace(val root: File, private val guestRoot: String, val ignore: IgnoreRules) {
    private val canonicalRoot: File = root.canonicalFile

    sealed interface Resolved {
        data class Ok(val file: File, val rel: String) : Resolved
        data class Refused(val message: String) : Resolved
    }

    fun resolve(path: String, forWrite: Boolean = false): Resolved {
        val raw = path.trim().replace('\\', '/')
        if (raw.isEmpty()) return Resolved.Refused("empty path")
        if ('\u0000' in raw) return Resolved.Refused("invalid path")
        val relative = when {
            guestRoot.isNotEmpty() && (raw == guestRoot || raw.startsWith("$guestRoot/")) -> raw.removePrefix(guestRoot).trimStart('/')
            raw.startsWith(root.absolutePath + "/") || raw == root.absolutePath -> raw.removePrefix(root.absolutePath).trimStart('/')
            raw.startsWith(canonicalRoot.path + "/") || raw == canonicalRoot.path -> raw.removePrefix(canonicalRoot.path).trimStart('/')
            raw.startsWith("/") -> return Resolved.Refused("$path is outside the project folder")
            raw.startsWith("~") -> return Resolved.Refused("$path is outside the project folder")
            else -> raw.removePrefix("./")
        }
        val file = File(canonicalRoot, relative)
        // Canonical check catches `..` and symlinks that leave the project (for a new file, its existing parent is checked).
        val probe = generateSequence(file) { it.parentFile }.firstOrNull { it.exists() } ?: canonicalRoot
        val canonical = runCatching { probe.canonicalFile }.getOrNull() ?: return Resolved.Refused("cannot resolve $path")
        if (canonical != canonicalRoot && !canonical.path.startsWith(canonicalRoot.path + File.separator)) {
            return Resolved.Refused("$path is outside the project folder")
        }
        val normalized = file.toPath().normalize().toFile()
        if (normalized != canonicalRoot && !normalized.path.startsWith(canonicalRoot.path + File.separator)) {
            return Resolved.Refused("$path is outside the project folder")
        }
        val rel = normalized.relativeTo(canonicalRoot).invariantSeparatorsPath
        // RV-H3b SHOULD 1: a dangling symlink (here or as a parent) has exists()=false and canonicalizes to itself, so the
        // target checks below would be skipped and a write could follow it out of the project: refuse it.
        if (danglingLinkIn(normalized)) return Resolved.Refused("$path goes through a link whose target does not exist")
        if (rel.isNotEmpty() && ignore.isIgnored(rel, normalized.isDirectory)) {
            return Resolved.Refused("$rel is hidden by .outlawignore (${ignore.why(rel, normalized.isDirectory)}); the agent may not ${if (forWrite) "change" else "read"} it")
        }
        // SHOULD 2: the agent may not rewrite its own controls (deny/ignore rules, project MCP servers, git config/hooks).
        if (forWrite && isControlFile(rel)) {
            return Resolved.Refused("$rel controls what the agent may do; only the person changes it (outside the agent)")
        }
        // SHOULD 4: an in-project symlink to an ignored path (`docs/env -> ../.env`) is judged by its target too.
        if (normalized.exists()) {
            val target = runCatching { normalized.canonicalFile }.getOrNull() ?: return Resolved.Refused("cannot resolve $path")
            if (!inside(target)) return Resolved.Refused("$path is outside the project folder")
            val targetRel = target.relativeTo(canonicalRoot).invariantSeparatorsPath
            if (forWrite && isControlFile(targetRel)) {
                return Resolved.Refused("$rel points to $targetRel, which controls what the agent may do; only the person changes it")
            }
            if (targetRel != rel && targetRel.isNotEmpty() && ignore.isIgnored(targetRel, target.isDirectory)) {
                return Resolved.Refused("$rel points to $targetRel, hidden by .outlawignore (${ignore.why(targetRel, target.isDirectory)}); the agent may not ${if (forWrite) "change" else "read"} it")
            }
        }
        return Resolved.Ok(normalized, rel)
    }

    private fun danglingLinkIn(file: File): Boolean {
        var f: File? = file
        while (f != null && f != canonicalRoot) {
            val p = f.toPath()
            if (java.nio.file.Files.isSymbolicLink(p) && !java.nio.file.Files.exists(p)) return true
            f = f.parentFile
        }
        return false
    }

    private fun inside(canonical: File): Boolean =
        canonical == canonicalRoot || canonical.path.startsWith(canonicalRoot.path + File.separator)

    /** The project-relative path of [file] as spelled (a link's own path, not its target's). */
    fun lexicalRel(file: File): String =
        runCatching { file.absoluteFile.toPath().normalize().toFile().relativeTo(canonicalRoot).invariantSeparatorsPath }.getOrDefault(rel(file))

    fun rel(file: File): String = runCatching { file.canonicalFile.relativeTo(canonicalRoot).invariantSeparatorsPath }.getOrDefault(file.path)

    /**
     * Walks the project depth-first in name order, skipping ignored paths and [IgnoreRules.NOISE_DIRS] (unless [start]
     * is itself inside one). Stops after [limit] entries.
     */
    fun walk(start: File, limit: Int, maxDepth: Int = 64, includeDirs: Boolean = false, shouldStop: () -> Boolean = { false }, visit: (File, String) -> Unit): Boolean {
        var count = 0
        var truncated = false
        val startRel = rel(start)
        val startInNoise = startRel.split('/').any { it in IgnoreRules.NOISE_DIRS }
        fun go(dir: File, depth: Int) {
            if (truncated) return
            val children = dir.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name })) ?: return
            for (c in children) {
                if (truncated) return
                if (shouldStop()) { truncated = true; return }
                // RV-H3 MUST 2: a symlinked FILE (or dir) whose target is outside the project is never visited, and
                // .outlawignore applies to both the link's own path and its target's path (SHOULD 4).
                val canonical = runCatching { c.canonicalFile }.getOrNull() ?: continue
                if (!inside(canonical)) continue
                val r = lexicalRel(c)
                val targetRel = canonical.relativeTo(canonicalRoot).invariantSeparatorsPath
                val isDir = c.isDirectory
                if (ignore.isIgnored(r, isDir)) continue
                if (targetRel != r && targetRel.isNotEmpty() && ignore.isIgnored(targetRel, isDir)) continue
                if (isDir && !startInNoise && c.name in IgnoreRules.NOISE_DIRS) continue
                if (!isDir || includeDirs) {
                    if (count >= limit) { truncated = true; return }
                    visit(c, r)
                    count++
                }
                if (isDir && depth < maxDepth && !java.nio.file.Files.isSymbolicLink(c.toPath())) go(c, depth + 1)
            }
        }
        if (start.isDirectory) go(start, 1) else if (start.isFile) visit(start, startRel)
        return truncated
    }

    companion object {
        /** Files that steer the agent itself: never written by the file tools (RV-H3 SHOULD 2). */
        fun isControlFile(rel: String): Boolean {
            val r = rel.trim('/')
            return r == ".outlawignore" || r == ".outlaw/permissions.json" || r == ".outlaw/mcp.json" ||
                r == ".git/config" || r.startsWith(".git/hooks/") || r == ".git/hooks" || r == ".gitmodules"
        }

        fun of(context: ToolContext, ignore: IgnoreRules = IgnoreRules.load(context.hostWorkspace)): Workspace =
            Workspace(context.hostWorkspace, context.guestWorkspace.trimEnd('/'), ignore)
    }
}

/** A text file's content normalised to LF, plus what is needed to write it back the same way. */
data class TextFile(val text: String, val crlf: Boolean, val existed: Boolean) {
    /** [newText] (LF) in this file's line ending. */
    fun encode(newText: String): String = if (crlf) newText.replace("\r\n", "\n").replace("\n", "\r\n") else newText

    companion object {
        const val MAX_EDIT_BYTES = 2L * 1024 * 1024

        fun read(file: File): TextFile {
            if (!file.exists()) return TextFile("", crlf = false, existed = false)
            val raw = file.readText()
            val crlf = raw.contains("\r\n") && raw.count { it == '\n' } == Regex("\r\n").findAll(raw).count()
            return TextFile(if (crlf) raw.replace("\r\n", "\n") else raw, crlf, true)
        }

        fun isBinary(file: File): Boolean = runCatching {
            file.inputStream().use { s ->
                val buf = ByteArray(8192)
                val n = s.read(buf)
                (0 until n.coerceAtLeast(0)).any { buf[it] == 0.toByte() }
            }
        }.getOrDefault(false)
    }
}

/** Writes [content] atomically (temp file + rename) so a crash never leaves half a file. */
fun writeAtomically(file: File, content: String): Unit = com.jarves.mh.runtime.GuestQuiet.writing(file) {
    // F4: waits while a Godot start holds the project quiet (GuestQuiet), so the bytes it checked are the bytes it loads.
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, ".${file.name}.outlaw-${System.nanoTime()}.tmp")
    val executable = file.isFile && file.canExecute()
    try {
        tmp.writeText(content)
        if (executable) tmp.setExecutable(true, false)
        // RV-H3b SHOULD 1: no in-place fallback (writeText would follow a link); a failed rename is a failed write.
        if (!tmp.renameTo(file)) throw java.io.IOException("could not replace ${file.name}")
    } finally {
        if (tmp.exists()) tmp.delete()
    }
}
