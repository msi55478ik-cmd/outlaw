package com.jarves.mh.ui.engines

import com.jarves.mh.ui.SetupDownloads
import kotlin.math.roundToInt

/**
 * UXV1 (D-UXV1-3): what installing an engine downloads, shown BEFORE the download on the engine rows and the first run
 * (the detail page already said the size; nothing said the time), so a person on 4G knows the cost. Sizes are
 * [SetupDownloads]' pinned archive sizes; OpenCode's is its pinned release archive (HTTP Content-Length read
 * 2026-10-23 for opencode-linux-arm64 v1.19.0). null = nothing to download (built in).
 */
object EngineDownloads {
    /** A modest 4G rate (4 Mbit/s): the estimate errs long, never short. */
    const val RATE_4G_BYTES_PER_SECOND: Long = 500_000L
    const val OPENCODE: Long = 60_493_623L

    fun bytes(id: EngineId): Long? = when (id) {
        EngineId.OUTLAW -> null
        EngineId.OPENCODE -> OPENCODE
        else -> id.agent?.let(SetupDownloads::agent)?.takeIf { it > 0L }
    }

    /** Whole minutes on 4G at [RATE_4G_BYTES_PER_SECOND], at least 1. */
    fun minutesOn4g(bytes: Long): Int = (bytes.toDouble() / RATE_4G_BYTES_PER_SECOND / 60.0).roundToInt().coerceAtLeast(1)

    /** Whole megabytes (10^6, the unit the phone's own storage screen uses), at least 1. */
    fun megabytes(bytes: Long): Int = (bytes / 1_000_000.0).roundToInt().coerceAtLeast(1)
}
