package com.jarves.mh.atelier

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The Atelier's versioned files on the phone (app-private, never inside the guest Linux):
 *
 * - `<root>/live/…` — what the app and the next run read (`theme.json`, `loop.json`, `prompts/<id>.md`);
 *   an absent file means « the shipped default ».
 * - `<root>/versions/<n>.json` — the whole Atelier after change n (path → text), for « revenir à cette version »;
 *   the last [keepVersions] plus version 0 (the factory state: nothing changed).
 * - `<root>/history.json` — one [Change] per version (who, what, the before/after of the file it touched).
 *
 * Every write validates first ([AtelierSchema]); an invalid value keeps the old one and returns [Result.Invalid] with
 * the reasons. One writer at a time (synchronized). The theme is applied live from [state] (no restart); the loop
 * settings, prompts and skills are read by the next run.
 */
class AtelierStore(
    val root: File,
    private val schema: AtelierSchema,
    private val clock: () -> Long = System::currentTimeMillis,
    private val keepVersions: Int = 50,
) {
    data class Change(
        val n: Int,
        val atMillis: Long,
        /** "person", or "agent:<engine>" (the engine that asked, e.g. agent:antigravity). */
        val author: String,
        /** set | delete | undo | revert | factory */
        val kind: String,
        val summary: String,
        /** The file touched; "*" for a whole-Atelier revert. */
        val path: String,
        val before: String?,
        val after: String?,
        /** For an undo: the change it cancelled; for a revert: the version restored. */
        val target: Int? = null,
    )

    /** What the UI observes: the live theme and loop, the newest change and the version counter. */
    data class Snapshot(
        val tokens: DesignTokens,
        val loop: LoopConfig,
        val current: Int,
        val last: Change?,
        /** Bumped on every applied change (prompts and skills read it to know they must reload). */
        val revision: Long,
    )

    sealed interface Result {
        data class Applied(val change: Change) : Result
        /** Nothing changed: the value was already this one. */
        data object Unchanged : Result
        data class Invalid(val reasons: List<String>) : Result {
            val message: String get() = reasons.joinToString(" ; ")
        }
    }

    val live = File(root, "live")
    private val versions = File(root, "versions")
    private val historyFile = File(root, "history.json")
    private val lock = Any()
    private val _state: MutableStateFlow<Snapshot>

    init {
        synchronized(lock) {
            live.mkdirs(); versions.mkdirs()
            if (!historyFile.isFile) {
                saveHistory(listOf(Change(0, clock(), "person", "factory", "Atelier d’origine", "*", null, null)))
                writeVersion(0, emptyMap())
            }
        }
        _state = MutableStateFlow(snapshot(0L))
    }

    val state: StateFlow<Snapshot> = _state.asStateFlow()

    /** The live text of [path], or null when it is the shipped default. */
    fun read(path: String): String? = synchronized(lock) { file(path)?.takeIf { it.isFile }?.readText() }

    /** Every customised file (path → text), sorted. */
    fun files(): Map<String, String> = synchronized(lock) { liveFiles() }

    /** Newest first. */
    fun history(): List<Change> = synchronized(lock) { loadHistory().asReversed() }

    fun change(n: Int): Change? = synchronized(lock) { loadHistory().firstOrNull { it.n == n } }

    /** Validates without writing: the normalized text (or null for a delete), or why it is refused. */
    fun check(path: String, content: String?): AtelierSchema.Verdict = schema.validate(path, content)

    /** Writes [content] at [path] (null = back to the default) after validation, as a new version. */
    fun apply(path: String, content: String?, author: String, summary: String): Result = synchronized(lock) {
        when (val v = schema.validate(path, content)) {
            is AtelierSchema.Verdict.Invalid -> Result.Invalid(v.reasons)
            is AtelierSchema.Verdict.Ok -> commit(path, v.normalized, author, if (v.normalized == null) "delete" else "set", summary, null)
        }
    }

    /**
     * « Annuler » on change [n]: its file goes back to what it was before [n] (validated again — a value that was valid
     * then is valid now unless the invariants grew stricter, in which case the file goes back to the default).
     */
    fun undo(n: Int, author: String = "person"): Result = synchronized(lock) {
        val c = loadHistory().firstOrNull { it.n == n } ?: return@synchronized Result.Invalid(listOf("changement $n introuvable"))
        if (c.path == "*" || c.kind == "factory") return@synchronized revertTo(c.target ?: 0, author)
        val back = c.before?.takeIf { schema.validate(c.path, it) is AtelierSchema.Verdict.Ok }
        commit(c.path, back, author, "undo", "Annulé : ${c.summary}", n)
    }

    /** « Revenir à cette version »: the whole Atelier as it was after version [n], recorded as a new version. */
    fun revertTo(n: Int, author: String = "person"): Result = synchronized(lock) {
        val snap = readVersion(n) ?: return@synchronized Result.Invalid(listOf("version $n introuvable (seules les $keepVersions dernières sont gardées)"))
        val valid = snap.filter { (p, t) -> schema.validate(p, t) is AtelierSchema.Verdict.Ok }
        val before = liveFiles()
        if (before == valid) return@synchronized Result.Unchanged
        live.listFiles().orEmpty().forEach { deleteTree(it) }
        valid.forEach { (p, t) -> writeLive(p, t) }
        record("*", JSONObject(before).toString(), JSONObject(valid).toString(), author, "revert", "Retour à la version $n", n)
    }

    private fun commit(path: String, normalized: String?, author: String, kind: String, summary: String, target: Int?): Result {
        val before = file(path)?.takeIf { it.isFile }?.readText()
        if (before == normalized) return Result.Unchanged
        if (normalized == null) file(path)?.let { f -> f.delete(); pruneEmptyDirs(f.parentFile) } else writeLive(path, normalized)
        return record(path, before, normalized, author, kind, summary, target)
    }

    private fun record(path: String, before: String?, after: String?, author: String, kind: String, summary: String, target: Int?): Result {
        val h = loadHistory()
        val n = (h.maxOfOrNull { it.n } ?: 0) + 1
        val c = Change(n, clock(), author.take(60), kind, summary.replace('\n', ' ').trim().take(200).ifEmpty { path }, path, before, after, target)
        writeVersion(n, liveFiles())
        val kept = (h + c).let { all -> if (all.size > keepVersions + 1) listOf(all.first()) + all.takeLast(keepVersions) else all }
        saveHistory(kept)
        val keep = kept.map { it.n }.toSet()
        versions.listFiles().orEmpty().forEach { f -> if (f.name.removeSuffix(".json").toIntOrNull() !in keep) f.delete() }
        _state.value = snapshot(_state.value.revision + 1)
        return Result.Applied(c)
    }

    private fun snapshot(revision: Long): Snapshot {
        val tokens = read(AtelierInvariants.THEME)?.let { (DesignTokensSchema.parse(it) as? DesignTokensSchema.Parsed.Ok)?.tokens } ?: DesignTokens.DEFAULT
        val loop = read(AtelierInvariants.LOOP)?.let { (LoopConfigSchema.parse(it) as? LoopConfigSchema.Parsed.Ok)?.config } ?: LoopConfig()
        val h = synchronized(lock) { loadHistory() }
        return Snapshot(tokens, loop, h.lastOrNull()?.n ?: 0, h.lastOrNull()?.takeIf { it.kind != "factory" }, revision)
    }

    private fun file(path: String): File? = if (AtelierInvariants.isSurface(path)) File(live, path) else null

    private fun liveFiles(): Map<String, String> {
        if (!live.isDirectory) return emptyMap()
        return live.walkTopDown().onEnter { !java.nio.file.Files.isSymbolicLink(it.toPath()) }
            .filter { it.isFile && !java.nio.file.Files.isSymbolicLink(it.toPath()) }
            .map { it.relativeTo(live).invariantSeparatorsPath }
            .filter { AtelierInvariants.isSurface(it) }
            .sorted().associateWith { File(live, it).readText() }
    }

    private fun writeLive(path: String, text: String) {
        val f = File(live, path)
        f.parentFile?.mkdirs()
        atomic(f, text)
    }

    private fun pruneEmptyDirs(dir: File?) {
        var d = dir
        while (d != null && d != live && d.isDirectory && d.list().isNullOrEmpty()) { d.delete(); d = d.parentFile }
    }

    private fun writeVersion(n: Int, files: Map<String, String>) = atomic(File(versions, "$n.json"), JSONObject(files).toString())

    private fun readVersion(n: Int): Map<String, String>? {
        val o = runCatching { JSONObject(File(versions, "$n.json").readText()) }.getOrNull() ?: return null
        return o.keys().asSequence().associateWith { o.optString(it) }
    }

    private fun loadHistory(): List<Change> {
        val a = runCatching { JSONArray(historyFile.readText()) }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            fun s(k: String) = if (o.has(k) && !o.isNull(k)) o.optString(k) else null
            Change(
                o.optInt("n"), o.optLong("at"), o.optString("author"), o.optString("kind"), o.optString("summary"), o.optString("path"),
                s("before"), s("after"), if (o.has("target") && !o.isNull("target")) o.optInt("target") else null,
            )
        }
    }

    private fun saveHistory(h: List<Change>) {
        val a = JSONArray()
        h.forEach { c ->
            a.put(
                JSONObject().put("n", c.n).put("at", c.atMillis).put("author", c.author).put("kind", c.kind).put("summary", c.summary)
                    .put("path", c.path).put("before", c.before ?: JSONObject.NULL).put("after", c.after ?: JSONObject.NULL)
                    .put("target", c.target ?: JSONObject.NULL),
            )
        }
        atomic(historyFile, a.toString())
    }

    private fun atomic(f: File, text: String) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, ".${f.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
    }

    private fun deleteTree(f: File) {
        com.jarves.mh.outlaw.selfimprove.HarnessStore.deleteTree(f)
    }

    companion object {
        fun dir(filesDir: File): File = File(filesDir, "outlaw/atelier")
    }
}
