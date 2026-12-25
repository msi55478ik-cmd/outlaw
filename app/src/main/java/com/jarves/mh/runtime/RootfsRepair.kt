package com.jarves.mh.runtime

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Failure-safe activation of a rebuilt Linux root while retaining the user's Linux home (and, for a base
 * upgrade, the carried agents/tools: [RootfsCarryOver]). The previous root stays on disk as `backup` until
 * the new one has passed [activate]'s validation AND health check; any failure puts the old root back.
 */
internal object RootfsRepair {
    /** Carry list of a plain repair: only the Linux home. */
    val HOME_ONLY: (File, File) -> List<String> = { _, _ -> listOf("root") }

    /** Thrown when the new root unpacked fine but failed its health check; the old root is back in place. */
    class HealthCheckFailed(message: String) : IllegalStateException(message)

    /** Written into `backup` once the new root has passed every check: from then on the old root is garbage. */
    const val COMMITTED_MARK = ".outlaw-swap-committed"

    fun trashOf(backup: File) = File(backup.parentFile, backup.name + ".trash")

    /**
     * Minor 4: the health check is the commit point. The old root is marked committed and renamed out of the
     * rollback path, then deleted best-effort; a partial delete is retried at the next start, never rolled back onto.
     */
    internal fun commit(backup: File) {
        runCatching { File(backup, COMMITTED_MARK).writeText("1") }
        discardCommitted(backup)
    }

    /** Moves a committed old root to the trash and deletes it there; if the move fails it stays, marked, for next time. */
    private fun discardCommitted(backup: File) {
        val trash = trashOf(backup)
        if (trash.exists()) deleteTree(trash)
        if (!trash.exists() && backup.renameTo(trash)) deleteTree(trash)
    }

    /** Leftovers of a committed swap whose delete was cut short. Best-effort, never throws. */
    fun cleanCommitted(backup: File) {
        runCatching {
            if (File(backup, COMMITTED_MARK).exists()) discardCommitted(backup)
            else trashOf(backup).takeIf { it.exists() }?.let(::deleteTree)
        }
    }

    fun reconcileInterruptedSwap(
        rootfs: File,
        staging: File,
        backup: File,
        validate: (File) -> Boolean,
        carry: (old: File, new: File) -> List<String> = HOME_ONLY,
        /** Minor 5: set when the interrupted swap was a base upgrade, so its new root is health-checked first. */
        healthCheck: ((File) -> String?)? = null,
    ) {
        cleanCommitted(backup)
        if (!backup.exists()) return

        if (!rootfs.exists()) {
            check(backup.renameTo(rootfs)) { "Could not restore the previous Linux environment" }
            deleteTree(staging)
            return
        }

        if (validate(rootfs)) {
            val carried = carry(backup, rootfs)
            carryOver(backup, rootfs, carried)
            check(validate(rootfs)) { "Repaired Linux environment failed validation" }
            val problem = healthCheck?.let { runCatching { it(rootfs) }.getOrElse { e -> e.message ?: "health check failed" } }
            if (problem != null) {
                rollback(rootfs, staging, backup, carried.ifEmpty { listOf("root") })
                throw HealthCheckFailed(problem)
            }
            commit(backup)
            deleteTree(staging)
            return
        }

        rollback(rootfs, staging, backup, carry(rootfs, backup))
    }

    /** Plain repair: swap in [staging], keep only the Linux home. */
    fun activate(
        rootfs: File,
        staging: File,
        backup: File,
        validate: (File) -> Boolean,
    ) = swap(rootfs, staging, backup, validate, HOME_ONLY) { null }

    /**
     * Swaps in [staging], carries [carry]'s paths over from the old root, then requires [validate] and
     * [healthCheck] (null = healthy, else the problem in words) before the old root is deleted.
     */
    fun swap(
        rootfs: File,
        staging: File,
        backup: File,
        validate: (File) -> Boolean,
        carry: (old: File, new: File) -> List<String>,
        healthCheck: (File) -> String?,
    ) {
        require(staging.isDirectory && validate(staging)) {
            "Rebuilt Linux environment failed validation"
        }
        check(!backup.exists()) { "A previous Linux environment repair is still pending" }

        val hadRootfs = rootfs.exists()
        if (hadRootfs) {
            check(rootfs.renameTo(backup)) { "Could not preserve the previous Linux environment" }
        }

        var carried: List<String> = emptyList()
        try {
            check(staging.renameTo(rootfs)) { "Could not activate the rebuilt Linux environment" }
            if (hadRootfs) {
                carried = carry(backup, rootfs)
                carryOver(backup, rootfs, carried)
            }
            check(validate(rootfs)) { "Rebuilt Linux environment failed validation after activation" }
            healthCheck(rootfs)?.let { problem -> throw HealthCheckFailed(problem) }
        } catch (error: Throwable) {
            if (hadRootfs && backup.exists()) {
                runCatching { rollback(rootfs, staging, backup, carried.ifEmpty { listOf("root") }) }
                    .onFailure(error::addSuppressed)
            }
            throw error
        }
        // Committed: nothing after this line may roll back.
        if (hadRootfs) commit(backup)
    }

    /** Moves each carried path from [from] into [to], replacing what the fresh root shipped there. */
    internal fun carryOver(from: File, to: File, paths: List<String>) {
        paths.forEach { relative ->
            val source = File(from, relative)
            if (!RootfsCarryOver.exists(source)) return@forEach
            val target = File(to, relative)
            if (RootfsCarryOver.exists(target)) {
                check(deleteTree(target)) { "Could not replace /$relative in the rebuilt Linux environment" }
            }
            target.parentFile?.mkdirs()
            check(source.renameTo(target)) { "Could not carry /$relative into the rebuilt Linux environment" }
        }
    }

    private fun rollback(rootfs: File, staging: File, backup: File, carried: List<String>) {
        // Give the old root back everything that was moved out of it, then drop the failed root.
        carried.forEach { relative ->
            val moved = File(rootfs, relative)
            val home = File(backup, relative)
            if (RootfsCarryOver.exists(moved) && !RootfsCarryOver.exists(home)) {
                home.parentFile?.mkdirs()
                check(moved.renameTo(home)) { "Could not give /$relative back to the previous Linux environment" }
            }
        }
        if (rootfs.exists() || RootfsCarryOver.isSymlink(rootfs)) {
            check(deleteTree(rootfs)) { "Could not remove the failed Linux environment" }
        }
        check(backup.renameTo(rootfs)) { "Could not restore the previous Linux environment" }
        deleteTree(staging)
    }

    /**
     * Deletes a tree WITHOUT following symbolic links: a Linux root holds absolute and relative links (a
     * person's `ln -s /sdcard ~/sd`), and Kotlin's deleteRecursively would empty their targets.
     */
    internal fun deleteTree(file: File): Boolean {
        val path = file.toPath()
        if (!Files.exists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return true
        return try {
            Files.walkFileTree(
                path,
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        Files.deleteIfExists(file)
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                        Files.deleteIfExists(file)
                        return FileVisitResult.CONTINUE
                    }

                    override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                        Files.deleteIfExists(dir)
                        return FileVisitResult.CONTINUE
                    }
                },
            )
            !Files.exists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)
        } catch (_: IOException) {
            false
        }
    }
}
