package com.jarves.mh.mcp

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

/**
 * v22-mcp R2: config files that carry a bridge token or a server's env (keys) are written owner-only from the first byte:
 * the directory 0700, the file created 0600 before anything is written, then moved into place atomically. The modes are
 * re-applied to an existing file, so a copy left world-readable by an older version is tightened on the next write.
 *
 * v22-mcp R3 (critic R2 NIT): each write goes through its OWN temporary file (`.<name>.<random>.tmp`), so two writers of
 * one file never delete or move each other's copy; a temporary copy is removed when its write fails, and one left by a
 * killed process is swept on a later write once it is [STALE_MS] old.
 */
object OwnerOnlyFiles {
    const val STALE_MS = 60_000L

    fun write(dir: File, name: String, text: String): File {
        dir.mkdirs()
        privateDir(dir)
        sweepStale(dir, name)
        val file = File(dir, name)
        val tmp = try {
            Files.createTempFile(dir.toPath(), ".$name.", ".tmp", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))).toFile()
        } catch (_: UnsupportedOperationException) {
            Files.createTempFile(dir.toPath(), ".$name.", ".tmp").toFile().also { fallback(it, dir = false) }
        }
        try {
            tmp.writeText(text)
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete()
        }
        privateFile(file)
        return file
    }

    private fun sweepStale(dir: File, name: String) {
        val now = System.currentTimeMillis()
        dir.listFiles { f -> f.isFile && f.name.startsWith(".$name.") && f.name.endsWith(".tmp") && now - f.lastModified() > STALE_MS }
            ?.forEach { it.delete() }
    }

    fun privateDir(dir: File) {
        try { Files.setPosixFilePermissions(dir.toPath(), PosixFilePermissions.fromString("rwx------")) } catch (_: Exception) { fallback(dir, dir = true) }
    }

    fun privateFile(file: File) {
        try { Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------")) } catch (_: Exception) { fallback(file, dir = false) }
    }

    private fun fallback(f: File, dir: Boolean) {
        f.setReadable(false, false); f.setReadable(true, true)
        f.setWritable(false, false); f.setWritable(true, true)
        f.setExecutable(false, false); if (dir) f.setExecutable(true, true)
    }
}
