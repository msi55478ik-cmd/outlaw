package com.jarves.mh.runtime

import android.content.SharedPreferences
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.lang.ref.WeakReference
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * v2k: one engine CLI session kept warm between two messages of the same chat (Claude Code, DeepSeek Harness, the ACP
 * engines). The same contract as agy's [AgyWarmSession]: [key] is a sha-256 of what must be identical for a reuse,
 * [conversation] the fingerprint of the chat's user side the session already holds. No prompt text and no environment
 * value is kept here.
 */
internal interface CliWarmHandle {
    val key: String
    val conversation: String?
    val isAlive: Boolean

    /** Clean shutdown: stdin closed, the process (group) stopped, the session's own files and helpers freed. */
    fun shutdown()

    /** The session went into the pool (an ACP link slows its stdout polling there). */
    fun onParked() {}

    /** The session left the pool for a turn. */
    fun onTaken() {}
}

/**
 * v2k: the warm pool of one engine, generalised from [AgyWarmPool] (agy keeps its own pool, unchanged): one parked
 * session at most, shut down after [idleTimeoutMillis] without a message, on another chat/model/mode/environment, on
 * « Arrêter » and on [shutdown]; and across engines one warm CLI on the phone at a time, agy aside ([WarmCliSessions]).
 *
 * A warm turn must get the CLI's liveness answer within [firstAnswerTimeoutMillis] of the CLI's own time (the person's
 * approval wait never counts); otherwise the session is shut down and the message runs in a fresh process, exactly as
 * before v2k ([confirm]). One silence switches warm reuse off for this app run; [rememberVerdicts] keeps it per installed
 * CLI version across app runs (2 strikes), like [PrefsAgyWarmVerdicts]. UNVERIFIED on a real phone.
 */
