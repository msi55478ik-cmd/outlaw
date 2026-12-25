package com.jarves.mh.outlaw.devtools

import com.jarves.mh.outlaw.context.ProjectMapBuilder
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.IgnoreRules
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.Args
import com.jarves.mh.outlaw.tool.fs.TextFile
import com.jarves.mh.outlaw.tool.fs.Workspace
import com.jarves.mh.outlaw.tool.fs.badArgs
import com.jarves.mh.outlaw.tool.fs.enumProp
import com.jarves.mh.outlaw.tool.fs.intProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.outlaw.tool.fs.toolError
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import java.security.MessageDigest
import kotlin.math.ln
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.json.JSONArray
import org.json.JSONObject

/**
 * « Recherche sémantique du code » (FINAL_SCOPE 28, MASTER_SPEC 7.9): a per-project index of the code by symbol, searched
 * with BM25 over identifiers (split on camelCase / snake_case) and comment words. No ML runtime on the phone: the index is
 * a JSON file in the app's private storage (never in the person's repo), at most [maxIndexBytes] (8 MB) per project.
 *
 * Incremental: a file is re-read only when its size or mtime moved, and re-chunked only when its SHA-1 changed. Files the
 * project ignores (`.outlawignore`, the secret defaults such as `.env`, keys), dot-folders, build output and binaries are
 * never indexed, so a search can never surface a secret the read tools would refuse.
 *
 * Own code (lane H7). BM25 is the textbook Okapi formula (Robertson & Zaragoza); the symbol regexes extend
 * [ProjectMapBuilder]'s to indented members.
 */
