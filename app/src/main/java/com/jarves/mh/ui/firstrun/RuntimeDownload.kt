package com.jarves.mh.ui.firstrun

import com.jarves.mh.ui.StartupStage

/** S2: what the Linux download step shows. The bytes come from the real installer (.part files resume with Range). */
enum class DownloadPhase { NOT_STARTED, DOWNLOADING, WEAK_NETWORK, INTERRUPTED, INSTALLING }

data class RuntimeDownloadUi(
    val phase: DownloadPhase,
    val downloaded: Long = 0L,
    val total: Long? = null,
    val fraction: Float = 0f,
    /** UXV1: the measured download rate (bytes/s), null until it is known. */
    val bytesPerSecond: Long? = null,
) {
    /** Seconds left at the measured rate, null when the rate or the total is unknown. */
    val secondsLeft: Long? get() {
        val rate = bytesPerSecond?.takeIf { it > 0L } ?: return null
        val left = (total ?: return null) - downloaded
        return if (left <= 0L) null else (left + rate - 1) / rate
    }
    val canResume: Boolean get() = phase == DownloadPhase.INTERRUPTED
    val canStart: Boolean get() = phase == DownloadPhase.NOT_STARTED
}

object RuntimeDownload {
    /** No new byte for this long while downloading reads as a weak network, not as a hang. */
    const val STALL_MS: Long = 15_000L

    fun ui(
        stage: StartupStage,
        progress: Float,
        bytes: Pair<Long, Long>?,
        online: Boolean,
        pendingBytes: Long,
        stalledMs: Long,
    ): RuntimeDownloadUi {
        val downloading = bytes != null && bytes.second > 0L && bytes.first < bytes.second
        return when (stage) {
            StartupStage.INSTALLING -> when {
                !online -> RuntimeDownloadUi(DownloadPhase.WEAK_NETWORK, bytes?.first ?: pendingBytes, bytes?.second, progress)
                downloading && stalledMs >= STALL_MS -> RuntimeDownloadUi(DownloadPhase.WEAK_NETWORK, bytes.first, bytes.second, progress)
                downloading -> RuntimeDownloadUi(DownloadPhase.DOWNLOADING, bytes.first, bytes.second, progress)
                else -> RuntimeDownloadUi(DownloadPhase.INSTALLING, bytes?.first ?: 0L, bytes?.second, progress)
            }
            StartupStage.ERROR -> RuntimeDownloadUi(DownloadPhase.INTERRUPTED, maxOf(pendingBytes, bytes?.first ?: 0L), bytes?.second, progress)
            else -> if (pendingBytes > 0L) {
                RuntimeDownloadUi(DownloadPhase.INTERRUPTED, pendingBytes, null, 0f)
            } else {
                RuntimeDownloadUi(DownloadPhase.NOT_STARTED)
            }
        }
    }

    /** An interrupted download that stopped on a lost network starts again by itself once the network is back. */
    fun shouldAutoResume(ui: RuntimeDownloadUi, online: Boolean, stoppedOffline: Boolean): Boolean =
        ui.phase == DownloadPhase.INTERRUPTED && online && stoppedOffline
}

/**
 * UXV1 (install progress): the download rate measured from the byte counter itself — an average over the samples of
 * the last [windowMs] (a 4G link swings a lot from one 128 KB chunk to the next). Null until [minSpanMs] of samples
 * exist, so the screen never shows an invented speed or time.
 */
class TransferRate(private val windowMs: Long = 8_000L, private val minSpanMs: Long = 2_000L) {
    private val samples = ArrayDeque<Pair<Long, Long>>()

    fun sample(bytes: Long, atMs: Long) {
        if (samples.isNotEmpty() && bytes < samples.last().first) samples.clear() // a restart
        samples.addLast(bytes to atMs)
        while (samples.size > 2 && atMs - samples.first().second > windowMs) samples.removeFirst()
    }

    fun bytesPerSecond(): Long? {
        if (samples.size < 2) return null
        val (b0, t0) = samples.first()
        val (b1, t1) = samples.last()
        val span = t1 - t0
        if (span < minSpanMs || b1 <= b0) return null
        return (b1 - b0) * 1_000L / span
    }
}