internal class CliWarmPool<S : CliWarmHandle>(
    /** Engine id for the verdicts and the cross-engine rule (claude, dsh, cursor, copilot, hermes, openclaw). */
    val engine: String,
    val idleTimeoutMillis: Long = AgyWarmPool.IDLE_TIMEOUT_MILLIS,
    val firstAnswerTimeoutMillis: Long = AgyWarmPool.FIRST_EVENT_TIMEOUT_MILLIS,
    /** Critic R3 S1: monotonic (a wall-clock change never stretches or skips the idle time). */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    @Volatile private var silentThisRun = false
    @Volatile private var verdicts: AgyWarmVerdicts? = null
    @Volatile private var installedVersion: () -> String = { "" }
    private var parked: S? = null
    @Volatile private var parkedAtMillis = 0L
    private var idleTimer: ScheduledFuture<*>? = null
    /**
     * Bumped by every [shutdown] (engine switch, sign-out, key delete, « Libérer », trim, another engine's turn): a turn
     * that started before it never parks its process afterwards ([park]), so a warm session never outlives those events.
     */
    private val epoch = AtomicLong()
    /** Who this pool belongs to in [WarmCliSessions] (the bridge, so its own turn never shuts its own pool). */
    @Volatile internal var hubOwner: Any = this
    private val timer: ScheduledExecutorService by lazy {
        // Critic R3 N2: a cancelled idle task leaves the queue at once (it holds the shut session's references).
        ScheduledThreadPoolExecutor(1) { r -> Thread(r, "$engine-warm-idle").apply { isDaemon = true } }.apply { removeOnCancelPolicy = true }
    }

    /** True once this engine stayed silent warm in this app run, or its installed version is remembered as silent. */
    val warmUnsupported: Boolean
        get() = silentThisRun || version()?.let { v -> runCatching { verdicts?.isUnsupported(v) == true }.getOrDefault(false) } == true

    /** The saved verdicts and the installed CLI version (read at each use: an update counts as a new version). */
    fun rememberVerdicts(store: AgyWarmVerdicts, cliVersion: () -> String) {
        verdicts = store
        installedVersion = cliVersion
    }

    private fun version(): String? = runCatching { installedVersion().trim() }.getOrNull()?.takeIf(String::isNotEmpty)

    /** A warm turn worked: this version's silence count is cleared. */
    fun markWorks() {
        val v = version() ?: return
        runCatching { verdicts?.works(v) }
    }

    @Synchronized
    private fun recordSilence() {
        if (silentThisRun) return
        silentThisRun = true
        version()?.let { v -> runCatching { verdicts?.strike(v) } }
    }

    /**
     * The parked session for exactly this [key] and chat [conversation], taken out of the pool (the caller owns it for
     * this turn), or null. A parked session for anything else is shut down.
     */
    fun take(key: String, conversation: String?): S? {
        val session = synchronized(this) { cancelIdleTimer(); parked.also { parked = null } } ?: return null
        val matches = !warmUnsupported && session.key == key && conversation != null &&
            session.conversation == conversation && session.isAlive
        if (matches) {
            session.onTaken()
            return session
        }
        runCatching { session.shutdown() }
        return null
    }

    /** The pool's epoch when a turn starts; that turn hands it back to [park]. */
    fun turnEpoch(): Long = epoch.get()

    /**
     * Keeps [session] warm after a good turn; shut down after [idleTimeoutMillis] without use. [turnEpoch] is
     * [turnEpoch()] read when the turn started: if a [shutdown] landed since (sign-out, key delete, engine switch…), the
     * session is shut down instead of parked.
     */
    fun park(session: S, turnEpoch: Long) {
        if (warmUnsupported || !session.isAlive) {
            runCatching { session.shutdown() }
            return
        }
        var stale = false
        val previous = synchronized(this) {
            if (epoch.get() != turnEpoch) {
                stale = true
                return@synchronized null
            }
            val old = parked?.takeIf { it !== session }
            parked = session
            parkedAtMillis = clock()
            cancelIdleTimer()
            idleTimer = runCatching { timer.schedule({ expireIfIdle(session) }, idleTimeoutMillis, TimeUnit.MILLISECONDS) }.getOrNull()
            old
        }
        if (stale) {
            runCatching { session.shutdown() }
            return
        }
        previous?.let { runCatching { it.shutdown() } }
        session.onParked()
        WarmCliSessions.parked(hubOwner)
    }

    /** Caller holds the pool lock. */
    private fun cancelIdleTimer() {
        idleTimer?.cancel(false)
        idleTimer = null
    }

    internal fun expireIfIdle(session: S) {
        val expired = synchronized(this) {
            if (parked !== session) return
            val idleFor = clock() - parkedAtMillis
            if (idleFor < idleTimeoutMillis) {
                // Critic R2 N3: woken early (timer drift): try again for the rest of the idle time, never more than the timeout.
                idleTimer = runCatching {
                    timer.schedule({ expireIfIdle(session) }, (idleTimeoutMillis - idleFor).coerceIn(1L, idleTimeoutMillis), TimeUnit.MILLISECONDS)
                }.getOrNull()
                return
            }
            parked = null
            idleTimer = null
            session
        }
        runCatching { expired.shutdown() }
    }

    /**
     * The end of a warm turn's liveness check: [answered] keeps the session (its version's silence count is cleared at
     * the turn's end by [markWorks]); otherwise it is shut down and, unless « Arrêter » ended the wait ([stopped]), warm
     * reuse is switched off for this app run and the silence counted for this version. Returns [answered].
     */
    fun confirm(session: S, answered: Boolean, stopped: Boolean): Boolean {
        if (answered) return true
        if (!stopped) recordSilence()
        runCatching { session.shutdown() }
        return false
    }

    /** A fresh process gave no answer with its input open: no warm reuse for this engine in this app run. */
    fun markUnsupported() {
        recordSilence()
        shutdown()
    }

    /** The fresh process for this message, unless « Arrêter » already landed (typically during the warm wait). */
    fun <P> freshUnlessStopped(stopped: () -> Boolean, spawn: () -> P): P {
        if (stopped()) throw AgyStoppedBeforeSpawn()
        return spawn()
    }

    /** Ends the parked session only if it has been idle for at least [idleMillis] (Android 14+ BACKGROUND). */
    fun shutdownIfIdleFor(idleMillis: Long): Boolean {
        val session = synchronized(this) {
            val s = parked ?: return false
            if (clock() - parkedAtMillis < idleMillis) return false
            parked = null
            cancelIdleTimer()
            s
        }
        runCatching { session.shutdown() }
        return true
    }

    /** Ends the parked session, if any (« Arrêter », engine switch, sign-out, key delete, memory trim). */
    fun shutdown() {
        val session = synchronized(this) {
            epoch.incrementAndGet()
            cancelIdleTimer()
            parked.also { parked = null }
        } ?: return
        runCatching { session.shutdown() }
    }

    @Synchronized
    internal fun parkedSession(): S? = parked

    companion object {
        /** Critic N5: a random salt per app process, so the key cannot be tested offline against a guessed secret. */
        private val KEY_SALT: ByteArray = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }

        /**
         * sha-256 of a per-process random salt and what must be identical for a reuse; no raw value is kept, and the
         * key means nothing outside this app process.
         */
        @JvmStatic
        fun key(projectId: String, model: String, effort: String, mode: String, environment: Map<String, String>, vararg extra: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(KEY_SALT)
            fun add(value: String) {
                digest.update(value.toByteArray(Charsets.UTF_8))
                digest.update(0)
            }
            add(projectId); add(model); add(effort); add(mode)
            environment.toSortedMap().forEach { (k, v) -> add(k); add(v) }
            extra.forEach(::add)
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        /**
         * Blocks until a complete line written past [offset] of [outputFile] satisfies [isAnswer] (a stderr line or a
         * half-written line never does). False when the process ends without one, [timeoutMillis] of the CLI's own time
         * passes first, or [stopped] turns true (« Arrêter » ends the wait at once). The person's approval wait
         * ([waitingOnPerson]) never counts. Same loop as [AgyWarmPool.awaitOutput], with the answer test as a parameter.
         */
        @JvmStatic
        fun awaitLine(
            process: Process,
            outputFile: File,
            offset: Long,
            timeoutMillis: Long,
            isAnswer: (String) -> Boolean,
            stopped: () -> Boolean = { false },
            waitingOnPerson: () -> Boolean = { false },
            pollMillis: Long = 50,
            clock: () -> Long = System::currentTimeMillis,
            sleep: (Long) -> Unit = { Thread.sleep(it) },
        ): Boolean = awaitLineEnd(process, outputFile, offset, timeoutMillis, isAnswer, stopped, waitingOnPerson, pollMillis, clock, sleep) >= 0

        /**
         * [awaitLine], returning the byte offset just past the answer line (where this turn's own output starts: a
         * leftover line of the previous turn written before it is never read as this turn's), or -1 without an answer.
         */
        @JvmStatic
        fun awaitLineEnd(
            process: Process,
            outputFile: File,
            offset: Long,
            timeoutMillis: Long,
            isAnswer: (String) -> Boolean,
            stopped: () -> Boolean = { false },
            waitingOnPerson: () -> Boolean = { false },
            pollMillis: Long = 50,
            clock: () -> Long = System::currentTimeMillis,
            sleep: (Long) -> Unit = { Thread.sleep(it) },
        ): Long {
            var silentMillis = 0L
            var lastTick = clock()
            var read = offset
            val line = ByteArrayOutputStream()
            fun scan(): Long {
                while (true) {
                    val length = outputFile.length()
                    if (length <= read) return -1
                    val chunk = runCatching {
                        RandomAccessFile(outputFile, "r").use { file ->
                            file.seek(read)
                            val buffer = ByteArray(minOf(length - read, SCAN_CHUNK_BYTES).toInt())
                            val count = file.read(buffer)
                            if (count <= 0) ByteArray(0) else buffer.copyOf(count)
                        }
                    }.getOrDefault(ByteArray(0))
                    if (chunk.isEmpty()) return -1
                    val chunkStart = read
                    read += chunk.size
                    for (index in chunk.indices) {
                        val b = chunk[index]
                        if (b == NEWLINE) {
                            if (isAnswer(line.toString(Charsets.UTF_8.name()))) return chunkStart + index + 1
                            line.reset()
                        } else if (line.size() < MAX_LINE_BYTES) {
                            line.write(b.toInt())
                        }
                    }
                }
            }
            while (true) {
                scan().let { if (it >= 0) return it }
                if (!process.isAlive) return scan()
                if (stopped()) return -1
                val now = clock()
                val step = (now - lastTick).coerceAtLeast(0L)
                lastTick = now
                if (!waitingOnPerson()) silentMillis += step
                if (silentMillis >= timeoutMillis) return -1
                try {
                    sleep(pollMillis)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return -1
                }
            }
        }

        private const val SCAN_CHUNK_BYTES: Long = 64L * 1024
        private const val MAX_LINE_BYTES: Int = 4 * 1024 * 1024
        private const val NEWLINE: Byte = 0x0A
    }
}

