package com.jarves.mh.runtime

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/**
 * PERF127 #3: one agy process kept warm between messages of the same chat, instead of a new PRoot + agy per message.
 *
 * The process keeps its stdin open after a turn's terminal result; the next message of the same chat (same project,
 * model, effort, mode, environment and agy conversation) is written to that stdin. Whether agy 1.3.x answers a second
 * `user` event on the same stdin is NOT verified (agy is arm64 and cannot run on the build box, and no real phone ran
 * it): if the second message gets no output within [firstEventTimeoutMillis], the warm process is shut down, warm
 * reuse is switched off for the rest of this app run ([warmUnsupported]) and that message runs in its own process,
 * one process per message, exactly as before 1.2.7.
 *
 * A parked process is shut down cleanly (stdin closed, then the process group stopped) after [idleTimeoutMillis]
 * without a message, when another chat/model/mode needs agy, on « Arrêter », and on [shutdown].
 * No prompt text and no environment value is kept here: the key is a sha-256.
 */
internal class AgyWarmSession(
    val key: String,
    val process: Process,
    val outputFile: File,
    /** Bytes of [outputFile] already consumed by earlier turns. */
    @Volatile var offset: Long,
    /** agy's own conversation id for this process (from its init/result events). */
    @Volatile var conversationId: String?,
) {
    @Volatile var lastUsedAtMillis: Long = System.currentTimeMillis()
    @Volatile var turns: Int = 1
}

