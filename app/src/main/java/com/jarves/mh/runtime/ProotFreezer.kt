package com.jarves.mh.runtime

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * OUTLAW 0.2.0 CO « geler l'Ubuntu » : after [AFTER_MS] in the background with nothing to do, the PRoot tracers this app
 * started are paused (SIGSTOP, through [GuestQuiet]'s recorded, read-back pause), and resumed (SIGCONT) the moment the app
 * comes back, a turn starts, an approval comes in or anything is about to start a guest process — the thaw always comes
 * first. Nothing is shown (no « mode économie »).
 *
 * Never frozen (Guest, 28 oct. and 31 oct. « elle s'arrête quand je quitte l'appli ») while: a turn runs, an approval
 * waits for the person, a routine is due within [SCHEDULE_MARGIN_MS], or a connector server is serving another app.
 * A pause left by a killed app is resumed at the next start ([GuestQuiet.resumeLeftovers]); a freeze never outlives
 * [MAX_FREEZE_MS] (the window's own watchdog resumes everything).
 */
class ProotFreezeEngine(
    private val now: () -> Long,
    private val conditions: () -> FreezeConditions,
    private val sender: FreezeSender,
) {
    @Volatile var frozen: Boolean = false
        private set
    private var backgroundSince: Long? = null
    private val lock = Any()

    fun onVisible(visible: Boolean) = synchronized(lock) {
        if (visible) { backgroundSince = null; thawLocked() } else if (backgroundSince == null) backgroundSince = now()
    }

    /** A turn starts (in front or from a routine): thaw first; while it runs [FreezeConditions.turnRunning] holds. */
    fun onTurnStarted() = synchronized(lock) { thawLocked() }

    /** Before any guest process starts (a routine's alarm, a connector, a tool): thaw first, always. */
    fun beforeSpawn() = synchronized(lock) { thawLocked() }

    /** An approval request arrived: the agent behind it must run the moment the person answers. */
    fun onApprovalIncoming() = synchronized(lock) { thawLocked() }

    /** The ms until the next check is worth making (null = in front, frozen, or nothing to wait for). */
    fun nextCheckInMs(): Long? = synchronized(lock) {
        val since = backgroundSince ?: return@synchronized null
        if (frozen) null else (since + AFTER_MS - now()).coerceAtLeast(0L)
    }

    /** Freezes when every condition holds; true if it froze now. */
    fun tick(): Boolean = synchronized(lock) {
        if (frozen) return@synchronized false
        val since = backgroundSince ?: return@synchronized false
        if (now() - since < AFTER_MS) return@synchronized false
        val c = conditions()
        if (c.turnRunning || c.approvalPending || c.serving) return@synchronized false
        if (c.scheduleDueInMs != null && c.scheduleDueInMs <= SCHEDULE_MARGIN_MS) return@synchronized false
        frozen = sender.freeze()
        frozen
    }

    private fun thawLocked() {
        if (!frozen) return
        frozen = false
        sender.thaw()
    }

    companion object {
        const val AFTER_MS = 120_000L
        const val SCHEDULE_MARGIN_MS = 5 * 60_000L
        const val MAX_FREEZE_MS = 6 * 60 * 60_000L
    }
}

/** What the freeze decision reads at the moment it is made. */
data class FreezeConditions(
    val turnRunning: Boolean = false,
    val approvalPending: Boolean = false,
    /** ms until the next routine is due; null = none planned. */
    val scheduleDueInMs: Long? = null,
    val serving: Boolean = false,
)

interface FreezeSender {
    /** Pauses the PRoot tracers; true when the pause holds. */
    fun freeze(): Boolean
    /** Resumes them; returns once the resume is under way. */
    fun thaw()
}

/** The app's single freezer, wired to the lifecycle in [com.jarves.mh.ui.BackgroundRuns] and to every guest start. */
object ProotFreezer {
    @Volatile var conditions: () -> FreezeConditions = { FreezeConditions() }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Freezing = one long [GuestQuiet] window (scope = all, no start allowed); thawing ends the window. */
    private val sender = object : FreezeSender {
        @Volatile private var release: CompletableDeferred<Unit>? = null
        override fun freeze(): Boolean {
            if (GuestQuiet.isHeld()) return false
            val gate = CompletableDeferred<Unit>()
            release = gate
            scope.launch {
                runCatching { GuestQuiet.hold(MAX_MS, allowSpawn = { false }) { gate.await() } }
            }
            return true
        }
        override fun thaw() {
            release?.complete(Unit)
            release = null
        }
    }

    private const val MAX_MS = ProotFreezeEngine.MAX_FREEZE_MS

    val engine = ProotFreezeEngine(System::currentTimeMillis, { conditions() }, sender)

    private val handler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private val check = Runnable { runCheck() }

    private fun runCheck() {
        scope.launch { engine.tick() }
        engine.nextCheckInMs()?.let { handler.postDelayed(check, it.coerceAtLeast(60_000L)) }
    }

    fun onVisible(visible: Boolean) {
        engine.onVisible(visible)
        runCatching {
            handler.removeCallbacks(check)
            if (!visible) engine.nextCheckInMs()?.let { handler.postDelayed(check, it + 1_000L) }
        }
    }
}
