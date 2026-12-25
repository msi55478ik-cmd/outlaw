package com.jarves.mh.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL

/**
 * "Is the internet really there" (critique M3, tuned for Ivorian 4G in N-M2). On a prepaid line
 * with zero data or behind a captive portal Android still reports NET_CAPABILITY_INTERNET, so
 * that flag alone lies; on a congested tower a single slow request lies the other way. Rules:
 * - no network at all (Android lost it, or it carries no INTERNET capability) = offline at once;
 * - VALIDATED is a hint, not the verdict: an unvalidated network is still probed;
 * - a probe is a tiny real request (HTTP 204) with a generous 8 s budget;
 * - going offline takes 2 failed probes about 10 s apart, and never while agy traffic arrived in
 *   the last 30 s (a live stream is proof enough); going online takes one success or one stream.
 * Pure rules live here and in [ReachabilityTracker] (unit-tested).
 */
object ReachabilityPolicy {
    const val PROBE_URL = "https://connectivitycheck.gstatic.com/generate_204"
    const val PROBE_TIMEOUT_MILLIS = 8_000
    const val FAILS_BEFORE_OFFLINE = 2
    const val CONFIRM_SPACING_MILLIS = 10_000L
    const val TRAFFIC_GRACE_MILLIS = 30_000L
    private val BACKOFF_MILLIS = longArrayOf(5_000, 10_000, 15_000, 30_000, 60_000)

    /** Delay before probe number [attempt] (0-based) while offline and the probe keeps failing. */
    fun backoffMillis(attempt: Int): Long = BACKOFF_MILLIS[attempt.coerceIn(0, BACKOFF_MILLIS.lastIndex)]

    /** A probe is worth making whenever Android has a network that claims internet (validated or not). */
    fun shouldProbe(hasInternet: Boolean): Boolean = hasInternet
}

/** beta2: whether a LinkProperties update is a new path (pure, AgyFreshConnectionTest). */
object PathChange {
    /** The first report is not a change; afterwards any address gained or lost is (a new IPv6 prefix on 4G re-attach). */
    fun addressesChanged(before: Set<String>, after: Set<String>): Boolean = before.isNotEmpty() && before != after

    /** v2j: what identifies the default network's path beyond its handle: its transports and its specifier (the SIM). */
    fun signatureOf(transports: Set<Int>, specifier: String?): String = transports.sorted().joinToString(",") + "|" + specifier.orEmpty()

    /** v2j: the first report is not a change; afterwards a new transport set or a new specifier (data SIM) is. */
    fun signatureChanged(before: String?, after: String): Boolean = before != null && before != after
}

/** The online/offline state machine with hysteresis; time is passed in so tests drive it. */
class ReachabilityTracker(initiallyOnline: Boolean = true) {
    var online: Boolean = initiallyOnline
        private set
    private var failures = 0
    private var lastTrafficMillis = Long.MIN_VALUE / 2

    /** No usable network at all: offline now, no probe can say otherwise. */
    fun onNoNetwork(): Boolean {
        failures = ReachabilityPolicy.FAILS_BEFORE_OFFLINE
        online = false
        return online
    }

    /** Bytes arrived from agy (or any request succeeded): that is the internet answering. */
    fun onTraffic(nowMillis: Long): Boolean {
        lastTrafficMillis = nowMillis
        failures = 0
        online = true
        return online
    }

    fun onProbe(ok: Boolean, nowMillis: Long): Boolean {
        if (ok) {
            failures = 0
            online = true
        } else {
            failures++
            val recentTraffic = nowMillis - lastTrafficMillis < ReachabilityPolicy.TRAFFIC_GRACE_MILLIS
            if (failures >= ReachabilityPolicy.FAILS_BEFORE_OFFLINE && !recentTraffic) online = false
        }
        return online
    }

    /** Failed probes in a row (0 after a success): the monitor confirms a first failure quickly. */
    val consecutiveFailures: Int get() = failures
}

