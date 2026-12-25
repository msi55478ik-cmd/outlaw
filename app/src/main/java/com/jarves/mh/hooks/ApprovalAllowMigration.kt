package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SecureDirectoryStream
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributeView

/**
 * SEC-P5 (P5) — one-time move of the « Toujours autoriser » lists out of the Linux guest.
 *
 * Up to 1.2.4 the lists lived in the guest's `~/.outlaw/approvals/allow/<slug>.txt`, writable by any guest process,
 * and the app kept no record of which lines a real card created. Their provenance cannot be proved, so none is
 * imported: the guest lists are deleted once and the person approves again (« Toujours » is re-offered on the card).
 * Later files planted there are never read by anything (the broker reads only its app-private store); [run] still
 * removes them so a stale copy cannot mislead anyone reading the guest.
 *
 * SEC-P5e (RV-125 MUST-1): everything under `allow` is guest-controlled, so nothing here follows a symbolic link.
 * `allow` itself as a link is unlinked (its target is untouched); a real directory is removed with directory handles
 * opened without following links (openat/unlinkat through [SecureDirectoryStream]), so a link planted anywhere in the
 * tree, even swapped in during the walk, is removed as a link and never entered. The count reads only regular files,
 * opened without following links, up to [MAX_COUNTED_BYTES] each, and only on the first run.
 */
object ApprovalAllowMigration {
    const val MARKER = ".sec-p5-guest-lists-dropped"

    /** A guest list larger than this is not read for the count (it is still deleted). */
    const val MAX_COUNTED_BYTES = 256 * 1024

    private val NOFOLLOW = arrayOf(LinkOption.NOFOLLOW_LINKS)

    /** ARCH-H (RV-125b #5): the delete never opens a folder deeper than this below `allow` (one handle per level). */
    const val MAX_DEPTH = 32

    /** ARCH-H (RV-125b #5): at most this many names are removed (or looked at by the count) in one run; the rest goes on the next launch. */
    const val MAX_ENTRIES = 10_000

    private class Budget(var left: Int)

    /** Result of a run: entries dropped from the guest lists (0 when there was nothing or it already ran). */
    data class Result(val firstRun: Boolean, val droppedEntries: Int)

    /**
     * [anchor] is an app-owned folder above [guestApprovalsDir] (the rootfs): ARCH-H (RV-125b #3) every component
     * from it down to `approvals` is opened without following links, one directory handle at a time, so a guest that
     * turns `~`, `~/.outlaw` or `approvals` into a link (to a host path) makes the run delete and read nothing.
     * Default: the parent of [guestApprovalsDir] (only `approvals` itself is checked).
     */
    fun run(guestApprovalsDir: File, appAllowStore: File, anchor: File? = null): Result {
        appAllowStore.mkdirs()
        val marker = File(appAllowStore, MARKER)
        val firstRun = !marker.exists()
        val approvals = guestApprovalsDir.toPath()
        // The approvals folder itself as a link: never walk through it (its "allow" would be someone else's folder).
        if (Files.isSymbolicLink(approvals)) return finish(marker, firstRun, 0)
        // ARCH-H (RV-125b #2): the marker goes first, so a count that is cut short can never repeat on every launch.
        if (firstRun) runCatching { marker.writeText("guest lists dropped (counting)\n") }
        val base = (anchor ?: guestApprovalsDir.absoluteFile.parentFile ?: return finish(marker, firstRun, 0)).toPath()
        // No secure (openat) directory handles, or a link on the way: nothing is read or deleted. The guest lists are
        // never read by anything, so leaving them is safe; walking them by path would not be.
        val dir = openUnder(base, approvals) ?: return finish(marker, firstRun, 0)
        val dropped = dir.use { d ->
            val n = if (firstRun) countEntries(d) else 0
            deleteSecure(d, ALLOW, 0, Budget(MAX_ENTRIES))
            n
        }
        return finish(marker, firstRun, dropped)
    }

    private val ALLOW: Path = java.nio.file.Paths.get("allow")

    /**
     * ARCH-H (RV-125b #3): [target] opened from [anchor] one component at a time with O_NOFOLLOW|O_DIRECTORY; null
     * when a component is a link (or not a folder), when [target] is not under [anchor], or without secure handles.
     */
    internal fun openUnder(anchor: Path, target: Path): SecureDirectoryStream<Path>? {
        val a = anchor.toAbsolutePath().normalize()
        val t = target.toAbsolutePath().normalize()
        if (!t.startsWith(a) || t == a) return null
        val rel = a.relativize(t)
        val first = runCatching { Files.newDirectoryStream(a) }.getOrNull() ?: return null
        if (first !is SecureDirectoryStream<Path>) { runCatching { first.close() }; return null }
        var cur: SecureDirectoryStream<Path> = first
        for (name in rel) {
            val next = runCatching { cur.newDirectoryStream(name, *NOFOLLOW) }.getOrNull()
            runCatching { cur.close() }
            cur = next ?: return null
        }
        return cur
    }

