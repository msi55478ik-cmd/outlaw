package com.jarves.mh.hooks

import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Outlaw 2.0 item 3: keeps the approval channel alive for as long as the app runs — the long-lived endpoint the hooks of
 * every engine talk to. Every [periodMs] it probes the loopback listener (`PING` → `PONG`) and each broker's unix endpoint;
 * a dead one is re-opened, with an exponential backoff while it keeps failing. It never answers an approval itself and
 * never turns a failure into an allow: a hook that cannot reach the app is denied (fail-closed, unchanged).
 */
class ApprovalChannelSupervisor(
    private val probeTcp: () -> Boolean = { probe(ApprovalChannel.port()) },
    private val restartTcp: () -> Int = ApprovalChannel::restartTcp,
    private val dirs: () -> List<File> = ApprovalChannel::brokerDirs,
    private val unixHealthy: (File) -> Boolean = ApprovalUnixEndpoint::healthy,
    private val reopenUnix: (File) -> Boolean = ApprovalUnixEndpoint::ensure,
    private val periodMs: Long = 30_000,
    /**
     * Outlaw 0.1.1 final, item 19 (AUDIT_PERF P2-15): the probe runs only while a broker is polling (a run is live with
     * approvals on). Idle, the loop is suspended: no TCP connection every 30 s for the whole life of the process.
     */
    private val gate: kotlinx.coroutines.flow.Flow<Boolean> = activeBrokers.map { it.isNotEmpty() },
) {
    /** Consecutive failed checks (drives the backoff); 0 = healthy. */
    var failures: Int = 0
        private set
    var restarts: Int = 0
        private set

    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            while (isActive) {
                gate.first { it }
                val ok = checkOnce()
                delay(if (ok) periodMs else Backoff.delayMs(failures))
            }
        }
    }

    fun stop() { job?.cancel(); job = null }

    /** One health pass; true when everything answered (or was re-opened and then answered). */
    fun checkOnce(): Boolean {
        var ok = true
        if (!runCatching(probeTcp).getOrDefault(false)) {
            restarts++
            runCatching(restartTcp)
            ok = runCatching(probeTcp).getOrDefault(false)
        }
        for (d in runCatching(dirs).getOrDefault(emptyList())) {
            if (!unixHealthy(d)) {
                restarts++
                // A false here is « unix sockets not usable » (the hook keeps using the loopback): not a failure.
                runCatching { reopenUnix(d) }
            }
        }
        failures = if (ok) 0 else failures + 1
        return ok
    }

    object Backoff {
        /** 1 s, 2 s, 4 s … capped at 60 s. */
        fun delayMs(failures: Int): Long = (1_000L shl (failures - 1).coerceIn(0, 6)).coerceAtMost(60_000L)
    }

    companion object {
        @Volatile private var shared: ApprovalChannelSupervisor? = null

        /** The brokers polling right now (identity hashes); the supervisor sleeps while it is empty. */
        val activeBrokers = kotlinx.coroutines.flow.MutableStateFlow<Set<Int>>(emptySet())

        fun markActive(broker: Any, on: Boolean) {
            val id = System.identityHashCode(broker)
            activeBrokers.update { if (on) it + id else it - id }
        }

        private val appScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

        /** The app-wide supervisor, started once by the first broker that starts — on a phone only (never in tests). */
        @Synchronized
        fun ensureStarted(): ApprovalChannelSupervisor? {
            if (!ApprovalUnixEndpoint.onRealDevice()) return null
            return (shared ?: ApprovalChannelSupervisor().also { shared = it }).also { it.start(appScope) }
        }

        /** `PING` the loopback listener on [port]; true on `PONG`. */
        fun probe(port: Int, timeoutMs: Int = 2_000): Boolean {
            if (port <= 0) return false
            return runCatching {
                Socket().use { s ->
                    s.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
                    s.soTimeout = timeoutMs
                    s.getOutputStream().apply { write("${ApprovalChannel.PING}\n".toByteArray()); flush() }
                    s.getInputStream().bufferedReader().readLine()?.startsWith(ApprovalChannel.PONG) == true
                }
            }.getOrDefault(false)
        }
    }
}
