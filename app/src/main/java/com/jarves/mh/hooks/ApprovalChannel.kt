package com.jarves.mh.hooks

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * SEC-P5 (P5) — the app↔guest approval channel. The hook script (agy, and Claude Code through it) writes its request
 * file as before, then connects to this loopback socket, sends `WAIT <id> <sha256 of the body it wrote>` and receives the decision on that same
 * connection. No file in the guest is read as an answer, and the « Toujours » list is matched app-side only
 * ([ApprovalBroker] with its app-private list), so nothing a guest process plants can approve a call.
 *
 * The answer written back is exactly what [ApprovalDecisions] recorded (an allow only ever comes from
 * [AllowReplyWriter]); this file builds no reply of its own except "no answer" = deny, via [ApprovalProtocol.denyJson].
 * A guest process that connects too can only learn an answer the person already gave; it cannot cause one.
 */
object ApprovalChannel {
    private val brokers = CopyOnWriteArrayList<ApprovalBroker>()
    @Volatile private var server: ServerSocket? = null
    private val workers = Executors.newCachedThreadPool { r -> Thread(r, "outlaw-approval-channel").apply { isDaemon = true } }
    private val open = AtomicInteger(0)
    private const val MAX_OPEN = 64
    private const val MAX_LINE = 300

    /** The port the hook script must use (baked into [ApprovalProtocol.SCRIPT]); starts the listener on first use. 0 = unavailable (the script denies). */
    @Synchronized
    fun port(): Int {
        server?.takeIf { !it.isClosed }?.let { return it.localPort }
        val s = runCatching { ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")) }.getOrNull() ?: return 0
        server = s
        workers.execute { acceptLoop(s) }
        return s.localPort
    }

    fun register(broker: ApprovalBroker) {
        val path = runCatching { broker.dir.canonicalPath }.getOrDefault(broker.dir.absolutePath)
        brokers.removeAll { runCatching { it.dir.canonicalPath }.getOrDefault(it.dir.absolutePath) == path }
        brokers += broker
        // 2.0 item 3: the same channel on a stable unix socket in the broker's folder (the hook prefers it).
        ApprovalUnixEndpoint.ensure(broker.dir)
    }

    fun unregister(broker: ApprovalBroker) {
        brokers -= broker
        ApprovalUnixEndpoint.close(broker.dir)
    }

    /** Dirs of the registered brokers (the supervisor re-checks their unix endpoints). */
    internal fun brokerDirs(): List<java.io.File> = brokers.map { it.dir }

    /** The supervisor's restart: closes a listener that stopped answering; the next [port] opens a fresh one. */
    @Synchronized
    internal fun restartTcp(): Int {
        runCatching { server?.close() }
        server = null
        return port()
    }

    private fun acceptLoop(s: ServerSocket) {
        while (!s.isClosed) {
            val c = runCatching { s.accept() }.getOrNull() ?: continue
            if (open.incrementAndGet() > MAX_OPEN) { open.decrementAndGet(); runCatching { c.close() }; continue }
            workers.execute { try { serve(c) } finally { open.decrementAndGet(); runCatching { c.close() } } }
        }
    }

    private fun readLine(input: java.io.InputStream): String? {
        val sb = StringBuilder()
        while (sb.length < MAX_LINE) {
            val b = input.read()
            if (b < 0 || b == '\n'.code) return sb.toString()
            sb.append(b.toChar())
        }
        return null
    }

    private val SHA256_HEX = Regex("[0-9a-f]{64}")

    private fun serve(c: Socket) {
        c.soTimeout = 10_000
        serveStreams(c.getInputStream(), c.getOutputStream())
    }

    /** Health check of the channel (2.0 item 3): the supervisor's probe. */
    const val PING = "PING"
    const val PONG = "PONG"

    /**
     * One connection, whatever carries it (the loopback socket, or the unix socket of [ApprovalUnixEndpoint]): `PING`
     * answers `PONG`; `WAIT <id> <sha>` answers the recorded decision or a deny. Anything else gets nothing (= deny).
     */
    internal fun serveStreams(input: java.io.InputStream, output: java.io.OutputStream) {
        val line = runCatching { readLine(input) }.getOrNull()?.trim() ?: return
        if (line == PING) {
            runCatching { output.apply { write("$PONG ${brokers.size}\n".toByteArray(Charsets.UTF_8)); flush() } }
            return
        }
        if (!line.startsWith("WAIT ")) return
        // ARCH-H (RV-125 #3): `WAIT <id> <sha256 of the body the hook wrote>`. An allow is handed out only when the body
        // the app judged (card, « Toujours ») is exactly that one; a request file swapped in between gets no allow.
        // `WAIT <id>` alone (outlaw-ask, an old script) can still read a deny or an Andon answer, never an allow.
        val parts = line.removePrefix("WAIT ").trim().split(' ').filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.size > 2) return
        val sha = parts.getOrNull(1)?.takeIf { SHA256_HEX.matches(it) }
        if (parts.size == 2 && sha == null) return
        val answer = decide(parts[0], bodySha256 = sha) ?: ApprovalProtocol.denyJson("No answer in the Outlaw app; the tool was not run.")
        runCatching {
            output.apply { write((answer.trim() + "\n").toByteArray(Charsets.UTF_8)); flush() }
        }
    }

    /**
     * Waits for the answer to request [id] of whichever broker owns its request file; null = none (deny).
     * [bodySha256] is the sha-256 of the request body the hook itself wrote (ARCH-H, RV-125 #3): an allow is returned
     * only when AllowReplyWriter recorded it for exactly that body; null (not sent) = no allow, ever.
     */
    internal fun decide(id: String, timeoutMs: Long = ApprovalProtocol.WAIT_SECONDS * 1000L, bodySha256: String? = null): String? {
        if (!ApprovalLiveness.isSafeId(id)) return null
        val broker = brokers.firstOrNull { ApprovalLiveness.requestFile(it.dir, id).isFile } ?: return null
        val dir = broker.dir
        // SEC-P5e: a request the app wrote itself (native port, ACP gate) is answered in-process only; the guest never
        // reads its answer here (RV-125 MUST-2 / #5: no answer leaks to a guest WAIT on an app-owned id).
        if (OwnedRequests.isOwned(dir, id)) return null
        // Matches the app-private « Toujours » list at once (and publishes the card) instead of waiting for the next poll.
        runCatching { broker.pollOnce() }
        val answer = ApprovalDecisions.await(dir, id, timeoutMs) { ApprovalLiveness.requestFile(dir, id).isFile } ?: return null
        // SEC-P5e (RV-125 #4): like every reader, an allow is handed out only when AllowReplyWriter recorded it (AllowLedger,
        // consumed: one answer, once); any other allow-shaped answer is refused.
        val o = runCatching { org.json.JSONObject(answer.trim()) }.getOrNull() ?: return null
        // A deny, or an Andon answer (no decision field), passes; any other decision needs the ledger.
        if (o.has("decision") && o.optString("decision") != "deny") {
            // consumeFor removes the entry either way: one answer, once.
            if (bodySha256 == null) { AllowLedger.forget(dir, id); return null }
            if (AllowLedger.consumeFor(dir, id, bodySha256) == null) {
                return ApprovalProtocol.denyJson("The request changed after Outlaw showed it; the tool was not run.")
            }
        }
        return answer
    }

    /** Tests: the guest-side file a hook might have planted is irrelevant here; only [ApprovalDecisions] answers. */
    internal fun brokersForTest(): List<ApprovalBroker> = brokers.toList()
}
