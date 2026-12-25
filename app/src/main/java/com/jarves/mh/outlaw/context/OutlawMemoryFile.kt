package com.jarves.mh.outlaw.context

import com.jarves.mh.outlaw.tool.ToolContext
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * OUTLAW.md, the project memory (H5, NATIVE_HARNESS §10; HARNESS_ALL 68 « importer la config des autres agents »).
 *
 * [read] returns, in a fixed order (so the prompt prefix stays byte-stable):
 * 1. the person's global file ([globalFile], e.g. app files/OUTLAW.md), when set;
 * 2. `OUTLAW.md` at the project root — Outlaw's own file, always first in the project and never cut before the others;
 * 3. the rules other agents left in the project, imported as they are: `AGENTS.md`, `CLAUDE.md`, `GEMINI.md`,
 *    `.github/copilot-instructions.md`, `.cursor/rules/` (`*.mdc` with `alwaysApply: true` or no front matter, `*.md`),
 *    `.cursorrules`, `.clinerules` (file or folder), `.windsurfrules`. Identical texts are imported once (a CLAUDE.md that
 *    is a copy of AGENTS.md costs nothing twice).
 * An `@relative/path.md` line in OUTLAW.md includes that file (inside the project only, two levels deep at most), the way
 * Claude Code and Gemini CLI memory files do. A line `<!-- outlaw:no-import -->` in OUTLAW.md turns step 3 off.
 * Files over [maxFileBytes] are cut; links that leave the project are ignored (OUTLAW.md itself included). Imported sources come last and are the
 * first to be cut when the total passes [maxChars].
 *
 * [append] is what the agent's « remember » WRITE tool calls (gated like any write, H3): it adds "- line" under a
 * "## Notes" heading of OUTLAW.md, creating the file when absent, written atomically.
 */