class SemanticIndex(
    /** Where the per-project index files live (app storage: `filesDir/outlaw/index`). */
    private val indexDir: File,
    private val maxIndexBytes: Int = MAX_INDEX_BYTES,
    private val maxFileBytes: Long = 256L * 1024,
    private val maxFiles: Int = 5_000,
    private val maxChunkLines: Int = 120,
    private val termsPerChunk: Int = 80,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** One indexed piece of a file: a symbol's body (or a window of a file with no symbols). Lines are 1-based. */
    data class Chunk(
        val path: String,
        val startLine: Int,
        val endLine: Int,
        val symbol: String?,
        val kind: String,
        val signature: String,
        val terms: Map<String, Int>,
        val length: Int,
    )

    data class Hit(val chunk: Chunk, val score: Double)

    data class SymbolHit(val path: String, val line: Int, val name: String, val kind: String, val signature: String)

    /** What one refresh did, for the tool reply and the background run's log. */
    data class RefreshStats(val files: Int, val reindexed: Int, val removed: Int, val complete: Boolean, val bytes: Int, val truncated: Boolean)

    private class FileEntry(val hash: String, val size: Long, val mtime: Long, val chunks: List<Chunk>)

    private class Loaded(val files: MutableMap<String, FileEntry>, var truncated: Boolean, var bytes: Int, var builtAt: Long)

    private val mutex = Mutex()
    private val loaded = HashMap<String, Loaded>()

    fun indexFile(projectId: String): File = File(indexDir, safeName(projectId) + ".json")

    /**
     * Brings the project's index up to date with the files on disk, within [budgetMs] (the tool call passes a short budget;
     * the queued background run a long one). Returns what changed; an incomplete refresh keeps what it did and goes on next time.
     */
    suspend fun refresh(projectId: String, root: File, budgetMs: Long = 20_000): RefreshStats = withContext(Dispatchers.IO) {
        mutex.withLock {
            val idx = load(projectId)
            val ignore = IgnoreRules.load(root)
            val lister = ProjectMapBuilder(maxFiles = maxFiles, isIgnored = { rel -> isIgnored(rel, ignore) })
            val listed = lister.listFiles(root)
            val deadline = clock() + budgetMs
            var reindexed = 0
            var complete = true
            val seen = HashSet<String>()
            for (f in listed) {
                seen += f.path
                val old = idx.files[f.path]
                if (old != null && old.size == f.size && old.mtime == f.mtime) continue
                if (clock() > deadline) { complete = false; break }
                yield()
                val file = File(root, f.path)
                if (f.size > maxFileBytes || !isIndexable(f.path) || TextFile.isBinary(file)) {
                    idx.files[f.path] = FileEntry(SKIPPED_HASH, f.size, f.mtime, emptyList())
                    continue
                }
                val bytes = runCatching { file.readBytes() }.getOrNull() ?: continue
                val hash = sha1(bytes)
                if (old != null && old.hash == hash) {
                    idx.files[f.path] = FileEntry(hash, f.size, f.mtime, old.chunks)
                    continue
                }
                idx.files[f.path] = FileEntry(hash, f.size, f.mtime, chunkFile(f.path, String(bytes, Charsets.UTF_8)))
                reindexed++
            }
            var removed = 0
            if (complete) {
                val gone = idx.files.keys.filter { it !in seen }
                gone.forEach { idx.files.remove(it) }
                removed = gone.size
            }
            if (reindexed > 0 || removed > 0 || !indexFile(projectId).isFile) save(projectId, idx)
            RefreshStats(idx.files.size, reindexed, removed, complete, idx.bytes, idx.truncated)
        }
    }

    /** BM25 over every chunk; [pathPrefix] narrows to a folder. Ties keep path order (deterministic). */
    suspend fun search(projectId: String, query: String, limit: Int = 10, pathPrefix: String? = null): List<Hit> = mutex.withLock {
        val idx = load(projectId)
        val q = tokenize(query).distinct()
        if (q.isEmpty()) return@withLock emptyList()
        val chunks = idx.files.entries.sortedBy { it.key }.flatMap { it.value.chunks }
            .filter { pathPrefix.isNullOrBlank() || it.path.startsWith(pathPrefix.trim('/')) }
        if (chunks.isEmpty()) return@withLock emptyList()
        val n = chunks.size.toDouble()
        val avg = chunks.sumOf { it.length }.toDouble() / n
        val df = q.associateWith { t -> chunks.count { t in it.terms } }
        val wholeQuery = query.trim().lowercase()
        chunks.mapNotNull { c ->
            var s = 0.0
            for (t in q) {
                val tf = c.terms[t] ?: continue
                val d = df.getValue(t).toDouble()
                val idf = ln(1.0 + (n - d + 0.5) / (d + 0.5))
                s += idf * (tf * (K1 + 1)) / (tf + K1 * (1 - B + B * c.length / avg.coerceAtLeast(1.0)))
            }
            if (s <= 0.0) return@mapNotNull null
            // A chunk whose symbol IS the query (or one of its words) ranks first.
            val sym = c.symbol?.lowercase()
            if (sym != null && (sym == wholeQuery || sym in q)) s *= 1.5
            Hit(c, s)
        }.sortedByDescending { it.score }.take(limit.coerceIn(1, 50))
    }

    /** Symbols by name: exact, then case-insensitive, then prefix, then contains (camel humps too: "OAL" → OutlawAgentLoop). */
    suspend fun findSymbol(projectId: String, name: String, kind: String? = null, limit: Int = 30): List<SymbolHit> = mutex.withLock {
        val idx = load(projectId)
        val all = idx.files.entries.sortedBy { it.key }.flatMap { it.value.chunks }
            .filter { it.symbol != null && (kind.isNullOrBlank() || it.kind.equals(kind, ignoreCase = true)) }
        val n = name.trim()
        if (n.isEmpty()) return@withLock emptyList()
        fun rank(c: Chunk): Int {
            val s = c.symbol!!
            return when {
                s == n -> 0
                s.equals(n, ignoreCase = true) -> 1
                s.startsWith(n, ignoreCase = true) -> 2
                s.contains(n, ignoreCase = true) -> 3
                humps(s).startsWith(n.uppercase()) && n.length >= 2 && n.all { it.isUpperCase() } -> 4
                else -> 9
            }
        }
        all.map { it to rank(it) }.filter { it.second < 9 }.sortedBy { it.second }
            .take(limit.coerceIn(1, 100))
            .map { (c, _) -> SymbolHit(c.path, c.startLine, c.symbol!!, c.kind, c.signature) }
    }

    /** Drops the in-memory copy (onTrimMemory); the file stays and is re-read on the next call. */
    fun trimMemory() = synchronized(loaded) { loaded.clear() }

    fun stats(projectId: String): Pair<Int, Int>? = synchronized(loaded) { loaded[projectId]?.let { it.files.size to it.bytes } }

    // ---- chunking ----

    internal fun chunkFile(path: String, text: String): List<Chunk> {
        val lines = text.split('\n')
        val defs = symbolLines(path, lines)
        val out = ArrayList<Chunk>()
        if (defs.isEmpty()) {
            var i = 0
            while (i < lines.size) {
                val end = minOf(lines.size, i + WINDOW_LINES)
                val body = lines.subList(i, end)
                if (body.any { it.isNotBlank() }) out += makeChunk(path, i + 1, end, null, "text", body.firstOrNull { it.isNotBlank() }.orEmpty(), body)
                i = end
            }
            return out
        }
        // A symbol's doc comment and annotations belong to it: its chunk starts at the first of those lines above it.
        val starts = defs.mapIndexed { k, (line, _) ->
            val floor = if (k == 0) 0 else defs[k - 1].first + 1
            var s = line
            while (s - 1 >= floor && isLeading(lines[s - 1])) s--
            s
        }
        if (starts.first() > 0) {
            val head = lines.subList(0, starts.first())
            if (head.any { it.isNotBlank() }) out += makeChunk(path, 1, starts.first(), null, "header", path.substringAfterLast('/'), head)
        }
        defs.forEachIndexed { k, (line, def) ->
            val next = if (k + 1 < defs.size) starts[k + 1] else lines.size
            val end = minOf(next, line + maxChunkLines).coerceAtLeast(line + 1)
            out += makeChunk(path, line + 1, end, def.name, def.kind, lines[line].trim().take(160), lines.subList(starts[k], end))
        }
        return out
    }

    private data class Def(val name: String, val kind: String)

    private fun isLeading(l: String): Boolean {
        val t = l.trim()
        return t.startsWith("//") || t.startsWith("/*") || t.startsWith("*") || t.startsWith("@") || t.startsWith("///") ||
            (t.startsWith("#") && !t.startsWith("#include") && !t.startsWith("#define"))
    }

    private fun symbolLines(path: String, lines: List<String>): List<Pair<Int, Def>> {
        val rules = rulesFor(path) ?: return emptyList()
        val out = ArrayList<Pair<Int, Def>>()
        lines.forEachIndexed { i, l ->
            if (l.length > 400) return@forEachIndexed
            for ((re, kindOf) in rules) {
                val m = re.find(l) ?: continue
                val name = m.groupValues.getOrNull(2)?.takeIf { it.isNotEmpty() } ?: continue
                if (name in KEYWORDS) continue
                out += i to Def(name, kindOf(m.groupValues[1]))
                break
            }
        }
        return out
    }

    private fun makeChunk(path: String, start: Int, end: Int, symbol: String?, kind: String, signature: String, body: List<String>): Chunk {
        val counts = HashMap<String, Int>()
        // Path words count once (a search for "settings screen" finds SettingsScreen.kt's chunks).
        tokenize(path.substringAfterLast('/').substringBeforeLast('.')).forEach { counts[it] = (counts[it] ?: 0) + 1 }
        symbol?.let { s -> tokenize(s).forEach { counts[it] = (counts[it] ?: 0) + SYMBOL_WEIGHT } }
        var length = 0
        for (l in body) for (t in tokenize(l)) { counts[t] = (counts[t] ?: 0) + 1; length++ }
        val top = if (counts.size <= termsPerChunk) counts else
            counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(termsPerChunk).associate { it.key to it.value }
        return Chunk(path, start, end, symbol, kind, signature, top, length.coerceAtLeast(1))
    }

    // ---- persistence ----

    private fun load(projectId: String): Loaded = synchronized(loaded) {
        loaded[projectId] ?: read(projectId).also { loaded[projectId] = it }
    }

    private fun read(projectId: String): Loaded {
        val f = indexFile(projectId)
        val files = HashMap<String, FileEntry>()
        if (!f.isFile) return Loaded(files, false, 0, 0)
        return runCatching {
            val raw = f.readText()
            val o = JSONObject(raw)
            if (o.optInt("v") != VERSION) return Loaded(files, false, 0, 0)
            val fo = o.getJSONObject("files")
            for (path in fo.keys()) {
                val e = fo.getJSONObject(path)
                val arr = e.optJSONArray("c") ?: JSONArray()
                val chunks = (0 until arr.length()).map { i ->
                    val c = arr.getJSONObject(i)
                    val t = c.getJSONObject("t")
                    Chunk(
                        path, c.getInt("s"), c.getInt("e"), c.optString("n").ifEmpty { null }, c.optString("k"), c.optString("g"),
                        t.keys().asSequence().associateWith { t.getInt(it) }, c.optInt("l", 1),
                    )
                }
                files[path] = FileEntry(e.getString("h"), e.getLong("z"), e.getLong("m"), chunks)
            }
            Loaded(files, o.optBoolean("truncated"), raw.length, o.optLong("built"))
        }.getOrElse { Loaded(HashMap(), false, 0, 0) } // a broken index is rebuilt, never fatal
    }

    private fun save(projectId: String, idx: Loaded) {
        fun encode(entries: List<Map.Entry<String, FileEntry>>, truncated: Boolean): String {
            val fo = JSONObject()
            for ((path, e) in entries) {
                val arr = JSONArray()
                e.chunks.forEach { c ->
                    arr.put(
                        JSONObject().put("s", c.startLine).put("e", c.endLine).put("n", c.symbol ?: "").put("k", c.kind)
                            .put("g", c.signature).put("l", c.length).put("t", JSONObject(c.terms)),
                    )
                }
                fo.put(path, JSONObject().put("h", e.hash).put("z", e.size).put("m", e.mtime).put("c", arr))
            }
            return JSONObject().put("v", VERSION).put("built", clock()).put("truncated", truncated).put("files", fo).toString()
        }
        var entries: List<Map.Entry<String, FileEntry>> = idx.files.entries.sortedBy { it.key }
        var text = encode(entries, false)
        var truncated = false
        if (text.length > maxIndexBytes) {
            // Over 8 MB: keep the smaller files' chunks (the biggest are usually generated or vendored) until it fits. The
            // others stay as "skipped, too big" entries (no chunks, same size/mtime), so later refreshes do not re-read,
            // re-chunk and re-truncate them until they change.
            truncated = true
            val bySize = entries.sortedBy { it.value.size }
            fun keeping(n: Int): List<Map.Entry<String, FileEntry>> = (
                bySize.take(n) + bySize.drop(n).map { java.util.AbstractMap.SimpleEntry(it.key, FileEntry(SKIPPED_HASH, it.value.size, it.value.mtime, emptyList())) }
                ).sortedBy { it.key }
            var lo = 0
            var hi = bySize.size
            while (lo < hi) {
                val mid = (lo + hi + 1) / 2
                if (encode(keeping(mid), true).length <= maxIndexBytes) lo = mid else hi = mid - 1
            }
            entries = keeping(lo).map { java.util.AbstractMap.SimpleEntry(it.key, it.value) }
            idx.files.clear()
            entries.forEach { idx.files[it.key] = it.value }
            text = encode(entries, true)
        }
        indexDir.mkdirs()
        val tmp = File(indexDir, indexFile(projectId).name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(indexFile(projectId))) { indexFile(projectId).delete(); tmp.renameTo(indexFile(projectId)) }
        idx.truncated = truncated
        idx.bytes = text.length
        idx.builtAt = clock()
    }

    companion object {
        const val MAX_INDEX_BYTES = 8 * 1024 * 1024
        /** Hash of an entry kept without chunks (too big for the file cap or the 8 MB index cap, or not text). */
        const val SKIPPED_HASH = "-"
        private const val VERSION = 1
        private const val K1 = 1.2
        private const val B = 0.75
        private const val SYMBOL_WEIGHT = 3
        private const val WINDOW_LINES = 60

        fun isIgnored(rel: String, ignore: IgnoreRules): Boolean {
            if (ProjectMapBuilder.defaultIgnored(rel) || Workspace.isControlFile(rel)) return true
            val first = rel.substringBefore('/')
            if (first in SKIP_DIRS || rel.split('/').any { it in SKIP_DIRS }) return true
            return ignore.isIgnored(rel) || ignore.isIgnored(rel, isDir = true)
        }

        private val SKIP_DIRS = setOf("build", "node_modules", "dist", "out", "target", "vendor", "venv", ".venv", "__pycache__", ".gradle", ".idea", "coverage", ".next")

        private val TEXT_EXT = setOf(
            "kt", "kts", "java", "ts", "tsx", "js", "jsx", "mjs", "cjs", "py", "go", "rs", "swift", "c", "h", "cc", "cpp", "hpp", "m",
            "dart", "rb", "php", "cs", "scala", "sh", "bash", "lua", "vue", "svelte", "sql", "md", "txt", "gradle", "xml", "json",
            "yaml", "yml", "toml", "html", "css", "scss", "proto",
        )

        fun isIndexable(path: String): Boolean {
            val ext = path.substringAfterLast('.', "").lowercase()
            if (path.endsWith(".min.js") || path.endsWith(".map") || path.endsWith("-lock.json") || path.endsWith("package-lock.json")) return false
            return ext in TEXT_EXT || path.substringAfterLast('/') in setOf("Makefile", "Dockerfile")
        }

        private val KEYWORDS = setOf("if", "for", "while", "when", "switch", "return", "catch", "else", "new", "super", "this", "try", "do")

        private val STOP = setOf(
            "the", "and", "for", "val", "var", "fun", "let", "const", "def", "return", "import", "package", "public", "private",
            "protected", "internal", "static", "final", "this", "that", "with", "from", "into", "null", "true", "false", "new",
            "class", "override", "string", "int", "void", "is", "it", "of", "to", "in", "on", "an", "or", "be", "as", "at", "by",
            "le", "la", "les", "de", "des", "du", "et", "un", "une",
        )

        private val WORD = Regex("[A-Za-z_][A-Za-z0-9_]*|[0-9]{2,}")
        private val CAMEL = Regex("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")

        /** Words of [text]: every identifier lowercased, plus its camelCase / snake_case parts. Stop words dropped. */
        fun tokenize(text: String): List<String> {
            val out = ArrayList<String>()
            for (m in WORD.findAll(text)) {
                val w = m.value
                if (w.length > 64) continue
                val lower = w.lowercase()
                val parts = w.split('_').flatMap { it.split(CAMEL) }.map { it.lowercase() }.filter { it.length >= 2 }
                if (lower.length >= 2 && lower !in STOP) out += lower.trim('_')
                if (parts.size > 1) parts.forEach { if (it !in STOP && it != lower) out += it }
            }
            return out
        }

        fun humps(name: String): String = name.filter { it.isUpperCase() }

        private fun sha1(bytes: ByteArray): String = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }

        fun safeName(id: String): String = id.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifEmpty { "project" }

        private val kindOfWord: (String) -> String = { w ->
            when (w) {
                "fun", "func", "fn", "def", "function", "function*" -> "function"
                "interface", "protocol", "trait" -> "interface"
                "object" -> "object"
                "enum" -> "enum"
                "struct" -> "struct"
                "type", "typealias" -> "type"
                "const", "let", "var", "val" -> "value"
                "mod", "module", "namespace" -> "module"
                else -> "class"
            }
        }
        private val MODS_KT = "(?:(?:public|internal|private|protected|open|abstract|sealed|data|enum|annotation|inline|value|suspend|override|operator|infix|tailrec|external|inner|const|lateinit|actual|expect)\\s+)*"
        private val KT = listOf(
            Regex("^\\s*$MODS_KT(class|interface|object|fun|typealias)\\s+(?:<[^>]*>\\s*)?(?:[A-Za-z0-9_.]+\\.)?([A-Za-z_][A-Za-z0-9_]*)") to kindOfWord,
            Regex("^(?:$MODS_KT)(val|var)\\s+([A-Za-z_][A-Za-z0-9_]*)") to kindOfWord,
        )
        private val JAVA = listOf(
            Regex("^\\s*(?:(?:public|protected|private|static|final|abstract|sealed|non-sealed)\\s+)*(class|interface|enum|record)\\s+([A-Za-z_][A-Za-z0-9_]*)") to kindOfWord,
            Regex("()^\\s+(?:(?:public|protected|private|static|final|abstract|synchronized|native|default)\\s+)+[A-Za-z0-9_<>\\[\\], ?]+\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*\\(") to { _: String -> "function" },
        )
        private val TS = listOf(
            Regex("^\\s*(?:export\\s+)?(?:default\\s+)?(?:declare\\s+)?(?:abstract\\s+)?(?:async\\s+)?(function\\*?|class|interface|type|enum|namespace)\\s+([A-Za-z_$][A-Za-z0-9_$]*)") to kindOfWord,
            Regex("^\\s*(?:export\\s+)?(const|let|var)\\s+([A-Za-z_$][A-Za-z0-9_$]*)\\s*(?::[^=]+)?=\\s*(?:async\\s*)?(?:\\([^)]*\\)|[A-Za-z_$][A-Za-z0-9_$]*)\\s*=>") to { _: String -> "function" },
            Regex("()^\\s+(?:public\\s+|private\\s+|protected\\s+|static\\s+|async\\s+|readonly\\s+)*([A-Za-z_$][A-Za-z0-9_$]*)\\s*\\([^)]*\\)\\s*(?::\\s*[^{]+)?\\{\\s*$") to { _: String -> "function" },
        )
        private val PY = listOf(Regex("^\\s*(?:async\\s+)?(def|class)\\s+([A-Za-z_][A-Za-z0-9_]*)") to kindOfWord)
        private val GO = listOf(Regex("^(func|type)\\s+(?:\\([^)]*\\)\\s*)?([A-Za-z_][A-Za-z0-9_]*)") to { w: String -> if (w == "func") "function" else "type" })
        private val RUST = listOf(Regex("^\\s*(?:pub(?:\\([^)]*\\))?\\s+)?(?:async\\s+)?(?:unsafe\\s+)?(fn|struct|enum|trait|type|mod|impl)\\s+(?:<[^>]*>\\s*)?([A-Za-z_][A-Za-z0-9_]*)") to kindOfWord)
        private val SWIFT = listOf(Regex("^\\s*(?:(?:public|open|final|private|fileprivate|internal|static|override|mutating)\\s+)*(class|struct|enum|protocol|func|actor|extension)\\s+([A-Za-z_][A-Za-z0-9_]*)") to kindOfWord)
        private val DART = listOf(Regex("^\\s*(?:abstract\\s+)?(class|mixin|enum|extension)\\s+([A-Za-z_][A-Za-z0-9_]*)") to kindOfWord)
        private val RUBY = listOf(Regex("^\\s*(def|class|module)\\s+(?:self\\.)?([A-Za-z_][A-Za-z0-9_?!]*)") to kindOfWord)
        private val C = listOf(Regex("()^(?:static\\s+|inline\\s+|extern\\s+)*[A-Za-z_][A-Za-z0-9_ \\t*:<>]*?[ \\t*&]([A-Za-z_][A-Za-z0-9_:~]*)\\s*\\([^;{}]*\\)\\s*(?:const\\s*)?\\{?\\s*$") to { _: String -> "function" })
        private val MD = listOf(Regex("()^#{1,4}\\s+(\\S.{0,80})$") to { _: String -> "heading" })

        private fun rulesFor(path: String): List<Pair<Regex, (String) -> String>>? = when (path.substringAfterLast('.', "").lowercase()) {
            "kt", "kts" -> KT
            "java" -> JAVA
            "ts", "tsx", "js", "jsx", "mjs", "cjs", "vue", "svelte" -> TS
            "py" -> PY
            "go" -> GO
            "rs" -> RUST
            "swift" -> SWIFT
            "dart" -> DART
            "rb" -> RUBY
            "c", "h", "cc", "cpp", "hpp", "m" -> C
            "md" -> MD
            else -> null
        }
    }
}