/**
 * v2k: a warm CLI that speaks over its stdin and the native launcher's output file (Claude Code stream-json, the dsh
 * SDK's JSON-RPC). [offset] is how far earlier turns read [outputFile]; [conversation] is the chat fingerprint after the
 * last good turn; [wireSessionId] is the CLI-side session id the next turn must address (dsh) or report (Claude).
 * [resources] (a turn gateway the CLI's environment points at) live as long as the process and close with it.
 */
internal class ProcessWarmSession(
    override val key: String,
    val process: Process,
    val outputFile: File,
    @Volatile var offset: Long,
    @Volatile override var conversation: String?,
    @Volatile var wireSessionId: String? = null,
    private val resources: List<AutoCloseable> = emptyList(),
) : CliWarmHandle {
    @Volatile var turns: Int = 1

    /** Model round-trips this process has run over all its turns (Claude Code's `num_turns`; critic S5). */
    @Volatile var rounds: Int = 0

    override val isAlive: Boolean get() = process.isAlive

    /**
     * stdin is closed at once (the CLI's input loop ends); the rest of [AgyWarmPool.shutdownProcess] (wait, SIGTERM,
     * SIGKILL) and the resources run on their own thread, so a caller on the main thread (engine switch, trim) never
     * waits on a PRoot.
     */
    override fun shutdown() {
        runCatching { process.outputStream.close() }
        Thread({
            AgyWarmPool.shutdownProcess(process)
            resources.forEach { runCatching { it.close() } }
        }, "cli-warm-shutdown").apply { isDaemon = true }.start()
    }
}

