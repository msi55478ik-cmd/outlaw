package com.jarves.mh.runtime

import android.app.ActivityManager
import android.content.Context

/**
 * Outlaw 0.1.1 J — perf audit P0-3: from Android 14 the system never sends TRIM_MEMORY_RUNNING_LOW/CRITICAL, so every
 * « free memory » action Outlaw had (diagnostics caches, the encode cache, warm engines, earlier compaction) never ran on
 * recent 3–4 Go phones. Outlaw reads the memory itself — when a message is sent and when the app leaves the screen — and
 * answers with the same trim levels; on a phone under 6 Go the encode cache is 1 M characters, not 8 M.
 */
object MemoryProbe {
    /** The trim level the reading amounts to: 15 (critical) when the system says low memory, 10 under 1.5 × its threshold. */
    fun levelFor(availMem: Long, threshold: Long, lowMemory: Boolean): Int? = when {
        lowMemory -> RUNNING_CRITICAL
        threshold > 0 && availMem < threshold + threshold / 2 -> RUNNING_LOW
        else -> null
    }

    /** The reading now (null = no pressure, or nothing readable). */
    fun read(context: Context): Int? = runCatching {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        levelFor(info.availMem, info.threshold, info.lowMemory)
    }.getOrNull()

    /** The encode cache's bound for a phone with [totalMem] bytes (unknown = the small bound). */
    fun encodeCacheMaxChars(totalMem: Long): Long = if (totalMem < LOW_MEMORY_TOTAL_BYTES) LOW_MEMORY_ENCODE_CHARS else FULL_ENCODE_CHARS

    fun totalMem(context: Context): Long = runCatching {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        info.totalMem
    }.getOrDefault(0L)

    const val RUNNING_LOW = 10
    const val RUNNING_CRITICAL = 15
    const val LOW_MEMORY_TOTAL_BYTES = 6L * 1024 * 1024 * 1024
    const val LOW_MEMORY_ENCODE_CHARS = 1_000_000L
    const val FULL_ENCODE_CHARS = 8_000_000L
}