class ReachabilityMonitor private constructor(
    context: Context,
    private val probe: suspend () -> Boolean = ::probe204,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    // Optimistic at start so a cold launch never flashes "offline"; the probes settle it.
    private val tracker = ReachabilityTracker(initiallyOnline = true)
    private val _online = MutableStateFlow(true)
    val online: StateFlow<Boolean> = _online.asStateFlow()

    @Volatile private var hasInternet = true
    @Volatile private var validated = true
    private val _validatedState = MutableStateFlow(true)
    /** beta2: Android's NET_CAPABILITY_VALIDATED on the default network, as state (the network-drop retry waits on it). */
    val validatedState: StateFlow<Boolean> = _validatedState.asStateFlow()
    private var probeJob: Job? = null
    private val _pathChanges = MutableStateFlow(0L)
    /**
     * beta2: bumps each time Android reports the network path changed (default network lost, a new default network,
     * or its addresses changed, e.g. 4G re-attach with a new IPv6 prefix). Sockets opened on the old path are dead.
     */
    val pathChanges: StateFlow<Long> = _pathChanges.asStateFlow()
    private val _dnsChanges = MutableStateFlow(0L)
    /** v2j: bumps when the default network's DNS servers change on the same path (the guest's resolv.conf follows). */
    val dnsChanges: StateFlow<Long> = _dnsChanges.asStateFlow()
    @Volatile private var lastDns: List<String>? = null
    @Volatile private var lastNetwork: Network? = null
    @Volatile private var lastAddresses: Set<String> = emptySet()
    @Volatile private var lastSignature: String? = null
    @Volatile private var lostSinceAvailable = false

    private fun NetworkCapabilities.transportsSet(): Set<Int> = buildSet {
        listOf(
            NetworkCapabilities.TRANSPORT_CELLULAR, NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_ETHERNET,
            NetworkCapabilities.TRANSPORT_VPN, NetworkCapabilities.TRANSPORT_BLUETOOTH,
        ).forEach { if (hasTransport(it)) add(it) }
    }

    /** Android's own word on the current network, shown as a detail in diagnostics (a hint only). */
    val androidValidated: Boolean get() = validated

    init {
        manager?.let { cm ->
            readCapabilities(cm.activeNetwork?.let(cm::getNetworkCapabilities))
            runCatching {
                cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                        val before = hasInternet to validated
                        readCapabilities(caps)
                        // v2j (dual SIM, 4G): the default network kept its handle but changed transport or subscription
                        // (Wi-Fi ↔ cellular, the data SIM): sockets of the old path are dead, same as a new network.
                        val specifier = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) caps.networkSpecifier?.toString() else null
                        val signature = PathChange.signatureOf(caps.transportsSet(), specifier)
                        val previousSignature = lastSignature
                        lastSignature = signature
                        if (PathChange.signatureChanged(previousSignature, signature)) _pathChanges.value = _pathChanges.value + 1
                        if (before != (hasInternet to validated)) recheck()
                    }

                    override fun onLost(network: Network) {
                        lastSignature = null
                        lostSinceAvailable = true
                        hasInternet = false
                        validated = false
                        _validatedState.value = false
                        lastNetwork = null
                        _pathChanges.value = _pathChanges.value + 1
                        recheck()
                    }

                    override fun onAvailable(network: Network) {
                        val previous = lastNetwork
                        lastNetwork = network
                        // v2j: the network coming back after a loss is a new path too (the guest's DNS servers and agy's
                        // connections are re-made for it), not only a switch from one network to another.
                        val afterLoss = lostSinceAvailable
                        lostSinceAvailable = false
                        if ((previous != null && previous != network) || afterLoss) _pathChanges.value = _pathChanges.value + 1
                    }

                    override fun onLinkPropertiesChanged(network: Network, lp: android.net.LinkProperties) {
                        val addresses = lp.linkAddresses.map { it.address.hostAddress.orEmpty() }.toSet()
                        val before = lastAddresses
                        lastAddresses = addresses
                        if (PathChange.addressesChanged(before, addresses)) _pathChanges.value = _pathChanges.value + 1
                        val dns = lp.dnsServers.map { it.hostAddress.orEmpty() }
                        val dnsBefore = lastDns
                        lastDns = dns
                        if (dnsBefore != null && dnsBefore != dns) _dnsChanges.value = _dnsChanges.value + 1
                    }
                })
            }
        }
        recheck()
    }

    private fun readCapabilities(caps: NetworkCapabilities?) {
        hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        _validatedState.value = validated
    }

    /**
     * agy bytes just arrived: proof of a working line. Cheap enough to call per stream event (a
     * timestamp; the flow only changes when we were offline).
     */
    fun noteTraffic() {
        val now = android.os.SystemClock.elapsedRealtime()
        synchronized(tracker) { tracker.onTraffic(now) }
        if (!_online.value) {
            _online.value = true
            probeJob?.cancel()
        }
    }

    /** Re-probes now (network change, or a request just failed on the network), then backs off while offline. */
    @Synchronized
    fun recheck() {
        probeJob?.cancel()
        probeJob = scope.launch {
            var attempt = 0
            while (true) {
                if (!ReachabilityPolicy.shouldProbe(hasInternet)) {
                    _online.value = synchronized(tracker) { tracker.onNoNetwork() }
                    return@launch // the network callback calls recheck() when something changes
                }
                val ok = runCatching { probe() }.getOrDefault(false)
                val (isOnline, failures) = synchronized(tracker) {
                    tracker.onProbe(ok, android.os.SystemClock.elapsedRealtime()) to tracker.consecutiveFailures
                }
                _online.value = isOnline
                if (ok) return@launch
                // A first failure while online is confirmed ~10 s later before anything flips.
                delay(if (isOnline && failures < ReachabilityPolicy.FAILS_BEFORE_OFFLINE) ReachabilityPolicy.CONFIRM_SPACING_MILLIS else ReachabilityPolicy.backoffMillis(attempt++))
            }
        }
    }

    companion object {
        @Volatile private var instance: ReachabilityMonitor? = null

        fun get(context: Context): ReachabilityMonitor =
            instance ?: synchronized(this) {
                instance ?: ReachabilityMonitor(context.applicationContext).also { instance = it }
            }

        private fun probe204(): Boolean {
            val connection = URL(ReachabilityPolicy.PROBE_URL).openConnection() as HttpURLConnection
            return try {
                connection.connectTimeout = ReachabilityPolicy.PROBE_TIMEOUT_MILLIS
                connection.readTimeout = ReachabilityPolicy.PROBE_TIMEOUT_MILLIS
                connection.instanceFollowRedirects = false // a captive portal answers with a redirect
                connection.useCaches = false
                connection.requestMethod = "HEAD"
                connection.responseCode == HttpURLConnection.HTTP_NO_CONTENT
            } finally {
                connection.disconnect()
            }
        }
    }
}
