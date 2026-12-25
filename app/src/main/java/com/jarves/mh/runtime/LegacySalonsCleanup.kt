package com.jarves.mh.runtime

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * 4.6: Salons is gone from the app. Beta 4.5 could have installed it (Réglages → Moteurs « Salons »): its relay,
 * Postgres and Redis files, its database and its keys. On the first start of 4.6 those are removed, once, and only
 * them — the paths below were written by Salons alone (the Ubuntu system and the person's projects are not touched).
 * Links are deleted as links, never followed. Left on purpose: the « outlaw-salons » account line 4.5 added to the
 * root's /etc/passwd and /etc/group (an unused account with no files; editing those files is riskier than leaving it).
 */
object LegacySalonsCleanup {
    /** Inside the shared Ubuntu rootfs: Salons' own packages and binaries, its data (database, git), its sockets, its marker. */
    val ROOTFS_PATHS = listOf("opt/outlaw/salons", "var/lib/outlaw-salons", "run/salons", ".outlaw-salons-version")
    /** In the app's files: Salons' keys, logs and empty workspace. */
    val FILES_PATHS = listOf("salons")
    /** In the app's cache: the shared Salons log. */
    val CACHE_PATHS = listOf("salons-log")
    const val PREFS = "salons_app"
    private const val DONE = "outlaw/legacy-salons-swept"

    private fun targets(filesDir: File, cacheDir: File, rootfs: File?): List<File> =
        FILES_PATHS.map { File(filesDir, it) } + CACHE_PATHS.map { File(cacheDir, it) } +
            (rootfs?.let { r -> ROOTFS_PATHS.map { File(r, it) } } ?: emptyList())

    /** The Salons paths that still exist (links counted as themselves). */
    fun leftovers(filesDir: File, cacheDir: File, rootfs: File?): List<File> =
        targets(filesDir, cacheDir, rootfs).filter { Files.exists(it.toPath(), LinkOption.NOFOLLOW_LINKS) }

    /** Deletes every Salons path that exists; returns the ones removed. */
    fun sweep(filesDir: File, cacheDir: File, rootfs: File?): List<String> =
        leftovers(filesDir, cacheDir, rootfs).filter { deleteTree(it.toPath()) }.map { it.path }

    /** Once per install, off the main thread: the sweep, then Salons' preferences. */
    fun runOnce(context: Context) {
        val done = File(context.filesDir, DONE)
        if (done.exists()) return
        Thread({
            runCatching {
                // The root's place, whether or not Linux reads as installed right now: a half-finished install or a
                // Linux reset in progress must not mark the sweep done with Salons' files still in the root.
                val rootfs = RuntimeInstaller(context).rootfsDir()
                val root = rootfs.takeIf { it.isDirectory }
                sweep(context.filesDir, context.cacheDir, root)
                context.deleteSharedPreferences(PREFS)
                // Done only once nothing is left; a path that could not go is tried again at the next start.
                if (leftovers(context.filesDir, context.cacheDir, root).isEmpty()) {
                    done.parentFile?.mkdirs()
                    done.writeText("1")
                }
            }
        }, "outlaw-legacy-salons").apply { isDaemon = true }.start()
    }

    private fun deleteTree(root: Path): Boolean = runCatching {
        if (Files.isSymbolicLink(root) || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            Files.deleteIfExists(root)
        } else {
            // walkFileTree does not follow links: a link inside is visited as a file and removed as a link.
            Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult { Files.deleteIfExists(file); return FileVisitResult.CONTINUE }
                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult { Files.deleteIfExists(file); return FileVisitResult.CONTINUE }
                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult { Files.deleteIfExists(dir); return FileVisitResult.CONTINUE }
            })
        }
        !Files.exists(root, LinkOption.NOFOLLOW_LINKS)
    }.getOrDefault(false)
}
