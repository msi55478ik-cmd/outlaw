package com.jarves.mh.outlaw.ux

import java.io.File

/**
 * Scope 25 / MASTER_SPEC 6.3 — `@path`, `@folder/`, `@url` and `@run` in the composer. Files and folders are read
 * on the phone (no network, ≤ 16 kB per file, a folder = its tree + its first files) and added to the User turn;
 * an `@url` is NOT fetched here: the model is told to use web_fetch, a NETWORK tool that asks in every mode.
 */
object Mentions {
    const val MAX_FILE_BYTES = 16 * 1024
    const val MAX_TREE = 200
    const val FOLDER_FILES = 3
    private val TOKEN = Regex("""(?<![\w@/])@(https?://\S+|[\w./~\-]+[\w/\-])""")
    private val SKIP = setOf(".git", "node_modules", "build", ".gradle", ".outlaw", "__pycache__", ".idea")

    enum class Kind { FILE, FOLDER, URL, RUN, UNKNOWN }
    data class Mention(val raw: String, val kind: Kind, val target: String)
    data class Expanded(val prompt: String, val mentions: List<Mention>)

    fun find(prompt: String, root: File): List<Mention> = TOKEN.findAll(prompt).map { m ->
        val t = m.groupValues[1]
        when {
            t.startsWith("http://") || t.startsWith("https://") -> Mention(m.value, Kind.URL, t)
            t == "run" || t.startsWith("run:") -> Mention(m.value, Kind.RUN, t.removePrefix("run").removePrefix(":"))
            else -> {
                val f = inside(root, t)
                when {
                    f == null -> Mention(m.value, Kind.UNKNOWN, t)
                    f.isDirectory -> Mention(m.value, Kind.FOLDER, t.trimEnd('/'))
                    f.isFile -> Mention(m.value, Kind.FILE, t)
                    else -> Mention(m.value, Kind.UNKNOWN, t)
                }
            }
        }
    }.distinctBy { it.raw }.toList()

    /** The prompt with every resolvable mention's content appended as `<mention>` blocks (the visible text is kept). */
    fun expand(prompt: String, root: File, lastRun: (String) -> String? = { null }): Expanded {
        val found = find(prompt, root)
        if (found.isEmpty()) return Expanded(prompt, found)
        val blocks = found.mapNotNull { m ->
            when (m.kind) {
                Kind.FILE -> inside(root, m.target)?.let { "<mention path=\"${m.target}\">\n${readCapped(it)}\n</mention>" }
                Kind.FOLDER -> inside(root, m.target)?.let { folder(root, it, m.target) }
                Kind.URL -> "<mention url=\"${m.target}\">Not fetched yet: fetch it with web_fetch if you need it (the person is asked first).</mention>"
                Kind.RUN -> lastRun(m.target)?.let { "<mention run=\"${m.target.ifBlank { "dernier" }}\">\n$it\n</mention>" }
                Kind.UNKNOWN -> null
            }
        }
        return Expanded(if (blocks.isEmpty()) prompt else prompt + "\n\n" + blocks.joinToString("\n\n"), found)
    }

    /** Composer completion after `@`: project paths starting with [partial] (folders end with `/`), at most [limit]. */
    fun complete(root: File, partial: String, limit: Int = 20): List<String> {
        val p = partial.removePrefix("@")
        val dirPart = p.substringBeforeLast('/', "")
        val namePart = p.substringAfterLast('/')
        val dir = (if (dirPart.isEmpty()) root.canonicalFile else inside(root, dirPart)) ?: return emptyList()
        val kids = dir.listFiles()?.filter { it.name !in SKIP && it.name.startsWith(namePart, ignoreCase = true) }.orEmpty()
        return kids.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })).take(limit).map {
            val rel = if (dirPart.isEmpty()) it.name else "$dirPart/${it.name}"
            if (it.isDirectory) "$rel/" else rel
        }
    }

    private fun folder(root: File, dir: File, rel: String): String {
        val tree = ArrayList<String>()
        val files = ArrayList<File>()
        val base = root.canonicalFile
        // RV-H8 MUST 3: never descend into a symlinked directory and never list/read an entry whose real path leaves
        // the project (a cloned repo may ship `docs/leak -> /data/data/<pkg>/…`); such entries are simply skipped.
        dir.walkTopDown().onEnter { it == dir || (it.name !in SKIP && !isLink(it) && within(base, it)) }.forEach { f ->
            if (f == dir || tree.size >= MAX_TREE) return@forEach
            if (isLink(f) || !within(base, f)) return@forEach
            tree += f.relativeTo(base).path + if (f.isDirectory) "/" else ""
            if (f.isFile && f.parentFile?.canonicalFile == dir.canonicalFile && files.size < FOLDER_FILES && f.length() <= MAX_FILE_BYTES) files += f
        }
        val top = files.joinToString("\n") { "<file path=\"${it.relativeTo(base).path}\">\n${readCapped(it)}\n</file>" }
        return "<mention folder=\"$rel/\">\n${tree.joinToString("\n")}${if (tree.size >= MAX_TREE) "\n…" else ""}\n$top\n</mention>"
    }

    private fun isLink(f: File): Boolean = runCatching { java.nio.file.Files.isSymbolicLink(f.toPath()) }.getOrDefault(true)

    /** The real path of [f] is [base] or under it. */
    private fun within(base: File, f: File): Boolean = runCatching {
        val c = f.canonicalFile
        c == base || c.path.startsWith(base.path + File.separator)
    }.getOrDefault(false)

    private fun readCapped(f: File): String {
        val bytes = f.inputStream().use { s -> val buf = ByteArray(MAX_FILE_BYTES + 1); val n = s.read(buf); if (n <= 0) ByteArray(0) else buf.copyOf(n) }
        if (bytes.any { it == 0.toByte() }) return "(fichier binaire, ${f.length()} octets)"
        val text = String(bytes.copyOf(minOf(bytes.size, MAX_FILE_BYTES)), Charsets.UTF_8)
        return if (bytes.size > MAX_FILE_BYTES) "$text\n… (coupé à 16 ko sur ${f.length()} octets)" else text
    }

    /** [rel] inside [root] (canonical, no `..` escape), or null. */
    fun inside(root: File, rel: String): File? {
        val base = root.canonicalFile
        val f = File(base, rel.trimEnd('/')).canonicalFile
        return if (f == base || f.path.startsWith(base.path + File.separator)) f.takeIf { it.exists() } else null
    }
}
