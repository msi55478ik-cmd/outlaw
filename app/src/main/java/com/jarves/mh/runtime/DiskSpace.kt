package com.jarves.mh.runtime

import java.io.File

/**
 * G9: not enough free storage for an install; thrown before anything is downloaded or unpacked, so a full phone gets
 * a clear message instead of a raw I/O error and a half-written root. [message] is the user's language.
 */
class InstallNoSpace(val neededBytes: Long, val freeBytes: Long, message: String) : IllegalStateException(message)

/** G9: the free-storage check every install runs before it writes. */
object DiskSpace {
    /** Kept free beyond what the install itself writes (apt, logs, the app's own files). */
    const val MARGIN_BYTES: Long = 150L * 1024 * 1024

    /** Bytes the app can still write under [dir] (its nearest existing parent); unknown = no limit. */
    fun freeBytes(dir: File): Long {
        var existing: File? = dir
        while (existing != null && !existing.exists()) existing = existing.parentFile
        return runCatching { android.os.StatFs((existing ?: dir).absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
    }

    /**
     * Bytes a bundle needs: what is left of its download, its unpacked size (every installer bundle states it since
     * FIX128; a caller passing 0 counts only the download, never a guessed ratio), and [MARGIN_BYTES].
     */
    fun neededForBundle(compressedBytes: Long, uncompressedBytes: Long, alreadyDownloaded: Long): Long =
        (compressedBytes - alreadyDownloaded).coerceAtLeast(0L) + uncompressedBytes.coerceAtLeast(0L) + MARGIN_BYTES

    fun megabytes(bytes: Long): Long = (bytes.coerceAtLeast(0L) + 1024L * 1024 - 1) / (1024L * 1024)
}