internal class AgyWarmPool(
    val idleTimeoutMillis: Long = IDLE_TIMEOUT_MILLIS,
    val firstEventTimeoutMillis: Long = FIRST_EVENT_TIMEOUT_MILLIS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Volatile private var silentThisRun: Boolean = false
    @Volatile private var verdicts: AgyWarmVerdicts? = null
    @Volatile private var installedVersion: () -> String = { "" }

    /**
     * True once agy stayed silent with its stdin open in this app run (one process per message from then on), or,
     * RV-127 S1, when [rememberVerdicts] says this installed agy version has no working warm session, so the 30 s is
     * paid once per agy install instead of once per app start.
     */
    val warmUnsupported: Boolean
        get() = silentThisRun || version()?.let { v -> runCatching { verdicts?.isUnsupported(v) == true }.getOrDefault(false) } == true

    /** RV-127 S1: the bridge's saved verdicts and the installed agy version (read at each use: an agy update counts). */
    fun rememberVerdicts(store: AgyWarmVerdicts, agyVersion: () -> String) {
        verdicts = store
        installedVersion = agyVersion
    }

    /** A warm turn worked (agy answered with its stdin open): this version's silence count is cleared. */
    fun markWorks() {
        val v = version() ?: return
        runCatching { verdicts?.works(v) }
    }

    private fun version(): String? = runCatching { installedVersion().trim() }.getOrNull()?.takeIf(String::isNotEmpty)

    @Synchronized
    private fun recordSilence() {
        if (silentThisRun) return
        silentThisRun = true
        version()?.let { v -> runCatching { verdicts?.strike(v) } }
    }

    private var parked: AgyWarmSession? = null
    private val timer: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "agy-warm-idle").apply { isDaemon = true } }
    }

    /**
     * The parked process for exactly this [key] and agy [conversationId], taken out of the pool (the caller owns it
     * for this turn), or null. A parked process for anything else is shut down: one warm agy at a time on a phone.
     */
    @Synchronized
    fun take(key: String, conversationId: String?): AgyWarmSession? {
        val session = parked ?: return null
        parked = null
        val matches = !warmUnsupported && session.key == key && conversationId != null &&
            session.conversationId == conversationId && session.process.isAlive
        if (matches) return session
        shutdownProcess(session.process)
        return null
    }

    /** Keeps [session] warm after a successful turn; it is shut down after [idleTimeoutMillis] without use. */
    @Synchronized
    fun park(session: AgyWarmSession) {
        if (warmUnsupported || !session.process.isAlive) {
            shutdownProcess(session.process)
            return
        }
        parked?.takeIf { it !== session }?.let { shutdownProcess(it.process) }
        session.lastUsedAtMillis = clock()
        parked = session
        runCatching { timer.schedule({ expireIfIdle(session) }, idleTimeoutMillis, TimeUnit.MILLISECONDS) }
    }

    /**
     * F2 (critic S8): called once a parked process has ended because it stayed idle for [idleTimeoutMillis] (not when a
     * turn takes it, nor on « Arrêter », an engine switch, a sign-out or a memory trim). The after-turn /usage refresh
     * that was skipped beside it runs then. Called on the pool's timer thread, outside the pool's lock.
     */
    @Volatile var onIdleExpired: (() -> Unit)? = null

    internal fun expireIfIdle(session: AgyWarmSession) {
        synchronized(this) {
            if (parked !== session) return
            if (clock() - session.lastUsedAtMillis < idleTimeoutMillis) return
            parked = null
            shutdownProcess(session.process)
        }
        runCatching { onIdleExpired?.invoke() }
    }

    /**
     * Writes a further message to a warm process. True when agy answered with a complete agy JSON event, written after
     * this message, within [firstEventTimeoutMillis] (RV-127 MUST-2: a stderr warning, telemetry or a byte left over from
     * the previous turn is not an answer). False when it did not: the process is shut down, warm reuse is switched off
     * for this app run, and the caller runs this message in a process of its own, as in 1.2.6 (nothing was shown).
     * This is the warm turn's no-event watchdog: a warm turn never waits without a bound for its first event.
     */
    fun sendToWarm(session: AgyWarmSession, request: ByteArray, stopped: () -> Boolean = { false }): Boolean =
        sendToWarm(session, request, stopped, waitingOnPerson = { false })

    /** [sendToWarm] where [waitingOnPerson] (AGYCUT) is true while agy's approval hook holds a tool call for the person: that time is not silence. */
    fun sendToWarm(
        session: AgyWarmSession,
        request: ByteArray,
        stopped: () -> Boolean,
        waitingOnPerson: () -> Boolean,
    ): Boolean {
        // RV-127 MUST-2: only what agy writes after THIS request counts. Bytes already in the file (a late stderr or
        // telemetry line of the previous turn) are skipped, never read as this turn's output.
        val baseline = session.outputFile.length()
        session.offset = baseline
        val written = runCatching {
            session.process.outputStream.write(request)
            session.process.outputStream.flush()
        }.isSuccess
        // FIX128 (RV-ARCHH SHOULD-1): the wait ends as soon as « Arrêter » lands, not at the first-event timeout.
        val answered = written && awaitOutput(
            session.process, session.outputFile, baseline, firstEventTimeoutMillis,
            stopped = stopped, waitingOnPerson = waitingOnPerson,
        )
        if (answered) {
            session.lastUsedAtMillis = clock()
            session.turns++
            return true
        }
        // A stop during the wait says nothing about agy: only a real silence switches warm reuse off.
        if (!stopped()) recordSilence()
        shutdownProcess(session.process)
        return false
    }

    /**
     * RV-127 SHOULD-B / S6: the fresh process for this message, unless « Arrêter » already landed (typically during the
     * warm wait above). A stopped turn then spawns no PRoot + agy at all, instead of starting one only to destroy it.
     */
    fun <P> freshUnlessStopped(stopped: () -> Boolean, spawn: () -> P): P {
        if (stopped()) throw AgyStoppedBeforeSpawn()
        return spawn()
    }

    /** A fresh process gave no output with its stdin open: agy may wait for end-of-input, so no warm reuse. */
    fun markUnsupported() {
        recordSilence()
        shutdown()
    }

    /**
     * UXA S1 (RV-FIX128 SHOULD-1): ends the parked process only if it has been idle for at least [idleMillis] (Android
     * 14+ BACKGROUND, the only trim level that arrives once the app is cached). True when a process was shut.
     */
    @Synchronized
    fun shutdownIfIdleFor(idleMillis: Long): Boolean {
        val session = parked ?: return false
        if (clock() - session.lastUsedAtMillis < idleMillis) return false
        parked = null
        shutdownProcess(session.process)
        return true
    }

    /** Ends the parked process, if any (« Arrêter », engine switch, app trim). */
    @Synchronized
    fun shutdown() {
        parked?.let { shutdownProcess(it.process) }
        parked = null
    }

    /** beta2: forgets the parked process without waiting (its stdin closed, its group sent SIGTERM); true when there was one. */
    @Synchronized
    fun discard(): Boolean {
        val session = parked ?: return false
        parked = null
        runCatching { session.process.outputStream.close() }
        runCatching { session.process.destroy() }
        return true
    }

    @Synchronized
    internal fun parkedSession(): AgyWarmSession? = parked

    companion object {
        const val IDLE_TIMEOUT_MILLIS: Long = 5 * 60_000L
        const val FIRST_EVENT_TIMEOUT_MILLIS: Long = 30_000L

        /**
         * sha-256 of what must be identical for a process to be reused; no raw value is kept. v22-mcp: [mcp] = the MCP
         * file agy reads at start (AgyMcpRender); a change (a server or connector added) restarts it. beta-3: overloads
         * keep the 5-argument JVM signature callers (Perf127AgyWarmFallbackTest) used before [mcp] existed.
         */
        @JvmStatic
        @JvmOverloads
        fun key(projectId: String, model: String, effort: String, mode: String, environment: Map<String, String>, mcp: String = ""): String {
            val digest = MessageDigest.getInstance("SHA-256")
            fun add(value: String) {
                digest.update(value.toByteArray(Charsets.UTF_8))
                digest.update(0)
            }
            add(projectId); add(model); add(effort); add(mode)
            environment.toSortedMap().forEach { (k, v) -> add(k); add(v) }
            if (mcp.isNotEmpty()) { add("mcp"); add(mcp) }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        /**
         * RV-127 MUST-2: blocks until a complete line written past [offset] is an agy JSON event ([isAgyEvent]). A stderr
         * line, telemetry or a half-written line is not an answer. False when the process ends without one, the
         * timeout passes first, or [stopped] turns true (FIX128: « Arrêter » ends the wait at once).
         */
        @JvmStatic
        fun awaitOutput(
            process: Process,
            outputFile: File,
            offset: Long,
            timeoutMillis: Long,
            pollMillis: Long = 50,
            stopped: () -> Boolean = { false },
            /**
             * AGYCUT: agy writes nothing while its PreToolUse hook waits for the person's « Autoriser » (30 s to minutes
             * on a phone). That wait is the person's time, not agy's silence: it never counts toward [timeoutMillis].
             */
            waitingOnPerson: () -> Boolean = { false },
            clock: () -> Long = System::currentTimeMillis,
            sleep: (Long) -> Unit = { Thread.sleep(it) },
        ): Boolean {
            var silentMillis = 0L
            var lastTick = clock()
            var read = offset
            val line = ByteArrayOutputStream()
            fun scan(): Boolean {
                while (true) {
                    val length = outputFile.length()
                    if (length <= read) return false
                    val chunk = runCatching {
                        RandomAccessFile(outputFile, "r").use { file ->
                            file.seek(read)
                            val buffer = ByteArray(minOf(length - read, SCAN_CHUNK_BYTES).toInt())
                            val count = file.read(buffer)
                            if (count <= 0) ByteArray(0) else buffer.copyOf(count)
                        }
                    }.getOrDefault(ByteArray(0))
                    if (chunk.isEmpty()) return false
                    read += chunk.size
                    for (b in chunk) {
                        if (b == NEWLINE) {
                            if (isAgyEvent(line.toString(Charsets.UTF_8.name()))) return true
                            line.reset()
                        } else if (line.size() < MAX_EVENT_LINE_BYTES) {
                            line.write(b.toInt())
                        }
                    }
                }
            }
            while (true) {
                if (scan()) return true
                if (!process.isAlive) return scan()
                if (stopped()) return false
                val now = clock()
                val step = (now - lastTick).coerceAtLeast(0L)
                lastTick = now
                if (!waitingOnPerson()) silentMillis += step
                if (silentMillis >= timeoutMillis) return false
                try {
                    sleep(pollMillis)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
        }

        private const val SCAN_CHUNK_BYTES: Long = 64L * 1024
        private const val MAX_EVENT_LINE_BYTES: Int = 4 * 1024 * 1024
        private const val NEWLINE: Byte = 0x0A

        /**
         * One line of agy's stream-json: a JSON object naming its kind (never a stderr or telemetry line).
         * AGYCUT root cause: agy 1.3.4 names it in "event" (`{"event":"init"…}`, `step_update`, `result`: the same key
         * [AntigravityEventParser] reads). Until 1.4.1 only "type" counted, so no real agy line was ever an answer: every
         * warm turn was killed after 30 s and replayed, and every fresh turn had its stdin closed under it. "type" still
         * counts for a stream that uses it.
         */
        @JvmStatic
        fun isAgyEvent(line: String): Boolean {
            val text = line.trim()
            if (!text.startsWith("{") || !text.endsWith("}")) return false
            return runCatching {
                val o = JSONObject(text)
                o.optString("event").isNotEmpty() || o.optString("type").isNotEmpty()
            }.getOrDefault(false)
        }

        /**
         * AGYCUT: whether a fresh agy's stdin may be closed (agy then ends its input: in print mode it finishes the turn at
         * its next pause, which is how an approved command ended the whole turn). Only when agy has written no event at
         * all for [timeoutMillis] of its OWN time ([silentMillis] excludes the person's approval wait): a turn with an
         * event, or waiting on the person, keeps its stdin open until agy's result.
         */
        @JvmStatic
        fun mayCloseFreshStdin(stdinOpen: Boolean, agyEventSeen: Boolean, silentMillis: Long, timeoutMillis: Long): Boolean =
            stdinOpen && !agyEventSeen && silentMillis >= timeoutMillis

        /** Clean shutdown: close stdin (agy's input loop ends), then stop the process if it is still there. */
        @JvmStatic
        fun shutdownProcess(process: Process) {
            runCatching { process.outputStream.close() }
            repeat(10) {
                if (!process.isAlive) return
                Thread.sleep(50)
            }
            runCatching { process.destroy() }
            repeat(20) {
                if (!process.isAlive) return
                Thread.sleep(50)
            }
            runCatching { if (process.isAlive) process.destroyForcibly() }
        }
    }
}

/** Thrown instead of spawning a fresh agy once the user has stopped the turn; the bridge reports « Stopped by user ». */
class AgyStoppedBeforeSpawn : IllegalStateException("Stopped by user")
