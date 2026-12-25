package com.jarves.mh.runtime

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * PERF127 G8: an engine's session start used to run whole under `NonCancellable`, so cancelling the turn (« Arrêter »,
 * chat closed) during a slow start (PRoot boot, agy/DSH/ACP handshake, workspace snapshot) did nothing until the start
 * finished on its own.
 *
 * Now the body still runs shielded (its cleanup, failure events and foreground-notification bookkeeping stay safe and
 * always run), but the moment the caller is cancelled [onStop] fires: the bridge marks the stop and kills the process
 * it has started, so the body unwinds at once through its own « Stopped by user » path. [onStop] never fires once the
 * start has returned to its caller; a stop that lands at the very moment the body finishes can still run [onStop] on
 * the session that just started (RV-127c NIT-G: the caller was being cancelled anyway, so that session is stopped as
 * the person asked).
 */
internal object StoppableStart {
    suspend fun <T> run(onStop: () -> Unit, body: suspend CoroutineScope.() -> T): T = run({}, onStop, body)

    /**
     * RV-127 S5: [onBegin] runs before the stop watcher exists. A bridge resets its stop flag there, so a stop that lands
     * in the first instants of the start (even before the body's first line) is never erased by that reset.
     */
    suspend fun <T> run(onBegin: () -> Unit, onStop: () -> Unit, body: suspend CoroutineScope.() -> T): T = coroutineScope {
        onBegin()
        val done = AtomicBoolean(false)
        // CHAIN127b: the stop is marked by the cancel itself. invokeOnCancellation runs synchronously in the cancelling
        // call (« Arrêter »), so the body can never resume and report a half-started error before the stop is marked; a
        // watcher that had to be dispatched again lost that race under load (the start's thread or pool was busy).
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            suspendCancellableCoroutine<Unit> { cont ->
                cont.invokeOnCancellation { if (!done.get()) runCatching(onStop) }
            }
        }
        try {
            withContext(NonCancellable, body)
        } finally {
            done.set(true)
            watcher.cancel()
        }
    }

    /** [run] on the IO dispatcher: the drop-in for the old `withContext(Dispatchers.IO + NonCancellable)`. */
    suspend fun <T> io(onStop: () -> Unit, onBegin: () -> Unit = {}, body: suspend CoroutineScope.() -> T): T =
        withContext(Dispatchers.IO) { run(onBegin, onStop, body) }
}