/**
 * v2k: every warm CLI pool of the app (and agy's, registered by the view model), so that the phone keeps one warm CLI
 * at a time (plus agy's own warm session, which keeps its PERF127 rules: at most two resident engines until a trim or
 * the idle timeout) and the app-wide events (engine switch, sign-out, key delete, « Libérer », memory trim)
 * reach all of them. Owners are held weakly (a finished view model or test never keeps a pool alive).
 */
internal object WarmCliSessions {
    private class Member(owner: Any, val cli: Boolean, val shutdown: () -> Unit, val shutdownIfIdle: (Long) -> Boolean) {
        val owner = WeakReference(owner)
    }

    private val members = CopyOnWriteArrayList<Member>()

    /**
     * [owner]: the bridge whose warm session [shutdown] ends. [cli] false for agy, whose own sign-out, key and
     * cross-engine rules stay where they are (AntigravityRuntimeBridge, PERF127); it still gets the app-wide events
     * (engine switch, « Libérer », memory trim), which agy's own wiring already ends it on.
     */
    fun register(owner: Any, cli: Boolean, shutdown: () -> Unit, shutdownIfIdle: (Long) -> Boolean) {
        members.removeAll { it.owner.get().let { o -> o == null || o === owner } }
        members += Member(owner, cli, shutdown, shutdownIfIdle)
    }

    /** [owner]: the bridge the pool belongs to (a turn of that bridge never shuts its own pool). */
    fun register(pool: CliWarmPool<*>, owner: Any) {
        pool.hubOwner = owner
        register(owner, cli = true, shutdown = pool::shutdown, shutdownIfIdle = pool::shutdownIfIdleFor)
    }

    /** [owner]'s pool just parked a session: every other engine's warm CLI goes (one warm CLI on the phone). */
    fun parked(owner: Any) = shutdownOthers(owner)

    /**
     * A turn of [owner] (a bridge) starts: every other engine's warm CLI goes. A runtime that keeps no warm process
     * (Outlaw's own engine, OpenCode…) is not a member and shuts nothing.
     */
    fun turnStarting(owner: Any) {
        if (live().any { it.owner.get() === owner }) shutdownOthers(owner)
    }

