package com.jarves.mh.runtime

/**
 * Builds the guest's /etc/resolv.conf from Android's DNS servers. glibc reads at most three
 * nameservers; scoped IPv6 addresses (fe80::1%wlan0) are dropped because the guest has no such
 * interface name. IPv4 servers come first; public resolvers fill in when nothing usable is left.
 * Never returns an empty file: OpenCode deadlocks at startup under PRoot when resolv.conf is empty.
 */
internal fun resolverConfig(addresses: List<String>): String {
    val usable = addresses.map { it.trim() }
        .filter { it.isNotEmpty() && '%' !in it }
        .distinct()
        .sortedBy { if (':' in it) 1 else 0 }
    val servers = (usable + FALLBACK_DNS).distinct().take(3)
    return servers.joinToString("\n", postfix = "\n") { "nameserver $it" }
}

/**
 * b4h1: what to write over [current] for Android's [addresses], or null to keep [current]. While Android reports no
 * usable server (no network for Outlaw, or a background app cut off), a file with real servers is kept: shrinking it to
 * the public fallbacks could outlive the outage when the same network comes back with no DNS change to rewrite it.
 */
internal fun resolverUpdate(current: String?, addresses: List<String>): String? {
    val usable = addresses.map { it.trim() }.filter { it.isNotEmpty() && '%' !in it }
    val currentHasReal = current.orEmpty().lineSequence().map(String::trim)
        .filter { it.startsWith("nameserver") }
        .any { it.removePrefix("nameserver").trim() !in FALLBACK_DNS }
    return if (usable.isEmpty() && currentHasReal) null else resolverConfig(addresses)
}

private val FALLBACK_DNS = listOf("8.8.8.8", "1.1.1.1")
