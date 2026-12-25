package com.jarves.mh.outlaw.context

import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.runtime.WorkspaceCheckpoints
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The automatic project map (H5, NATIVE_HARNESS §10; MASTER_SPEC 7.9): a tree to depth [treeDepth] with file counts for
 * deeper folders, then the top-level symbols of the most important source files, found with one regex per language
 * (a ctags-like scan; no parser, no index, no network). Sized for 4G: the whole render fits `maxChars` (≤ 4 kB by default
 * in the context manager), and it is cached by a hash of every listed file's path, size and modification time, so an
 * unchanged project re-renders from memory. Output is sorted and has no timestamps (it sits in the cached prompt prefix).
 *
 * Idea from Aider's repo map (rank files, show signatures), written for Outlaw: files are ranked by how many symbols they
 * define and how shallow they sit, not by a PageRank (no tree-sitter on the phone).
 */
class ProjectMapBuilder(
    private val treeDepth: Int = 3,
    private val maxFiles: Int = 5_000,
    private val maxSymbolFileBytes: Long = 256L * 1024,
    private val maxSymbolBytesTotal: Long = 4L * 1024 * 1024,
    private val symbolsPerFile: Int = 8,
    private val isIgnored: (String) -> Boolean = { defaultIgnored(it) },
) : ProjectMap {
    private data class Cached(val hash: String, val maxChars: Int, val text: String)

    private val cache = HashMap<String, Cached>()

    override suspend fun render(context: ToolContext, maxChars: Int): String = withContext(Dispatchers.IO) {
        val root = context.hostWorkspace
        val files = listFiles(root)
        val hash = hashOf(files)
        val key = root.absolutePath
        synchronized(cache) { cache[key] }?.takeIf { it.hash == hash && it.maxChars == maxChars }?.let { return@withContext it.text }
        val text = build(root, files, maxChars)
        synchronized(cache) { cache[key] = Cached(hash, maxChars, text) }
        text
    }

    /** Project-relative paths with '/' separators, sorted; at most [maxFiles]. */
    fun listFiles(root: File): List<FileEntry> {
        val out = ArrayList<FileEntry>()
        val stack = ArrayDeque<Pair<File, String>>()
        stack.addLast(root to "")
        while (stack.isNotEmpty() && out.size < maxFiles) {
            val (dir, rel) = stack.removeLast()
            val children = dir.listFiles()?.sortedBy { it.name } ?: continue
            for (child in children.asReversed()) {
                val path = if (rel.isEmpty()) child.name else "$rel/${child.name}"
                if (isIgnored(path)) continue
                if (java.nio.file.Files.isSymbolicLink(child.toPath())) continue
                if (child.isDirectory) stack.addLast(child to path) else out += FileEntry(path, child.length(), child.lastModified())
            }
        }
        return out.sortedBy { it.path }.take(maxFiles)
    }

    data class FileEntry(val path: String, val size: Long, val mtime: Long)

    private fun build(root: File, files: List<FileEntry>, maxChars: Int): String {
        val header = "${files.size} files" + (if (files.size >= maxFiles) " (listing capped)" else "")
        val tree = renderTree(files)
        val symbols = renderSymbols(root, files)
        val treeShare = if (symbols.isEmpty()) maxChars else (maxChars * TREE_SHARE).toInt()
        val treeText = fitLines(tree, treeShare - header.length - 1)
        val symbolsText = if (symbols.isEmpty()) "" else fitLines(listOf("Symbols:") + symbols, maxChars - header.length - treeText.length - 2)
        return listOf(header, treeText, symbolsText).filter { it.isNotEmpty() }.joinToString("\n").take(maxChars)
    }

    /** Folders to [treeDepth] with their files; a deeper folder shows as `name/ (N files)`. */
    private fun renderTree(files: List<FileEntry>): List<String> {
        val lines = ArrayList<String>()
        val counts = HashMap<String, Int>()
        for (f in files) {
            val parts = f.path.split('/')
            for (d in 1 until parts.size) {
                val key = parts.subList(0, d).joinToString("/")
                counts[key] = (counts[key] ?: 0) + 1
            }
        }
        val shown = HashSet<String>()
        for (f in files) {
            val parts = f.path.split('/')
            for (d in 1 until parts.size) {
                val dir = parts.subList(0, d).joinToString("/")
                if (d > treeDepth) break
                if (shown.add(dir)) {
                    val indent = "  ".repeat(d - 1)
                    lines += if (d == treeDepth) "$indent${parts[d - 1]}/ (${counts[dir]} files)" else "$indent${parts[d - 1]}/"
                }
            }
            if (parts.size <= treeDepth) lines += "  ".repeat(parts.size - 1) + parts.last()
        }
        return lines
    }

    private fun renderSymbols(root: File, files: List<FileEntry>): List<String> {
        var budget = maxSymbolBytesTotal
        val found = ArrayList<Triple<String, Int, List<String>>>()
        val candidates = files.filter { languageOf(it.path) != null && it.size in 1..maxSymbolFileBytes }
            .sortedWith(compareBy<FileEntry>({ depth(it.path) }, { it.path }))
        for (f in candidates) {
            if (budget <= 0) break
            budget -= f.size
            val lang = languageOf(f.path) ?: continue
            val text = runCatching { File(root, f.path).readText() }.getOrNull() ?: continue
            val syms = symbolsOf(text, lang)
            if (syms.isNotEmpty()) found += Triple(f.path, syms.size, syms)
        }
        return found.sortedWith(compareBy<Triple<String, Int, List<String>>>({ -it.second }, { depth(it.first) }, { it.first }))
            .map { (path, n, syms) ->
                val shown = syms.take(symbolsPerFile)
                "$path: " + shown.joinToString(", ") + (if (n > shown.size) ", +${n - shown.size}" else "")
            }
    }

    private fun fitLines(lines: List<String>, maxChars: Int): String {
        if (maxChars <= 0) return ""
        val sb = StringBuilder()
        for ((i, line) in lines.withIndex()) {
            val more = "… (+${lines.size - i} more)"
            if (sb.length + line.length + 1 > maxChars - more.length - 1) {
                if (sb.length + more.length <= maxChars) sb.append(more)
                break
            }
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(line)
        }
        return sb.toString()
    }

    companion object {
        private const val TREE_SHARE = 0.45

        fun defaultIgnored(path: String): Boolean {
            if (WorkspaceCheckpoints.isIgnoredPath(path)) return true
            val name = path.substringAfterLast('/')
            return name.startsWith(".") && name != ".github" || path.endsWith(".lock") ||
                name == "gradlew" || name == "gradlew.bat" || path.startsWith("__pycache__") || path.contains("/__pycache__")
        }

        private fun depth(path: String): Int = path.count { it == '/' }

        fun hashOf(files: List<FileEntry>): String {
            val md = MessageDigest.getInstance("SHA-256")
            files.forEach { md.update("${it.path}\u0000${it.size}\u0000${it.mtime}\n".toByteArray()) }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        private val KOTLIN = Regex("(?m)^(?:(?:public|internal|private|open|abstract|sealed|data|enum|annotation|inline|value|fun|suspend|override)\\s+)*(?:class|interface|object|fun|typealias)\\s+(?:<[^>]*>\\s*)?([A-Za-z_][A-Za-z0-9_.]*)")
        private val JAVA = Regex("(?m)^\\s{0,4}(?:(?:public|protected|private|static|final|abstract|sealed)\\s+)*(?:class|interface|enum|record)\\s+([A-Za-z_][A-Za-z0-9_]*)")
        private val TS = Regex("(?m)^export\\s+(?:default\\s+)?(?:async\\s+)?(?:function\\*?|class|interface|type|const|let|enum)\\s+([A-Za-z_$][A-Za-z0-9_$]*)")
        private val PY = Regex("(?m)^(?:async\\s+)?(?:def|class)\\s+([A-Za-z_][A-Za-z0-9_]*)")
        private val GO = Regex("(?m)^(?:func(?:\\s+\\([^)]*\\))?|type)\\s+([A-Za-z_][A-Za-z0-9_]*)")
        private val RUST = Regex("(?m)^pub(?:\\([^)]*\\))?\\s+(?:async\\s+)?(?:fn|struct|enum|trait|type|mod)\\s+([A-Za-z_][A-Za-z0-9_]*)")
        private val SWIFT = Regex("(?m)^(?:public\\s+|open\\s+|final\\s+)*(?:class|struct|enum|protocol|func|actor)\\s+([A-Za-z_][A-Za-z0-9_]*)")
        private val C = Regex("(?m)^[A-Za-z_][A-Za-z0-9_ \\t*]*?[ \\t*]([A-Za-z_][A-Za-z0-9_]*)\\s*\\([^;{}\\n]*\\)[ \\t]*\\{?[ \\t]*$")
        private val DART = Regex("(?m)^(?:abstract\\s+)?(?:class|mixin|enum|extension)\\s+([A-Za-z_][A-Za-z0-9_]*)")

        fun languageOf(path: String): Regex? = when (path.substringAfterLast('.', "").lowercase()) {
            "kt", "kts" -> KOTLIN
            "java" -> JAVA
            "ts", "tsx", "js", "jsx", "mjs" -> TS
            "py" -> PY
            "go" -> GO
            "rs" -> RUST
            "swift" -> SWIFT
            "c", "h", "cc", "cpp", "hpp" -> C
            "dart" -> DART
            else -> null
        }

        /** Top-level symbol names in [text], in file order, without duplicates. */
        fun symbolsOf(text: String, lang: Regex): List<String> =
            lang.findAll(text).map { it.groupValues[1] }.filter { it.isNotEmpty() }.distinct().toList()
    }
}