/** search_code (READ): BM25 search over the project's symbol index. Refreshes the index incrementally first. */
class SearchCodeTool(private val index: SemanticIndex, private val refreshBudgetMs: Long = 15_000) : Tool {
    override val spec = ToolSpec(
        NAME,
        "Search the project's code by meaning words (identifiers, comments): returns the best matching symbols with " +
            "path:lines and a short excerpt. Use it to find where something is implemented before reading files.",
        objectSchema(
            listOf(
                "query" to stringProp("Words to look for, e.g. \"retry network failure provider\""),
                "limit" to intProp("How many results (default 10, max 50)"),
                "path" to stringProp("Only under this folder (project-relative)"),
            ),
            listOf("query"),
        ),
        ToolAccess.READ,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, "Chercher dans le code", Args.parse(call.argumentsJson)?.str("query").orEmpty())

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val args = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", EXPECTED)
        val query = args.str("query")?.takeIf { it.isNotBlank() } ?: return badArgs(NAME, "query is missing", EXPECTED)
        val stats = index.refresh(context.projectId, context.hostWorkspace, refreshBudgetMs)
        val hits = index.search(context.projectId, query, args.int("limit") ?: 10, args.str("path"))
        val note = if (!stats.complete) "\n(index still building: ${stats.files} files so far; results may be incomplete)" else ""
        if (hits.isEmpty()) return ToolOutcome("no match for \"$query\"$note", "code : aucun résultat")
        val body = hits.joinToString("\n\n") { h -> render(context.hostWorkspace, h) }
        return ToolOutcome(body + note, "code : ${hits.size} résultats pour « ${query.take(40)} »")
    }

    private fun render(root: File, h: SemanticIndex.Hit): String {
        val c = h.chunk
        val head = "${c.path}:${c.startLine}-${c.endLine}" + (c.symbol?.let { "  ${c.kind} $it" } ?: "  (${c.kind})")
        val excerpt = runCatching {
            File(root, c.path).useLines { seq -> seq.drop(c.startLine - 1).take(minOf(EXCERPT_LINES, c.endLine - c.startLine + 1)).map { it.take(160) }.toList() }
        }.getOrDefault(emptyList())
        return head + if (excerpt.isEmpty()) "" else "\n" + excerpt.joinToString("\n") { "  $it" }
    }

    companion object {
        const val NAME = "search_code"
        private const val EXCERPT_LINES = 4
        private const val EXPECTED = """{"query": "token budget compaction"}"""
    }
}