    private fun live(): List<Member> {
        members.removeAll { it.owner.get() == null }
        return members.toList()
    }

    /**
     * Only the CLI pools: agy's warm session keeps exactly its PERF127 rules (the v2k brief: agy behaviour-identical), so
     * at most agy + one CLI are warm at once; an agy turn still ends the warm CLI.
     */
    private fun shutdownOthers(owner: Any) = live().filter { it.cli && it.owner.get() !== owner }.forEach { runCatching { it.shutdown() } }

    /** Engine switch, « Libérer », memory trim: every warm engine process, agy's included. */
    fun shutdownAll() = live().forEach { runCatching { it.shutdown() } }

    private val credentials = java.util.concurrent.atomic.AtomicLong()

    /**
     * v21 (critic R2 S1, R3 S1): moves on every [shutdownAllCli] (the key screens' activate/remove, an ACP sign-in or
     * sign-out) and on every [vaultChanged] of a namespace a CLI is launched with (a provider key or token added,
     * replaced, activated or removed); not on a trim, « Libérer », an engine switch, another engine's turn, nor a write
     * of Outlaw's own engine or of agy's key. A turn that read it at its start knows whether a CLI key it may hold changed.
     */
    fun credentialEpoch(): Long = credentials.get()

    /**
     * A write to the key vault ([com.jarves.mh.data.ApiKeyVault.onChange]) in [namespace]. Every warm CLI goes, as before
     * (v2k). The credential epoch moves only for a namespace a CLI engine is launched with (critic R3 S1): not Outlaw's own
     * engine (« outlaw.* »: its provider pools, the Coffre, connectors, MCP OAuth) nor agy's key ([AgyKeyMode.VAULT_ID]).
     */
    fun vaultChanged(namespace: String) {
        if (isCliCredential(namespace)) credentials.incrementAndGet()
        shutdownCli()
    }

    /** Whether a CLI engine (Claude Code, dsh, an ACP engine) can be launched with a secret of vault [namespace]. */
    internal fun isCliCredential(namespace: String) = !namespace.startsWith("outlaw.") && namespace != AgyKeyMode.VAULT_ID

    /** A key or token deleted or changed, a sign-out: every warm CLI started with the old one (agy has its own rules). */
    fun shutdownAllCli() {
        credentials.incrementAndGet()
        shutdownCli()
    }

    private fun shutdownCli() = live().filter { it.cli }.forEach { runCatching { it.shutdown() } }

    /** Android 14+ BACKGROUND: only what has been idle for [idleMillis]. */
    fun shutdownAllIfIdleFor(idleMillis: Long) = live().forEach { runCatching { it.shutdownIfIdle(idleMillis) } }
}

/**
 * v2k: [AgyWarmVerdicts] for one CLI engine, in the app-private SharedPreferences file [FILE]: the installed version
 * remembered as « no warm session » after [AgyWarmVerdicts.STRIKES_TO_DISABLE] app runs each saw a silence, cleared by
 * a warm turn that works. Only the engine id, a version and a count are stored.
 */
internal class PrefsCliWarmVerdicts(private val prefs: SharedPreferences, engine: String) : AgyWarmVerdicts {
    private val keyVersion = "silent_version_$engine"
    private val keyStrikes = "silent_strikes_$engine"

    override fun isUnsupported(agyVersion: String): Boolean =
        prefs.getString(keyVersion, null) == agyVersion && prefs.getInt(keyStrikes, 0) >= AgyWarmVerdicts.STRIKES_TO_DISABLE

    override fun strike(agyVersion: String) {
        val strikes = if (prefs.getString(keyVersion, null) == agyVersion) prefs.getInt(keyStrikes, 0) + 1 else 1
        prefs.edit().putString(keyVersion, agyVersion).putInt(keyStrikes, strikes).apply()
    }

    override fun works(agyVersion: String) {
        if (prefs.contains(keyVersion) || prefs.contains(keyStrikes)) prefs.edit().remove(keyVersion).remove(keyStrikes).apply()
    }

    companion object {
        const val FILE = "cli_warm"
    }
}
