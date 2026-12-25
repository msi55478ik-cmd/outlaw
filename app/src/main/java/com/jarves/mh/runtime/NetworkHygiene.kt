package com.jarves.mh.runtime

/**
 * v2j (Guest 2026-10-25, 4G with two SIMs): the connections Outlaw itself pools must not outlive the carrier's NAT. A
 * 4G carrier forgets an idle mapping after roughly 30–120 s; a pooled connection idle longer than that is a dead socket
 * and the next request writes into it (« software caused connection abort »). Outlaw's own HTTP (native engine,
 * connectors, model lists) is HttpURLConnection, whose pool is Android's: it reads `http.keepAliveDuration` once, when
 * the pool is created, so [apply] runs first thing in [com.jarves.mh.OutlawApplication.onCreate].
 *
 * Not covered, said plainly: agy (and every CLI engine) is its own Go/Node process inside PRoot with its own HTTP/2
 * client; its pool is reset only by ending its processes ([AgyProcessReaper]).
 */
object NetworkHygiene {
    /** Idle pooled connections are dropped after 20 s, under the shortest carrier NAT timeouts seen on 4G. */
    const val KEEP_ALIVE_MILLIS = 20_000L
    const val KEEP_ALIVE_PROPERTY = "http.keepAliveDuration"

    /** Sets the pool's idle limit unless something already chose one. Returns whether it was set here. */
    fun apply(get: (String) -> String? = System::getProperty, set: (String, String) -> Unit = { k, v -> System.setProperty(k, v) }): Boolean {
        if (get(KEEP_ALIVE_PROPERTY) != null) return false
        set(KEEP_ALIVE_PROPERTY, KEEP_ALIVE_MILLIS.toString())
        return true
    }
}