/** find_symbol (READ): where a class / function / type is defined, by name (exact, prefix, contains, camel humps). */
class FindSymbolTool(private val index: SemanticIndex, private val refreshBudgetMs: Long = 15_000) : Tool {
    override val spec = ToolSpec(
        NAME,
        "Find where a symbol (class, function, interface, type, value) is defined, by name. Returns path:line and its signature.",
        objectSchema(
            listOf(
                "name" to stringProp("The symbol name or its start, e.g. \"OutlawAgentLoop\" or \"parseDiag\""),
                "kind" to enumProp("Only this kind", listOf("class", "interface", "object", "function", "type", "enum", "struct", "value", "module")),
                "limit" to intProp("How many results (default 30)"),
            ),
            listOf("name"),
        ),
        ToolAccess.READ,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, "Trouver un symbole", Args.parse(call.argumentsJson)?.str("name").orEmpty())

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val args = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", EXPECTED)
        val name = args.str("name")?.takeIf { it.isNotBlank() } ?: return badArgs(NAME, "name is missing", EXPECTED)
        val stats = index.refresh(context.projectId, context.hostWorkspace, refreshBudgetMs)
        val hits = index.findSymbol(context.projectId, name, args.str("kind"), args.int("limit") ?: 30)
        val note = if (!stats.complete) "\n(index still building; results may be incomplete)" else ""
        if (hits.isEmpty()) return ToolOutcome("no symbol named like \"$name\"$note", "symbole : introuvable")
        return ToolOutcome(
            hits.joinToString("\n") { "${it.path}:${it.line}  ${it.kind} ${it.name}  —  ${it.signature}" } + note,
            "symbole « ${name.take(40)} » : ${hits.size}",
        )
    }

    companion object {
        const val NAME = "find_symbol"
        private const val EXPECTED = """{"name": "OutlawAgentLoop"}"""
    }
}
