package com.jarves.mh.runtime

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * F4 « Réinitialiser Linux » (Ordinateur): wipes the PRoot Ubuntu so the normal install puts a fresh one back.
 * - It never touches the person's projects: they live in [keep] (filesDir/workspaces), outside the root, and a check
 *   refuses to run when any kept folder is inside the root or the root is not where Outlaw puts it.
 * - Every process the app started is stopped first ([stopProcesses]).
 * - The root is first renamed aside in one step, so the app never sees a half-deleted Linux as installed, then deleted
 *   with no symbolic link ever followed (a link inside the root that points at a project is removed as a link, the
 *   project is untouched). A delete that stops halfway is reported, and the leftover is deleted on the next reset.
 */
class LinuxReset(
    private val runtimeDir: File,
    private val rootfs: File,
    private val keep: List<File>,
    /** Stops the app's processes; returns how many are still alive (0 = all stopped, -1 = could not tell). */
    private val stopProcesses: () -> Int,
) {
    /** Deletes one entry (a seam: tests make one fail to check a reset that stops halfway). */
    internal var delete: (Path) -> Unit = { Files.delete(it) }

    sealed interface Outcome {
        /** The old Linux is gone; [entries] files and folders were deleted. */
        data class Done(val entries: Int) : Outcome
        /** Nothing was deleted (a safety check or the rename failed). */
        data class Refused(val reason: String, val why: Why = Why.UNREADABLE) : Outcome
        /** The old Linux was set aside but not fully deleted: [deleted] of [total] entries. It is not installed any more. */
        data class Partial(val deleted: Int, val total: Int, val reason: String) : Outcome
    }

    /** Critic F4 S5: why a reset was refused, for the person's words (the [Outcome.Refused.reason] stays for logs). */
    enum class Why { LINK, OUTSIDE, OVERLAP, UNREADABLE, MOVE_FAILED, STILL_RUNNING }

    /** [onProgress] (done, total) while deleting; total is 0 while counting. */
    fun reset(onProgress: (Int, Int) -> Unit = { _, _ -> }): Outcome {
        safetyProblem()?.let { return Outcome.Refused(it, whyOf(it)) }
        // Critic F4 R2 S-3: nothing is erased while a process may still write into the root.
        val alive = runCatching { stopProcesses() }.getOrDefault(-1)
        if (alive != 0) return Outcome.Refused("$alive processes could not be stopped", Why.STILL_RUNNING)
        val aside = File(runtimeDir, "${rootfs.name}$ASIDE_MARK${System.currentTimeMillis()}")
        if (rootfs.exists() || Files.isSymbolicLink(rootfs.toPath())) {
            if (!rootfs.renameTo(aside)) return Outcome.Refused("the Linux folder could not be set aside", Why.MOVE_FAILED)
        }
        // This reset's root and any left by an earlier reset that stopped halfway.
        val trash = runtimeDir.listFiles { f -> f.name.startsWith(rootfs.name + ASIDE_MARK) }.orEmpty().toList()
        val total = trash.sumOf { count(it.toPath()) }
        onProgress(0, total)
        var done = 0
        for (t in trash) {
            if (!Files.isSymbolicLink(t.toPath())) t.run { setReadable(true, true); setExecutable(true, true); setWritable(true, true) }
            try {
                Files.walkFileTree(t.toPath(), object : SimpleFileVisitor<Path>() {
                    // Critic F4 M3: Go's module cache, npm and pip leave folders without the owner's write bit; the app
                    // owns them, so it gives itself write and search back before emptying each one (never on a link).
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        // The JDK has already opened [dir]; its sub-folders are opened next, so they get read and search
                        // back here too (critic F4 R2 N-4). A link is never followed nor changed.
                        if (!attrs.isSymbolicLink) dir.toFile().setWritable(true, true)
                        runCatching {
                            Files.newDirectoryStream(dir).use { kids ->
                                kids.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }
                                    .forEach { it.toFile().run { setReadable(true, true); setExecutable(true, true); setWritable(true, true) } }
                            }
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        delete(file)   // a symbolic link is visited as a file and deleted itself, never followed
                        if (++done % PROGRESS_EVERY == 0) onProgress(done, total)
                        return FileVisitResult.CONTINUE
                    }

                    override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                        if (exc != null) throw exc
                        delete(dir)
                        if (++done % PROGRESS_EVERY == 0) onProgress(done, total)
                        return FileVisitResult.CONTINUE
                    }
                })
            } catch (e: IOException) {
                return Outcome.Partial(done, total, e.message ?: e.javaClass.simpleName)
            }
        }
        onProgress(total, total)
        return Outcome.Done(done)
    }

    private fun whyOf(problem: String): Why = when {
        "is a link" in problem -> Why.LINK
        "not in the runtime folder" in problem -> Why.OUTSIDE
        "overlaps" in problem -> Why.OVERLAP
        else -> Why.UNREADABLE
    }

    /** Why the reset must not run, or null. */
    internal fun safetyProblem(): String? {
        val dir = runCatching { runtimeDir.canonicalFile }.getOrNull() ?: return "the runtime folder is unreadable"
        if (Files.isSymbolicLink(rootfs.toPath())) return "the Linux folder is a link"
        val root = File(dir, rootfs.name)
        if (rootfs.absoluteFile.parentFile?.canonicalFile != dir) return "the Linux folder is not in the runtime folder"
        for (k in keep) {
            val kc = runCatching { k.canonicalFile }.getOrNull() ?: continue
            if (kc.toPath().startsWith(root.toPath()) || root.toPath().startsWith(kc.toPath())) {
                return "a kept folder (${k.name}) overlaps the Linux folder"
            }
        }
        return null
    }

    private fun count(p: Path): Int {
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) return 0
        var n = 0
        runCatching {
            Files.walkFileTree(p, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult { n++; return FileVisitResult.CONTINUE }
                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult { n++; return FileVisitResult.CONTINUE }
                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult { n++; return FileVisitResult.CONTINUE }
            })
        }
        return n
    }

    companion object {
        const val ASIDE_MARK = ".reset-"
        private const val PROGRESS_EVERY = 500
    }
}