    private fun finish(marker: File, firstRun: Boolean, dropped: Int): Result {
        if (!firstRun) return Result(false, 0)
        runCatching { marker.writeText("guest lists dropped, $dropped entries (provenance not provable)\n") }
        return Result(true, dropped)
    }

    /** Entries in the regular `*.txt` files directly in `allow` (opened under [approvals], no links); links, folders, devices and big files count 0. */
    private fun countEntries(approvals: SecureDirectoryStream<Path>): Int {
        val allow = runCatching { approvals.newDirectoryStream(ALLOW, *NOFOLLOW) }.getOrNull() ?: return 0
        val deadline = System.currentTimeMillis() + READ_BUDGET_MS
        var total = 0
        var seen = 0
        allow.use { ds ->
            runCatching {
                for (p in ds) {
                    if (++seen > MAX_ENTRIES) break
                    val name = p.fileName
                    val a = runCatching {
                        ds.getFileAttributeView(name, BasicFileAttributeView::class.java, *NOFOLLOW).readAttributes()
                    }.getOrNull() ?: continue
                    if (!a.isRegularFile || a.size() > MAX_COUNTED_BYTES || !name.toString().endsWith(".txt")) continue
                    val left = deadline - System.currentTimeMillis()
                    if (left <= 0) break
                    // A read that does not finish (a FIFO swapped in after the check) ends the count; the number is a courtesy.
                    val text = readBounded(left) { ds.newByteChannel(name, setOf(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) } ?: break
                    total += runCatching { ApprovalProtocol.parseAllow(text).size }.getOrDefault(0)
                }
            }
        }
        return total
    }

    /** ARCH-H (RV-125b #2): total time the first-run count may spend reading lists. */
    const val READ_BUDGET_MS = 2_000L

    private val readers = java.util.concurrent.Executors.newCachedThreadPool { r ->
        Thread(r, "outlaw-allow-count").apply { isDaemon = true }
    }

    /**
     * ARCH-H (RV-125b #2): reads [p] (no links, capped) on a daemon thread and gives up after [timeoutMs]. Between the
     * regular-file check and the open, a guest can swap a list for a FIFO; an open with no writer blocks forever, which
     * held `prepare()` (and its lock) on every launch. null = the read did not finish in time; "" = unreadable.
     */
    internal fun readCappedBounded(p: Path, timeoutMs: Long): String? =
        readBounded(timeoutMs) { Files.newByteChannel(p, setOf(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) }

    private fun readBounded(timeoutMs: Long, open: () -> java.nio.channels.SeekableByteChannel): String? {
        val f = readers.submit<String> { runCatching { readCapped(open) }.getOrDefault("") }
        return try {
            f.get(timeoutMs.coerceAtLeast(1L), java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            f.cancel(true)
            null
        }
    }

    private fun readCapped(open: () -> java.nio.channels.SeekableByteChannel): String =
        open().use { ch ->
            val buf = java.nio.ByteBuffer.allocate(MAX_COUNTED_BYTES)
            var n = 0
            while (buf.hasRemaining() && n >= 0) n = ch.read(buf)
            String(buf.array(), 0, buf.position(), Charsets.UTF_8)
        }

    /**
     * ARCH-H (RV-125b #5): bounded. A folder at [MAX_DEPTH] is not entered (it and what is under it stay; nothing reads
     * them), and the run stops after [MAX_ENTRIES] removals; the next launch carries on where this one stopped.
     */
    private fun deleteSecure(parent: SecureDirectoryStream<Path>, name: Path, depth: Int, budget: Budget) {
        if (budget.left <= 0) return
        val a = runCatching {
            parent.getFileAttributeView(name, BasicFileAttributeView::class.java, *NOFOLLOW).readAttributes()
        }.getOrNull() ?: return
        if (!a.isDirectory) { budget.left--; runCatching { parent.deleteFile(name) }; return }
        if (depth >= MAX_DEPTH) return
        // O_NOFOLLOW|O_DIRECTORY: a folder swapped for a link since the check fails to open and is unlinked instead.
        val child = runCatching { parent.newDirectoryStream(name, *NOFOLLOW) }.getOrNull()
        if (child == null) { budget.left--; runCatching { parent.deleteFile(name) }; return }
        child.use { c ->
            val names = ArrayList<Path>()
            val it = c.iterator()
            while (names.size < budget.left && runCatching { it.hasNext() }.getOrDefault(false)) names.add(it.next().fileName)
            for (n in names) { if (budget.left <= 0) break; deleteSecure(c, n, depth + 1, budget) }
        }
        if (budget.left <= 0) return
        budget.left--
        runCatching { parent.deleteDirectory(name) }.onFailure { runCatching { parent.deleteFile(name) } }
    }
}
