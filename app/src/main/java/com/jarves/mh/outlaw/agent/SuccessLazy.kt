package com.jarves.mh.outlaw.agent

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A value built once, off the caller's thread ([context]), and cached only when the build SUCCEEDS (RV-H1b2 SHOULD 1):
 * a build that throws (a Keystore hiccup while the key store is opened) is tried again on the next [get], instead of a
 * failed Deferred that pins « le moteur n'a pas pu démarrer » until the process dies. Concurrent callers share one build.
 */
class SuccessLazy<T : Any>(private val context: CoroutineContext, private val build: suspend () -> T) {
    private val mutex = Mutex()
    @Volatile private var value: T? = null

    suspend fun get(): T = value ?: mutex.withLock {
        value ?: withContext(context) { build() }.also { value = it }
    }

    /** The value once built, without building it (null before the first successful [get]). */
    fun peek(): T? = value
}
