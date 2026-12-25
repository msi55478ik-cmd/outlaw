package com.jarves.mh.runtime

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/**
 * Per-turn project checkpoints (0.3 harness): before each request the project is snapshotted,
 * so any earlier turn can be restored in one tap ("Restaurer ici").
 *
 * Content-addressed like a tiny git: file bodies live once under objects/<sha256>, and each
 * checkpoint is a small manifest {path -> sha, size, mtime}. Unchanged files are not re-read
 * (size + mtime match the previous manifest), so a snapshot of an untouched 2,000-file project
 * costs a directory walk, not 2,000 hashes. Dependency and build folders are skipped
 * (node_modules, .git, build, …: [WorkspaceCheckpoints.isIgnoredPath]).
 */
class CheckpointStore(
    private val root: File,
    private val isIgnored: (String) -> Boolean = { WorkspaceCheckpoints.isIgnoredPath(it) },
    private val maxCheckpoints: Int = 240,
    private val maxStoreBytes: Long = 192L * 1024 * 1024,
    private val minKeep: Int = 8,
    private val maxFileBytes: Long = 8L * 1024 * 1024,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Copies a file body into the object store; injectable so tests can make a store fail. */
    private val copyBody: (File, File) -> Unit = { source, target -> source.copyTo(target, overwrite = true) },
) {
    data class Entry(val sha: String, val size: Long, val mtime: Long)

    /**
     * One snapshot. [skipped] holds paths that were present but could not be stored (an I/O error,
     * an unreadable file, a file over the size cap) and folders that could not be listed: a restore
     * never deletes those. [dirs] lists the folders that existed (null in manifests written before
     * 0.3.0, which then get no empty-folder cleanup).
     */
    data class Checkpoint(
        val id: String,
        val label: String,
        val createdAtMillis: Long,
        val files: Map<String, Entry>,
        val skipped: Set<String> = emptySet(),
        val dirs: Set<String>? = null,
    ) {
        val complete: Boolean get() = skipped.isEmpty()

        /** True when [path] was there at snapshot time but is not in [files] (never delete it). */
        fun wasSkipped(path: String): Boolean =
            path in skipped || skipped.any { it.endsWith("/") && path.startsWith(it) }
    }

    /**
     * [safetyId] (F5, AUDIT A P0 #2) is the « Before restore » snapshot taken first: restoring it puts the workspace back
     * as it was before this restore (« Annuler la restauration »).
     */
    data class RestoreResult(val written: List<String>, val deleted: List<String>, val keptSkipped: List<String> = emptyList(), val safetyId: String? = null)

    /** The checkpoint was pruned (retention) or never written: the UI says "expired", not a raw id. */
    class CheckpointExpiredException(val checkpointId: String) : IllegalStateException("checkpoint expired: $checkpointId")

    private class WalkResult(val files: List<Pair<String, File>>, val dirs: Set<String>, val skipped: Set<String>)

    private val objects get() = File(root, "objects")
    private val manifests get() = File(root, "manifests")

    @Synchronized
    fun snapshot(workspace: File, label: String): Checkpoint {
        val last = latest()
        val previous = last?.files.orEmpty()
        // Racy-clean guard (as in git): a file written in the same second as the last snapshot can
        // keep its size and mtime while its bytes changed, so only older files reuse the old hash.
        val trustBefore = (last?.createdAtMillis ?: 0L) - RACY_WINDOW_MS
        val files = LinkedHashMap<String, Entry>()
        val tree = scan(workspace)
        val skipped = tree.skipped.toMutableSet()
        for ((relative, file) in tree.files) {
            val size = file.length()
            val mtime = file.lastModified()
            val known = previous[relative]
            val sha = if (known != null && known.size == size && known.mtime == mtime && mtime < trustBefore && objectFile(known.sha).isFile) {
                known.sha
            } else {
                store(file)
            }
            if (sha == null) {
                // N-B1: a file that could not be stored is recorded as skipped, never dropped silently,
                // so no restore treats it as "created since" and deletes it.
                skipped += relative
                continue
            }
            files[relative] = Entry(sha, size, mtime)
        }
        val created = maxOf(clock(), (last?.createdAtMillis ?: 0L) + 1)
        val id = "%013d-%04x".format(created, (files.hashCode() and 0xffff))
        val checkpoint = Checkpoint(id, label.take(200), created, files, skipped, tree.dirs)
        manifests.mkdirs()
        val target = File(manifests, "$id.json")
        val temp = File(manifests, "$id.json.tmp")
        temp.writeText(toJson(checkpoint).toString())
        if (!temp.renameTo(target)) { target.delete(); temp.renameTo(target) }
        prune()
        return checkpoint
    }

    fun list(): List<Checkpoint> =
        manifests.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            .sortedBy { it.name }
            .mapNotNull { runCatching { fromJson(JSONObject(it.readText())) }.getOrNull() }

    fun latest(): Checkpoint? = manifests.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        .maxByOrNull { it.name }
        ?.let { runCatching { fromJson(JSONObject(it.readText())) }.getOrNull() }

    fun exists(id: String): Boolean = File(manifests, "$id.json").isFile

    fun get(id: String): Checkpoint? = File(manifests, "$id.json").takeIf(File::isFile)
        ?.let { runCatching { fromJson(JSONObject(it.readText())) }.getOrNull() }

    /** Paths that differ between a checkpoint and the workspace now (what a restore would touch). */
    fun diff(id: String, workspace: File): List<String> {
        val checkpoint = get(id) ?: return emptyList()
        val now = scan(workspace).files.toMap()
        val changed = checkpoint.files.filter { (path, entry) ->
            val file = now[path]
            file == null || file.length() != entry.size || (file.lastModified() != entry.mtime && sha256(file) != entry.sha)
        }.keys
        val added = (now.keys - checkpoint.files.keys).filterNot(checkpoint::wasSkipped)
        return (changed + added).sorted()
    }

    /**
     * Puts the workspace back exactly as it was at [id]: rewrites changed files, recreates deleted
     * ones, removes files and empty folders created since. Ignored folders (node_modules, .git…) are
     * left alone, and so is every path the checkpoint recorded as skipped (N-B1): a file that was
     * there but could not be stored is never deleted. The current state is snapshotted first, so a
     * restore can itself be undone. Throws [CheckpointExpiredException] when [id] is gone.
     */
    @Synchronized
    fun restore(id: String, workspace: File): RestoreResult {
        // Critic F4 S2: « Restaurer ici » rewrites the project; a Godot start's quiet window on it waits for the whole restore.
        return com.jarves.mh.runtime.GuestQuiet.writing(workspace) {
            val checkpoint = get(id) ?: throw CheckpointExpiredException(id)
            val safety = snapshot(workspace, "Before restore")
            val written = mutableListOf<String>()
            val deleted = mutableListOf<String>()
            val keptSkipped = mutableListOf<String>()
            val tree = scan(workspace)
            val now = tree.files.toMap()
            checkpoint.dirs?.forEach { dir -> runCatching { safeFile(workspace, dir).mkdirs() } }
            for ((path, entry) in checkpoint.files) {
                val target = safeFile(workspace, path)
                val current = now[path]
                if (current != null && current.length() == entry.size && runCatching { sha256(current) }.getOrNull() == entry.sha) continue
                // CRITIC_F5 M2: never overwrite a file the "Before restore" snapshot could not store (over the size cap,
                // unreadable): « Annuler la restauration » could not bring it back. It stays as it is now.
                // r5: a file over the size cap is not in the scan either (current == null), so its presence is read on disk.
                if ((current != null || target.exists()) && path !in safety.files) {
                    keptSkipped += path
                    continue
                }
                val source = objectFile(entry.sha)
                if (!source.isFile) continue
                target.parentFile?.mkdirs()
                source.copyTo(target, overwrite = true)
                target.setLastModified(entry.mtime)
                written += path
            }
            for (path in now.keys - checkpoint.files.keys) {
                // Only delete what the "Before restore" snapshot holds a copy of, so the undo can bring it back.
                if (checkpoint.wasSkipped(path) || path !in safety.files) {
                    keptSkipped += path
                    continue
                }
                if (safeFile(workspace, path).delete()) deleted += path
            }
            // Minor 4: folders the turn created and that are now empty go too (deepest first).
            val keptDirs = checkpoint.dirs
            if (keptDirs != null) {
                tree.dirs.filter { it !in keptDirs && !checkpoint.wasSkipped("$it/") && !checkpoint.wasSkipped(it) }
                    .sortedByDescending { it.count { c -> c == '/' } }
                    .forEach { dir ->
                        val folder = safeFile(workspace, dir)
                        if (folder.isDirectory && folder.list()?.isEmpty() == true) folder.delete()
                    }
            }
            RestoreResult(written.sorted(), deleted.sorted(), keptSkipped.sorted(), safetyId = safety.id)
        }
    }

    /** A stored file body by content hash, or null when it was pruned or never stored. */
    fun read(sha: String): ByteArray? = objectFile(sha).takeIf(File::isFile)?.let { runCatching { it.readBytes() }.getOrNull() }

    /** Content hash of one workspace file now (null when it does not exist). */
    fun currentSha(workspace: File, path: String): String? =
        safeFile(workspace, path).takeIf(File::isFile)?.let { runCatching { sha256(it) }.getOrNull() }

    /**
     * Puts one file back to a stored version: writes the body of [sha], or deletes the file when
     * [sha] is null (it did not exist in that version). Used by per-file Annuler / Rétablir.
     */
    @Synchronized
    fun writeFile(workspace: File, path: String, sha: String?): Boolean {
        val target = safeFile(workspace, path)
        if (sha == null) return !target.exists() || target.delete()
        val source = objectFile(sha).takeIf(File::isFile) ?: return false
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, ".${target.name}.outlaw-tmp")
        source.copyTo(temp, overwrite = true)
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        return true
    }

    /**
     * Every file a snapshot covers, the folders seen, and what was seen but cannot be covered: files
     * over [maxFileBytes] and folders whose listing failed (recorded with a trailing "/").
     */
    private fun scan(workspace: File): WalkResult {
        if (!workspace.isDirectory) return WalkResult(emptyList(), emptySet(), emptySet())
        val base = workspace.canonicalFile
        val basePath = base.toPath()
        val out = mutableListOf<Pair<String, File>>()
        val dirs = LinkedHashSet<String>()
        val skipped = LinkedHashSet<String>()
        base.walkTopDown()
            .onEnter { dir ->
                val relative = dir.relativeTo(base).invariantSeparatorsPath
                val enter = dir == base || (!isIgnored(relative) &&
                    !Files.isSymbolicLink(dir.toPath()) &&
                    runCatching { dir.canonicalFile.toPath().startsWith(basePath) }.getOrDefault(false))
                if (enter && dir != base) {
                    if (dir.list() == null) skipped += "$relative/" else dirs += relative
                }
                enter && (dir == base || dir.list() != null)
            }
            .onFail { dir, _ -> if (dir != base) skipped += dir.relativeTo(base).invariantSeparatorsPath + "/" }
            .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }
            .forEach { file ->
                val relative = file.relativeTo(base).invariantSeparatorsPath
                if (isIgnored(relative)) return@forEach
                if (file.length() > maxFileBytes) skipped += relative else out += relative to file
            }
        return WalkResult(out, dirs, skipped)
    }

    private fun store(file: File): String? = runCatching {
        val sha = sha256(file)
        val target = objectFile(sha)
        if (!target.isFile) {
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, "${target.name}.tmp")
            try {
                copyBody(file, temp)
                if (!temp.renameTo(target)) error("rename failed")
            } finally {
                temp.delete()
            }
        }
        sha
    }.getOrNull()

    /**
     * Retention (N-M6): keeps at most [maxCheckpoints] snapshots (about 100 turns: one before and one
     * after each) and drops the oldest while the object store is over [maxStoreBytes], always keeping
     * the newest [minKeep]. Restore points that go are reported as expired by the UI.
     */
    private fun prune() {
        var all = manifests.listFiles { f -> f.name.endsWith(".json") }.orEmpty().sortedBy { it.name }
        var removed = false
        if (all.size > maxCheckpoints) {
            all.take(all.size - maxCheckpoints).forEach(File::delete)
            all = all.drop(all.size - maxCheckpoints)
            removed = true
        }
        val sizes = HashMap<String, Long>()
        objects.listFiles().orEmpty().forEach { shard -> shard.listFiles().orEmpty().forEach { sizes[it.name] = it.length() } }
        var total = sizes.values.sum()
        if (total > maxStoreBytes && all.size > minKeep) {
            val shas = all.map { f -> runCatching { fromJson(JSONObject(f.readText())) }.getOrNull()?.files?.values?.map(Entry::sha)?.toSet().orEmpty() }
            val refs = HashMap<String, Int>()
            shas.forEach { set -> set.forEach { refs[it] = (refs[it] ?: 0) + 1 } }
            var index = 0
            while (total > maxStoreBytes && all.size - index > minKeep) {
                all[index].delete()
                for (sha in shas[index]) {
                    val left = (refs[sha] ?: 1) - 1
                    refs[sha] = left
                    if (left == 0) total -= sizes[sha] ?: 0L
                }
                index++
                removed = true
            }
        }
        if (!removed) return
        val referenced = list().flatMap { it.files.values.map(Entry::sha) }.toHashSet()
        objects.listFiles().orEmpty().forEach { shard ->
            shard.listFiles().orEmpty().forEach { obj -> if (obj.name !in referenced) obj.delete() }
            if (shard.listFiles().isNullOrEmpty()) shard.delete()
        }
    }

    private fun objectFile(sha: String) = File(File(objects, sha.take(2)), sha)

    private fun safeFile(root: File, relative: String): File {
        require(relative.isNotBlank() && !relative.startsWith('/') && !relative.split('/').contains("..")) { "Unsafe path" }
        return File(root, relative)
    }

    private fun toJson(c: Checkpoint) = JSONObject()
        .put("id", c.id).put("label", c.label).put("createdAt", c.createdAtMillis)
        .put("files", JSONArray().apply {
            c.files.forEach { (path, e) -> put(JSONArray().put(path).put(e.sha).put(e.size).put(e.mtime)) }
        })
        .put("skipped", JSONArray(c.skipped.toList()))
        .apply { c.dirs?.let { put("dirs", JSONArray(it.toList())) } }

    private fun fromJson(o: JSONObject): Checkpoint {
        val files = LinkedHashMap<String, Entry>()
        val array = o.getJSONArray("files")
        for (i in 0 until array.length()) {
            val row = array.getJSONArray(i)
            files[row.getString(0)] = Entry(row.getString(1), row.getLong(2), row.getLong(3))
        }
        fun strings(key: String): Set<String>? = o.optJSONArray(key)?.let { a -> (0 until a.length()).map(a::getString).toSet() }
        return Checkpoint(o.getString("id"), o.optString("label"), o.getLong("createdAt"), files, strings("skipped").orEmpty(), strings("dirs"))
    }

    companion object {
        private const val RACY_WINDOW_MS = 3_000L

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