class OutlawMemoryFile(
    private val globalFile: File? = null,
    /** Same cap as the context manager's (ContextConfig.memoryMaxChars), so the file-ordered cut here is the only cut. */
    private val maxChars: Int = DEFAULT_MAX_CHARS,
    private val maxFileBytes: Long = 64L * 1024,
) : ProjectMemory {
    private val writeLock = Mutex()

    /** One source of the memory text, for the « Mémoire » screen (which file, how much of it was kept). */
    data class Source(val label: String, val path: String, val text: String)

    override suspend fun read(context: ToolContext): String = render(sources(context.hostWorkspace))

    override suspend fun append(context: ToolContext, line: String) {
        // « remember » lines land in a committed file and in every later prompt: no credentials (RV-H5 S8).
        val clean = SecretRedaction.redact(line.replace(Regex("\\s+"), " ").trim()).take(MAX_LINE)
        if (clean.isEmpty()) return
        writeLock.withLock {
            withContext(Dispatchers.IO) {
                val root = context.hostWorkspace
                val file = File(root, FILE_NAME)
                // A symlinked OUTLAW.md that leaves the project is never read or written through (RV-H5 MUST 3).
                check(!file.exists() || inside(root, file)) { "refused: $FILE_NAME points outside the project" }
                val old = if (file.isFile) file.readText() else "# OUTLAW.md\n\nProject memory for the Outlaw agent. Edit freely.\n"
                val body = if (Regex("(?m)^## Notes\\s*$").containsMatchIn(old)) {
                    old.trimEnd() + "\n- " + clean + "\n"
                } else {
                    old.trimEnd() + "\n\n## Notes\n- " + clean + "\n"
                }
                ProjectFiles.writeAtomic(root, file, body)
            }
        }
    }

    /** The sources [read] would use, in order (for the UI and tests). */
    suspend fun sources(project: File): List<Source> = withContext(Dispatchers.IO) {
        val root = project.canonicalFile
        val out = ArrayList<Source>()
        globalFile?.takeIf { it.isFile }?.let { g -> readCapped(g)?.let { out += Source("global", g.path, it) } }
        val own = File(root, FILE_NAME)
        var importOthers = true
        // Same rule as every other project file: a link that resolves outside the project is ignored (RV-H5 MUST 3).
        if (own.isFile && inside(root, own)) {
            readCapped(own)?.let { text ->
                if (text.contains(NO_IMPORT)) importOthers = false
                out += Source(FILE_NAME, FILE_NAME, expandIncludes(root, own.parentFile ?: root, text, 0))
            }
        }
        // PB1-4 (RV-H8 SHOULD 5): Outlaw's own rules folder `.outlaw/rules/` (`*.md`, `*.mdc` like Cursor's) is always read,
        // right after OUTLAW.md — what « Importer » or the person put there is no longer dead weight.
        run {
            val seenOwn = HashSet<String>(out.map { normalize(it.text) })
            File(root, OWN_RULES).listFiles()
                ?.filter { it.isFile && (it.name.endsWith(".md") || it.name.endsWith(".mdc")) && inside(root, it) }
                ?.sortedBy { it.name }
                ?.forEach { f ->
                    val text = readCapped(f)?.let { if (f.name.endsWith(".mdc")) cursorRule(it) else it } ?: return@forEach
                    if (text.isNotBlank() && seenOwn.add(normalize(text))) out += Source("outlaw-rules", f.relativeTo(root).path, text)
                }
        }
        if (importOthers) {
            val seen = HashSet<String>(out.map { normalize(it.text) })
            for ((label, file) in importCandidates(root)) {
                val text = readCapped(file)?.let { if (file.name.endsWith(".mdc")) cursorRule(it) else it } ?: continue
                if (text.isBlank() || !seen.add(normalize(text))) continue
                out += Source(label, file.relativeTo(root).path, text)
            }
            // v24 (Codex's AGENTS.md spec): the AGENTS.md of sub-folders are listed with their scope, read when needed.
            nestedAgentsFiles(root).takeIf { it.isNotEmpty() }?.let { out += Source(NESTED_LABEL, "", nestedBlock(it)) }
        }
        out
    }

    private fun render(sources: List<Source>): String {
        if (sources.isEmpty()) return ""
        val blocks = sources.map { s ->
            if (s.label == FILE_NAME || s.label == "global" || s.label == NESTED_LABEL) s.text.trim() else "## Imported from ${s.path}\n" + s.text.trim()
        }
        val sb = StringBuilder()
        for ((i, block) in blocks.withIndex()) {
            val sep = if (sb.isEmpty()) "" else "\n\n"
            val room = maxChars - sb.length - sep.length
            if (room <= MIN_BLOCK) {
                sb.append("\n\n[… ${blocks.size - i} more memory file(s) not loaded: over the size cap]")
                break
            }
            sb.append(sep).append(if (block.length <= room) block else block.take(room - 30) + "\n[… cut: over the size cap]")
        }
        return sb.toString()
    }

    private fun importCandidates(root: File): List<Pair<String, File>> {
        val list = ArrayList<Pair<String, File>>()
        fun add(label: String, f: File) {
            if (f.isFile && inside(root, f)) list += label to f
        }
        // v24 (Codex codex-rs/core/src/agents_md.rs): a local AGENTS.override.md replaces AGENTS.md in its folder.
        add("agents", File(root, AGENTS_OVERRIDE).takeIf { it.isFile && inside(root, it) } ?: File(root, "AGENTS.md"))
        add("claude", File(root, "CLAUDE.md"))
        add("gemini", File(root, "GEMINI.md"))
        add("copilot", File(root, ".github/copilot-instructions.md"))
        File(root, ".cursor/rules").listFiles()
            ?.filter { it.isFile && (it.name.endsWith(".mdc") || it.name.endsWith(".md")) }
            ?.sortedBy { it.name }
            ?.forEach { add("cursor", it) }
        add("cursor", File(root, ".cursorrules"))
        val cline = File(root, ".clinerules")
        if (cline.isDirectory) {
            cline.listFiles()?.filter { it.isFile }?.sortedBy { it.name }?.forEach { add("cline", it) }
        } else {
            add("cline", cline)
        }
        add("windsurf", File(root, ".windsurfrules"))
        return list
    }

    /** `@path` lines → the file's text (inside the project, [MAX_INCLUDE_DEPTH] levels). */
    private fun expandIncludes(root: File, dir: File, text: String, depth: Int): String {
        if (depth >= MAX_INCLUDE_DEPTH || !text.contains('@')) return text
        return text.lines().joinToString("\n") { line ->
            val m = INCLUDE.matchEntire(line.trim()) ?: return@joinToString line
            val target = File(dir, m.groupValues[1])
            if (!target.isFile || !inside(root, target)) return@joinToString line
            val body = readCapped(target) ?: return@joinToString line
            expandIncludes(root, target.parentFile ?: root, body, depth + 1).trim()
        }
    }

    private fun readCapped(f: File): String? = runCatching {
        if (f.length() <= maxFileBytes) {
            f.readText()
        } else {
            String(readHead(f, maxFileBytes.toInt()), Charsets.UTF_8) + "\n[… file cut at ${maxFileBytes / 1024} kB]"
        }
    }.getOrNull()

    companion object {
        /** v24: Codex's per-folder override of AGENTS.md (codex-rs/core/src/agents_md.rs LOCAL_AGENTS_MD_FILENAME). */
        const val AGENTS_OVERRIDE = "AGENTS.override.md"
        /** v24: [Source.label] of the list of sub-folder AGENTS.md files. */
        const val NESTED_LABEL = "agents-nested"
        private const val MAX_NESTED = 20
        private const val MAX_NESTED_DEPTH = 6
        private const val MAX_NESTED_DIRS = 2_000
        private val SKIP_DIRS = setOf("node_modules", "build", "dist", "target", "out", "vendor", "venv", "__pycache__", "Pods", "DerivedData")

        /**
         * The AGENTS.md (or AGENTS.override.md) files of [root]'s sub-folders, as paths relative to [root], shallowest
         * first: hidden, build and dependency folders skipped, links never followed, at most [MAX_NESTED].
         */
        fun nestedAgentsFiles(root: File): List<String> {
            val base = runCatching { root.canonicalFile }.getOrNull() ?: return emptyList()
            val found = ArrayList<String>()
            var level = listOf(base)
            var visited = 0
            for (depth in 1..MAX_NESTED_DEPTH) {
                val next = ArrayList<File>()
                for (dir in level) {
                    val kids = dir.listFiles { f -> f.isDirectory && !f.name.startsWith(".") && f.name !in SKIP_DIRS && !java.nio.file.Files.isSymbolicLink(f.toPath()) }
                        ?.sortedBy { it.name }.orEmpty()
                    for (k in kids) {
                        if (++visited > MAX_NESTED_DIRS) return found
                        val f = File(k, AGENTS_OVERRIDE).takeIf { it.isFile } ?: File(k, "AGENTS.md").takeIf { it.isFile }
                        if (f != null && ProjectFiles.inside(base, f)) {
                            found += f.relativeTo(base).path.replace(File.separatorChar, '/')
                            if (found.size >= MAX_NESTED) return found
                        }
                        next += k
                    }
                }
                if (next.isEmpty()) break
                level = next
            }
            return found
        }

        /** The scope rules of Codex's AGENTS.md spec (protocol/src/prompts/base_instructions/default.md), for [paths]. */
        fun nestedBlock(paths: List<String>): String = buildString {
            append("## Folder instructions (AGENTS.md)\n")
            append("These folders have their own AGENTS.md. The scope of an AGENTS.md is the whole folder tree that contains it: ")
            append("for every file you change, obey each AGENTS.md whose scope includes it; a more deeply nested one wins on conflict, ")
            append("and the person's direct instructions win over all of them. Read the one for a folder before changing files there:\n")
            paths.forEach { append("- ").append(it).append('\n') }
        }

        /** PB1-4: Outlaw's own rules folder, read after OUTLAW.md. */
        const val OWN_RULES = ".outlaw/rules"
        const val FILE_NAME = "OUTLAW.md"
        const val DEFAULT_MAX_CHARS = 8_000
        const val NO_IMPORT = "<!-- outlaw:no-import -->"
        private const val MAX_LINE = 500
        private const val MIN_BLOCK = 80
        private const val MAX_INCLUDE_DEPTH = 2
        private val INCLUDE = Regex("@([A-Za-z0-9_./-]+\\.(?:md|mdc|txt))")

        /** The first [n] bytes of [f] (InputStream.readNBytes needs API 33; minSdk is 28). */
        fun readHead(f: File, n: Int): ByteArray = f.inputStream().use { input ->
            val buf = ByteArray(n)
            var read = 0
            while (read < n) {
                val r = input.read(buf, read, n - read)
                if (r < 0) break
                read += r
            }
            if (read == n) buf else buf.copyOf(read)
        }

        fun inside(root: File, f: File): Boolean = ProjectFiles.inside(root, f)

        private fun normalize(text: String): String = text.replace(Regex("\\s+"), " ").trim()

        /** A Cursor `.mdc` rule: kept when it has no front matter or says `alwaysApply: true`; the front matter is dropped. */
        fun cursorRule(text: String): String? {
            if (!text.startsWith("---")) return text
            val end = text.indexOf("\n---", 3)
            if (end < 0) return text
            val front = text.substring(3, end)
            val body = text.substring(end + 4).trimStart('-').trim()
            return if (Regex("(?m)^\\s*alwaysApply:\\s*true\\s*$").containsMatchIn(front)) body else null
        }
    }
}
