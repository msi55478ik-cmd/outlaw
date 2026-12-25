package com.jarves.mh.ui.agy

import com.jarves.mh.runtime.AgyReportPreempted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * agy's own answers to /usage, /credits… (critic R2 S1 / S2). A report is its own `agy --print /x` process (PRoot plus
 * network, up to 75 s), so on a low-memory phone:
 * - never beside a live agy turn: a tap during a turn shows this account's last rows (or a one-word state) and agy runs
 *   only once the turn has ended ([whenIdle]);
 * - one agy at a time: taps and the after-turn refresh share one run ([refresh] is single-flight);
 * - an answer is reused [TTL_MS]; the app refreshes /usage once after each agy turn, so at most once a minute;
 * - a failure is kept [FAILURE_TTL_MS], so repeated taps after a timeout do not start agy again and again, in its own
 *   slot: the last good rows and their age stay on screen with the failure beside them (critic R4 S2);
 * - per agy account: another account never sees these rows, and signing out clears them ([clear]).
 */
internal class AgyReportCache(private val clock: () -> Long = System::currentTimeMillis) {
    sealed interface Answer {
        /** [failure]: the last refresh failed (kept [FAILURE_TTL_MS]); these rows are the last good ones, with their age. */
        data class Rows(val rows: List<List<String>>, val failure: Exception? = null) : Answer
        data class Failed(val error: Exception) : Answer
    }

    /** The last good rows (kept whatever their age; [ageOf] says how old). */
    private class Saved(val at: Long, val rows: List<List<String>>)

    /** The last failure, in its own slot (critic R4 S2): it never wipes the saved rows. */
    private class Failure(val at: Long, val error: Exception)

    private val saved = HashMap<String, Saved>()
    private val failures = HashMap<String, Failure>()
    private val flight = Mutex()

    private fun key(account: String, command: String) = account + "\u0000" + command

    private fun age(at: Long) = clock() - at

    /** Guarded by this. */
    private fun recentFailure(k: String): Failure? = failures[k]?.takeIf { age(it.at) in 0 until FAILURE_TTL_MS }

    /** Guarded by this: the saved rows with the recent failure beside them, else the recent failure alone, else null. */
    private fun current(k: String): Answer? {
        val failure = recentFailure(k)?.error
        val rows = saved[k]
        return when {
            rows != null -> Answer.Rows(rows.rows, failure)
            failure != null -> Answer.Failed(failure)
            else -> null
        }
    }

    /**
     * What a tap shows at once, starting nothing: [account]'s last rows for [command] (from the last good refresh, whatever
     * their age) with a failure of the last [FAILURE_TTL_MS] beside them, or that failure alone; null when there is neither.
     */
    @Synchronized
    fun shown(command: String, account: String): Answer? = current(key(account, command))

    /** How old [account]'s saved rows for [command] are (ms), or null when none are saved. A failure does not reset it. */
    @Synchronized
    fun ageOf(command: String, account: String): Long? = saved[key(account, command)]?.let { age(it.at) }

    /** What needs no run: rows of the last [TTL_MS], or a failure of the last [FAILURE_TTL_MS] (with any saved rows). */
    @Synchronized
    private fun fresh(command: String, account: String): Answer? {
        val k = key(account, command)
        if (recentFailure(k) != null) return current(k)
        return saved[k]?.takeIf { age(it.at) in 0 until TTL_MS }?.let { Answer.Rows(it.rows) }
    }

    /** A good answer replaces the rows and ends the failure; a failure only takes its own slot. */
    @Synchronized
    private fun store(command: String, account: String, answer: Answer): Answer {
        val k = key(account, command)
        when (answer) {
            is Answer.Rows -> { saved[k] = Saved(clock(), answer.rows); failures.remove(k) }
            is Answer.Failed -> failures[k] = Failure(clock(), answer.error)
        }
        return current(k) ?: answer
    }

    /**
     * The fresh answer, else ONE run of [run] whose answer (rows or failure) is kept; callers waiting meanwhile share it.
     * Null, keeping nothing, when an agy turn runs ([turnRunning], read again once the lock is held) or started while
     * [run] ran (the bridge stops the report: [AgyReportPreempted]); [whenIdle] then waits for that turn to end.
     */
    suspend fun refresh(
        command: String,
        account: String,
        turnRunning: () -> Boolean = { false },
        run: suspend () -> List<List<String>>,
    ): Answer? = flight.withLock {
        fresh(command, account) ?: run {
            if (turnRunning()) return@withLock null
            val answer = try {
                Answer.Rows(run())
            } catch (e: CancellationException) {
                throw e
            } catch (_: AgyReportPreempted) {
                return@withLock null
            } catch (e: com.jarves.mh.runtime.AgyReportSkipped) {
                // F2: not run beside an idle warm agy (the after-turn refresh): nothing kept, no retry; the last rows stay.
                return@withLock shown(command, account) ?: Answer.Failed(e)
            } catch (e: Exception) {
                Answer.Failed(e)
            }
            store(command, account, answer)
        }
    }

    /**
     * Waits while an agy turn runs ([turnRunning], read every [pollMs]; [onWait] once each time it starts waiting), then
     * [refresh]: never a second agy mid-turn, and a report a turn stopped runs again once that turn has ended.
     */
    suspend fun whenIdle(
        command: String,
        account: String,
        turnRunning: () -> Boolean,
        pollMs: Long = POLL_MS,
        onWait: () -> Unit = {},
        run: suspend () -> List<List<String>>,
    ): Answer {
        while (true) {
            if (turnRunning()) {
                onWait()
                while (turnRunning()) delay(pollMs)
            }
            refresh(command, account, turnRunning, run)?.let { return it }
        }
    }

    /** Signing out of agy: no account's rows (or failures) stay. */
    @Synchronized
    fun clear() {
        saved.clear()
        failures.clear()
    }

    companion object {
        const val TTL_MS = 60_000L
        const val FAILURE_TTL_MS = 20_000L
        const val POLL_MS = 1_000L

        /** The shared cache's clock; tests set a fixed one to step through the minute. */
        @Volatile internal var sharedClock: () -> Long = System::currentTimeMillis

        /** The app's one cache: the header pill's tap, the « / » report commands and the after-turn refresh share it. */
        val shared = AgyReportCache { sharedClock() }
    }
}
