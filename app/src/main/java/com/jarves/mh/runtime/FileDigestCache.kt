package com.jarves.mh.runtime

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * PERF127 #4: the engines hash the whole project before and after every turn (two full-tree SHA-256 walks per turn,
 * repeated on every message). A file whose size and mtime have not changed since it was hashed is not read again.
 * Racy-clean rule (git's): a file whose mtime is within [RACY_WINDOW_MS] of the moment it was hashed is never trusted
 * from the cache, so an edit of the same size inside the same mtime tick is still seen.
 *
 * ARCH-H RV-127 S4: like git, the entry also keeps the inode and the status-change time (ctime). A rewrite that keeps
 * the size and puts the old mtime back (cp -p, unzip, tar x, rsync -t, touch -r) changes the ctime (and a copy over
 * the file by rename changes the inode), so it is hashed again. Where the platform gives neither, the entry falls back
 * to size + mtime as before. Entries of deleted files are dropped every [PRUNE_EVERY] new entries instead of waiting
 * for [MAX_ENTRIES].
 */
internal object FileDigestCache {
    const val RACY_WINDOW_MS = 2_000L
    const val MAX_ENTRIES = 50_000
    const val PRUNE_EVERY = 1_000

    /** inode + ctime (ns) of a file, or null when the platform does not tell. */
    internal data class Identity(val inode: Long, val ctimeNanos: Long)

    private data class Entry(val length: Long, val modified: Long, val identity: Identity?, val hashedAt: Long, val digest: String)
    private val entries = ConcurrentHashMap<String, Entry>()
    private val inserts = AtomicInteger()

    @JvmStatic
    fun digest(file: File, hasher: (File) -> String): String = digest(file, System.currentTimeMillis(), hasher)

    @JvmStatic
    fun digest(file: File, now: Long, hasher: (File) -> String): String {
        val key = file.absolutePath
        val length = file.length()
        val modified = file.lastModified()
        val identity = identityOf(file)
        entries[key]?.let { e ->
            if (e.length == length && e.modified == modified && e.identity == identity && e.hashedAt - modified > RACY_WINDOW_MS) return e.digest
        }
        val value = hasher(file)
        if (entries.size >= MAX_ENTRIES) { pruneMissing(); if (entries.size >= MAX_ENTRIES) entries.clear() }
        // Re-read the stat after hashing: a file changed while it was being read is not cached.
        if (file.length() == length && file.lastModified() == modified && identityOf(file) == identity) {
            if (entries.put(key, Entry(length, modified, identity, now, value)) == null && inserts.incrementAndGet() % PRUNE_EVERY == 0) pruneMissing()
        }
        return value
    }

    /** Drops the entries of files that no longer exist. */
    private fun pruneMissing() {
        entries.keys.removeIf { !File(it).exists() }
    }

    internal fun size(): Int = entries.size

    /**
     * st_ino + st_ctim: android.system.Os.lstat on the phone (st_ctim is API 27, minSdk is 28); on a JVM (the unit
     * tests) the NIO "unix" view; null when neither answers.
     */
    internal fun identityOf(file: File): Identity? =
        runCatching {
            val st = android.system.Os.lstat(file.path)
            Identity(st.st_ino, st.st_ctim.tv_sec * 1_000_000_000L + st.st_ctim.tv_nsec)
        }.getOrNull() ?: runCatching {
            val attrs = java.nio.file.Files.readAttributes(file.toPath(), "unix:ino,ctime", java.nio.file.LinkOption.NOFOLLOW_LINKS)
            val ctime = attrs["ctime"] as java.nio.file.attribute.FileTime
            Identity((attrs["ino"] as Number).toLong(), ctime.to(java.util.concurrent.TimeUnit.NANOSECONDS))
        }.getOrNull()

    @JvmStatic
    fun clear() { entries.clear(); inserts.set(0) }
}
