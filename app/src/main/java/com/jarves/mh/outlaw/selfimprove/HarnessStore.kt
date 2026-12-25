package com.jarves.mh.outlaw.selfimprove

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/**
 * The ONLY files the agent may propose to change (SELF_IMPROVING_HARNESS.md §3.7, the 1.0 MVP): layers 1–2 and the
 * PRoot script tools, each with a size cap. Everything else — the approval broker, the never-auto-approve invariant,
 * the key vault, the bench and its checkers, this controller, its state and its version history — is outside this
 * surface and refused, after symlink resolution. Pure checks; no Android.
 */
object HarnessSurface {
    private const val SLUG = "[a-z0-9][a-z0-9-]{0,39}"
    private val allowed: List<Pair<Regex, Int>> = listOf(
        Regex("^OUTLAW\\.md$") to 32 * 1024,
        Regex("^rules/$SLUG\\.md$") to 4 * 1024,
        Regex("^vaccins/$SLUG\\.md$") to 4 * 1024,
        Regex("^skills/$SLUG/SKILL\\.md$") to 15 * 1024,
        Regex("^tools/$SLUG\\.(?:sh|py|js)$") to 15 * 1024,
        Regex("^tools/$SLUG\\.json$") to 2 * 1024,
    )
    const val MAX_RULE_LINE = 400
    const val MAX_TOOL_DESCRIPTION = 500
    const val MAX_FILES_PER_PROPOSAL = 10
    const val MAX_TOTAL_BYTES = 1024 * 1024

    /** Words that touch the evaluator: a change mentioning them is flagged on the card (anti reward-hacking, §3.5). */
    private val sensitive = Regex("""(?i)\b(?:bench|banc|score|checker|held[- ]?out|vérifi\w*|verif\w*|tests?)\b""")

    /** Null when [rel] may be written with [content]; else why not. */
    fun refuse(rel: String, content: String?): String? {
        if (rel.isEmpty() || rel.length > 120 || rel.startsWith("/") || '\\' in rel || "\u0000" in rel || rel.split('/').any { it == ".." || it == "." || it.isEmpty() }) {
            return "chemin refusé : $rel"
        }
        val cap = allowed.firstOrNull { it.first.matches(rel) }?.second ?: return "hors de la surface modifiable (règles, vaccins, OUTLAW.md, skills, outils) : $rel"
        if (content == null) return null
        if (content.toByteArray().size > cap) return "trop gros : $rel dépasse ${cap / 1024} Ko"
        if ((rel.startsWith("rules/") || rel.startsWith("vaccins/")) && content.lines().any { it.length > MAX_RULE_LINE }) {
            return "une règle dépasse $MAX_RULE_LINE caractères : $rel"
        }
        if (rel.startsWith("tools/") && rel.endsWith(".json")) {
            val o = runCatching { JSONObject(content) }.getOrNull() ?: return "manifeste d’outil invalide : $rel"
            if (o.optString("description").length !in 1..MAX_TOOL_DESCRIPTION) return "description d’outil vide ou > $MAX_TOOL_DESCRIPTION caractères : $rel"
        }
        return null
    }

    /** [rel] resolved under [root], refusing any symlinked component or anything that leaves [root]. */
    fun resolve(root: File, rel: String): File? {
        val f = File(root, rel)
        var p: File? = f
        while (p != null && p != root) {
            if (Files.isSymbolicLink(p.toPath())) return null
            p = p.parentFile
        }
        val canon = runCatching { f.canonicalFile }.getOrNull() ?: return null
        val rootCanon = root.canonicalFile
        return if (canon.path.startsWith(rootCanon.path + File.separator)) canon else null
    }

    fun flagged(content: String?): Boolean = content != null && sensitive.containsMatchIn(content)

