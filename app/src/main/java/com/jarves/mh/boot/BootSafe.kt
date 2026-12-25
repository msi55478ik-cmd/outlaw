package com.jarves.mh.boot

import java.io.File

/**
 * 0.2.5.1: a file read while the app opens never closes the app. When [parse] throws (a file an older version wrote, a
 * half-written file, a format that moved on), the file is moved aside next to itself (« name.unreadable-<time> », kept
 * for the bug report, at most [KEEP_ASIDE] per file) and the read answers [default]; the next write starts a fresh file.
 */
object BootSafe {
    const val KEEP_ASIDE = 3

    fun <T> read(file: File, default: T, parse: (File) -> T): T = try {
        parse(file)
    } catch (t: Throwable) {
        if (t is VirtualMachineError && t !is OutOfMemoryError) throw t
        moveAside(file)
        default
    }

    /** Moves [file] aside (never deletes it); answers the new name, or null when there was nothing to move. */
    fun moveAside(file: File, now: Long = System.currentTimeMillis()): File? = runCatching {
        if (!file.exists()) return@runCatching null
        val aside = File(file.parentFile, file.name + ".unreadable-" + now)
        if (!file.renameTo(aside)) return@runCatching null
        file.parentFile?.listFiles { f -> f.name.startsWith(file.name + ".unreadable-") }
            ?.sortedByDescending { it.name.substringAfterLast('-').toLongOrNull() ?: 0L }
            ?.drop(KEEP_ASIDE)?.forEach { it.deleteRecursively() }
        aside
    }.getOrNull()

    /** Runs one optional start step; a throw is answered by [onError] (default: nothing) and never escapes. */
    inline fun step(name: String, onError: (String, Throwable) -> Unit = { _, _ -> }, block: () -> Unit) {
        try { block() } catch (t: Throwable) { if (t is VirtualMachineError && t !is OutOfMemoryError) throw t; runCatching { onError(name, t) } }
    }
}
