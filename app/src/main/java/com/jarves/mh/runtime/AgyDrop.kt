package com.jarves.mh.runtime

/**
 * B4H2 (Guest 2026-10-28: agy turns dropped after 10m27s, 20m50s, 11m46s and 4m24s with agy's own « There was a network
 * issue connecting to the server », the first one while the foreground service was up): nothing in Outlaw's code was
 * found that cuts agy's connection, so the in-app log now says, at each such drop, what the next one needs to tell its
 * cause — how long the turn ran and since agy's last byte, the phone's network at that moment (validated or not,
 * Wi-Fi or mobile, IPv4/IPv6), how many network and DNS changes happened during the turn, whether Outlaw was in the
 * foreground, Doze / battery saver / data saver, and agy's own last network line from its log (masked).
 */
internal data class AgyDropContext(
    val turnMs: Long,
    val sinceLastByteMs: Long,
    /** « validated wifi », « not validated cellular », « none »… */
    val network: String,
    /** « IPv4+IPv6 », « IPv6 », « IPv4 », or « no address ». */
    val addresses: String,
    val pathChanges: Long,
    val dnsChanges: Long,
    val foreground: Boolean,
    val deviceIdle: Boolean,
    val powerSave: Boolean,
    val dataSaver: Boolean,
    val agyLog: String?,
)

/** The log line for [c]: one line, bounded. */
internal fun agyDropLine(c: AgyDropContext): String = buildString {
    append("drop context: turn ").append(agyDuration(c.turnMs))
    append(" · last agy byte ").append(agyDuration(c.sinceLastByteMs)).append(" before the drop")
    append(" · network ").append(c.network).append(" (").append(c.addresses).append(')')
    append(" · ").append(c.pathChanges).append(" network change and ").append(c.dnsChanges).append(" DNS change during the turn")
    append(" · app in the ").append(if (c.foreground) "foreground" else "background")
    append(" · doze ").append(if (c.deviceIdle) "on" else "off")
    append(" · battery saver ").append(if (c.powerSave) "on" else "off")
    append(" · data saver ").append(if (c.dataSaver) "on" else "off")
    c.agyLog?.takeIf { it.isNotBlank() }?.let { append(" · agy log: ").append(it.replace('\n', ' ').take(AGY_DROP_LOG_MAX)) }
}

private const val AGY_DROP_LOG_MAX = 300

private fun agyDuration(ms: Long): String {
    val s = (ms.coerceAtLeast(0L) / 1000)
    return if (s < 60) "$s s" else "${s / 60} min ${s % 60} s"
}

/** Words of agy's log (Go's and gRPC's) that name a network or server failure. */
private val AGY_LOG_NETWORK_WORDS = listOf(
    "rpc error", "unavailable", "goaway", "http2", "stream error", "connection reset", "connection refused", "connection abort",
    "broken pipe", "eof", "i/o timeout", "deadline exceeded", "dial tcp", "dial udp", "no route to host", "network is unreachable",
    "network is down", "tls", "status 50", "status code 50", "503", "502", "500 internal", "network issue",
)

private val AGY_LOG_EMAIL = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")

/** agy's own last network line in [log] (its log file's tail for this turn), masked and bounded; null when none. */
internal fun agyLogNetworkLine(log: String): String? {
    val line = log.lineSequence().map(String::trim).lastOrNull { l -> AGY_LOG_NETWORK_WORDS.any { l.contains(it, ignoreCase = true) } } ?: return null
    val masked = com.jarves.mh.outlaw.connect.KeyDetector.redact(line).replace(AGY_LOG_EMAIL, "<email>")
    return if (masked.length <= AGY_DROP_LOG_MAX) masked else masked.take(AGY_DROP_LOG_MAX - 1) + "…"
}

/** B4H2: the phone's side of [AgyDropContext], read when a turn drops (never throws: an unreadable field is « ? »). */
internal object AgyDropProbe {
    data class Marks(val startedAt: Long, val pathChanges: Long, val dnsChanges: Long)

    fun marks(context: android.content.Context, now: Long = System.currentTimeMillis()): Marks = runCatching {
        val r = ReachabilityMonitor.get(context)
        Marks(now, r.pathChanges.value, r.dnsChanges.value)
    }.getOrDefault(Marks(now, 0L, 0L))

    fun context(context: android.content.Context, marks: Marks, lastByteAt: Long, agyLog: String?, now: Long = System.currentTimeMillis()): AgyDropContext {
        val cm = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        val network = runCatching { cm?.activeNetwork }.getOrNull()
        val caps = runCatching { network?.let { cm?.getNetworkCapabilities(it) } }.getOrNull()
        val link = runCatching { network?.let { cm?.getLinkProperties(it) } }.getOrNull()
        val transports = caps?.let { c ->
            listOfNotNull(
                "wifi".takeIf { c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) },
                "cellular".takeIf { c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) },
                "ethernet".takeIf { c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) },
                "vpn".takeIf { c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) },
            ).joinToString("+").ifEmpty { "other" }
        }
        val validated = caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val addrs = link?.linkAddresses.orEmpty().map { it.address }
        val v4 = addrs.any { it is java.net.Inet4Address }
        val v6 = addrs.any { it is java.net.Inet6Address && !it.isLinkLocalAddress }
        val reach = runCatching { ReachabilityMonitor.get(context) }.getOrNull()
        val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
        val me = android.app.ActivityManager.RunningAppProcessInfo()
        val foreground = runCatching { android.app.ActivityManager.getMyMemoryState(me); me.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND }.getOrDefault(false)
        return AgyDropContext(
            turnMs = now - marks.startedAt,
            sinceLastByteMs = now - lastByteAt,
            network = if (transports == null) "none" else (if (validated) "validated " else "not validated ") + transports,
            addresses = when { v4 && v6 -> "IPv4+IPv6"; v6 -> "IPv6"; v4 -> "IPv4"; else -> "no address" },
            pathChanges = ((reach?.pathChanges?.value ?: marks.pathChanges) - marks.pathChanges).coerceAtLeast(0L),
            dnsChanges = ((reach?.dnsChanges?.value ?: marks.dnsChanges) - marks.dnsChanges).coerceAtLeast(0L),
            foreground = foreground,
            deviceIdle = runCatching { pm?.isDeviceIdleMode == true }.getOrDefault(false),
            powerSave = runCatching { pm?.isPowerSaveMode == true }.getOrDefault(false),
            dataSaver = runCatching { cm?.restrictBackgroundStatus == android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED }.getOrDefault(false),
            agyLog = agyLog,
        )
    }
}