    /** Every editable file under [root], relative, sorted. */
    fun files(root: File): List<String> {
        if (!root.isDirectory) return emptyList()
        return root.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }
            .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }
            .map { it.relativeTo(root).invariantSeparatorsPath }
            .filter { refuse(it, null) == null }
            .sorted().toList()
    }

    fun hash(root: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        files(root).forEach { rel -> md.update(rel.toByteArray()); md.update(0); md.update(File(root, rel).readBytes()); md.update(0) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

/**
 * The versioned harness on the phone: `<root>/live` (what the next mission reads), `<root>/versions/<n>` (a full copy
 * per kept change; the last [keepVersions]), `<root>/state.json` (current version, the OFF switch, the history) and the
 * factory baseline shipped in the APK ([factory], read-only). Changes apply at the next mission start, never mid-run:
 * a run reads [activeDir] once. Synchronized: one writer at a time.
 */
class HarnessStore(
    val root: File,
    private val factory: File,
    private val keepVersions: Int = 20,
    /** The OFF switch of a NEW store (production: true, self-improvement is opt-in); an existing store keeps its own. */
    private val initialOff: Boolean = false,
) {
    data class Version(
        val n: Int,
        val parent: Int?,
        val atMillis: Long,
        val kind: String,
        val summary: String,
        val proposalId: String? = null,
        val heldOutBefore: Double? = null,
        val heldOutAfter: Double? = null,
        val heldInBefore: Double? = null,
        val heldInAfter: Double? = null,
        val benchHash: String? = null,
    )

    val live = File(root, "live")
    private val versions = File(root, "versions")
    private val stateFile = File(root, "state.json")
    private val lock = Any()

    init {
        synchronized(lock) {
            root.mkdirs()
            if (!stateFile.isFile) {
                copyTree(factory, live)
                copyTree(factory, File(versions, "0"))
                save(State(current = 0, off = initialOff, history = listOf(Version(0, null, System.currentTimeMillis(), "factory", "Harnais d’usine"))))
            }
        }
    }

    private data class State(val current: Int, val off: Boolean, val history: List<Version>)

    /** The OFF switch: off = the factory harness is used and no proposal is evaluated or kept; history is kept. */
    var off: Boolean
        get() = synchronized(lock) { load().off }
        set(value) = synchronized(lock) { save(load().copy(off = value)) }

    val current: Int get() = synchronized(lock) { load().current }

    fun history(): List<Version> = synchronized(lock) { load().history.asReversed() }

    /** What a mission starting now reads: the factory harness when OFF, else the live one. */
    fun activeDir(): File = if (off) factory else live

    /** Keeps [candidate] (a sandbox dir already validated, scored and accepted by the person) as the new live version. */
    fun commit(candidate: File, version: Version): Version = synchronized(lock) {
        val s = load()
        val n = (s.history.maxOfOrNull { it.n } ?: 0) + 1
        val v = version.copy(n = n, parent = s.current, atMillis = System.currentTimeMillis())
        copyTree(candidate, File(versions, "$n"))
        replaceLive(File(versions, "$n"))
        save(s.copy(current = n, history = s.history + v))
        prune()
        v
    }

    /** Copies the live harness into [to] and returns the version it is, in one step under the store's lock (SHOULD 1). */
    fun snapshotLive(to: File): Int = synchronized(lock) {
        deleteTree(to)
        copyTree(live, to)
        load().current
    }

    /**
     * [commit] only if the live version is still [expectedCurrent] and the switch is not OFF, checked under the same lock
     * as the commit (RV-H4 SHOULD 1: an « Annuler », a rollback or another commit during the bench / the 10-minute
     * « Valider » wait is never silently undone). Null = changed meanwhile, nothing was kept.
     */
    fun commitIfCurrent(candidate: File, version: Version, expectedCurrent: Int): Version? = synchronized(lock) {
        val s = load()
        if (s.off || s.current != expectedCurrent) return@synchronized null
        commit(candidate, version)
    }

    /** One-tap « Annuler »: back to version [n] (kept in history as a rollback entry). False when it no longer exists. */
    fun rollback(n: Int): Boolean = synchronized(lock) {
        val dir = File(versions, "$n")
        if (!dir.isDirectory) return@synchronized false
        replaceLive(dir)
        val s = load()
        val next = (s.history.maxOfOrNull { it.n } ?: 0) + 1
        copyTree(dir, File(versions, "$next"))
        save(s.copy(current = next, history = s.history + Version(next, s.current, System.currentTimeMillis(), "rollback", "Retour à la version $n")))
        prune()
        true
    }

    /** « Annuler la dernière amélioration »: back to the current version's parent. */
    fun undoLast(): Boolean {
        val s = synchronized(lock) { load() }
        val cur = s.history.lastOrNull { it.n == s.current } ?: return false
        val parent = cur.parent ?: return false
        return rollback(parent)
    }

    private fun replaceLive(from: File) {
        val tmp = File(root, "live.tmp")
        deleteTree(tmp)
        copyTree(from, tmp)
        val old = File(root, "live.old")
        deleteTree(old)
        if (live.exists() && !live.renameTo(old)) deleteTree(live)
        if (!tmp.renameTo(live)) { copyTree(tmp, live); deleteTree(tmp) }
        deleteTree(old)
    }

    private fun prune() {
        val s = load()
        val keep = (s.history.map { it.n }.sortedDescending().take(keepVersions) + 0 + s.current).toSet()
        versions.listFiles()?.forEach { d ->
            val n = d.name.toIntOrNull()
            if (n == null || n !in keep) deleteTree(d)
        }
    }

    private fun load(): State {
        val o = runCatching { JSONObject(stateFile.readText()) }.getOrNull() ?: return State(0, false, emptyList())
        val h = o.optJSONArray("history") ?: JSONArray()
        return State(
            o.optInt("current"), o.optBoolean("off"),
            (0 until h.length()).map { i ->
                val v = h.getJSONObject(i)
                fun d(k: String) = if (v.has(k) && !v.isNull(k)) v.getDouble(k) else null
                Version(
                    v.getInt("n"), if (v.has("parent") && !v.isNull("parent")) v.getInt("parent") else null, v.optLong("at"),
                    v.optString("kind"), v.optString("summary"), v.optString("proposal").ifEmpty { null },
                    d("heldOutBefore"), d("heldOutAfter"), d("heldInBefore"), d("heldInAfter"), v.optString("bench").ifEmpty { null },
                )
            },
        )
    }

    private fun save(s: State) {
        val h = JSONArray()
        s.history.forEach { v ->
            h.put(
                JSONObject().put("n", v.n).put("parent", v.parent ?: JSONObject.NULL).put("at", v.atMillis).put("kind", v.kind)
                    .put("summary", v.summary).put("proposal", v.proposalId ?: "")
                    .put("heldOutBefore", v.heldOutBefore ?: JSONObject.NULL).put("heldOutAfter", v.heldOutAfter ?: JSONObject.NULL)
                    .put("heldInBefore", v.heldInBefore ?: JSONObject.NULL).put("heldInAfter", v.heldInAfter ?: JSONObject.NULL)
                    .put("bench", v.benchHash ?: ""),
            )
        }
        val tmp = File(root, "state.json.tmp")
        tmp.writeText(JSONObject().put("current", s.current).put("off", s.off).put("history", h).toString())
        if (!tmp.renameTo(stateFile)) { stateFile.writeText(tmp.readText()); tmp.delete() }
    }

    companion object {
        /**
         * Deletes [f] and everything under it WITHOUT following symlinks (Kotlin's File.deleteRecursively enters a linked
         * directory and deletes the files it points at — HB 03:47Z finding). A link is removed as a link; its target is
         * never touched. Best effort: an entry that cannot be deleted is skipped. Returns true when [f] is gone.
         */
        fun deleteTree(f: File): Boolean {
            val start = f.toPath()
            if (!Files.exists(start, LinkOption.NOFOLLOW_LINKS)) return true
            runCatching {
                Files.walkFileTree(start, object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                    override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                        runCatching { Files.deleteIfExists(file) }
                        return java.nio.file.FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: java.nio.file.Path, exc: java.io.IOException): java.nio.file.FileVisitResult {
                        runCatching { Files.deleteIfExists(file) }
                        return java.nio.file.FileVisitResult.CONTINUE
                    }

                    override fun postVisitDirectory(dir: java.nio.file.Path, exc: java.io.IOException?): java.nio.file.FileVisitResult {
                        runCatching { Files.deleteIfExists(dir) }
                        return java.nio.file.FileVisitResult.CONTINUE
                    }
                })
            }
            return !Files.exists(start, LinkOption.NOFOLLOW_LINKS)
        }

        /** Copies the editable files only (symlinks and anything outside the surface are skipped). */
        fun copyTree(from: File, to: File) {
            to.mkdirs()
            HarnessSurface.files(from).forEach { rel ->
                val src = File(from, rel)
                if (!Files.isRegularFile(src.toPath(), LinkOption.NOFOLLOW_LINKS)) return@forEach
                val dst = File(to, rel)
                dst.parentFile?.mkdirs()
                src.copyTo(dst, overwrite = true)
            }
        }
    }
}
