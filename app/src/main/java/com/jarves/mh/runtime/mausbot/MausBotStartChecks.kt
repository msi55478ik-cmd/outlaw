package com.jarves.mh.runtime.mausbot

import java.security.SecureRandom

/**
 * ENG-M3: the pure start/stop decisions of [MausBotServer], unit-tested in MausBotStartChecksTest.
 *
 * - [isOurServer] (ENGM3-c, RV-ENGM SHOULD-3): the server answering on 8799 must echo the nonce Outlaw handed to the
 *   node it just started ([NONCE_ENV]); anything else (another app that bound 8799 first, a stale server) is never
 *   given the owner token and never shown in the WebView.
 * - [lockedDown] (ENGM3-b, MUST-1): right after the server is up, every [SESSIONLESS_PROBES] request (no session, no
 *   token: what any other app on the phone can send) must be refused 401/403, else MausBot is stopped at once.
 * - [ensureDead] (ENGM3-d, SHOULD-2): after a stop, the node process must be gone and 8799 must no longer answer;
 *   if node outlived PRoot it is killed.
 */
object MausBotStartChecks {
    const val NONCE_ENV = "OUTLAW_START_NONCE"

    /** (method, path) pairs any app on the phone could send; a patched, locked-down server refuses every one. */
    val SESSIONLESS_PROBES: List<Pair<String, String>> = listOf(
        "GET" to "/api/bots?messages=1",
        "GET" to "/api/threads/outlaw-probe/messages",
        "POST" to "/api/bots/outlaw-probe/messages/guarded",
        "POST" to "/api/bots/outlaw-probe/tasks",
        // ENGM5-h (RV-ENGM2 NIT-2): attachments too (unpatched 0.1.115 answered 404 here session-less, patched 403).
        "GET" to "/api/attachments/outlaw-probe.png",
    )

    fun newNonce(random: SecureRandom = SecureRandom()): String =
        ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    private val NONCE = Regex("\"outlawNonce\":\"([0-9a-f]{32})\"")
    private val APP = Regex("\"app\":\"openmausbot\"")
    private val PID = Regex("\"pid\":(\\d{1,9})[,}]")

    fun isOurServer(healthBody: String?, nonce: String): Boolean {
        if (healthBody == null || !nonce.matches(Regex("[0-9a-f]{32}"))) return false
        return APP.containsMatchIn(healthBody) && NONCE.find(healthBody)?.groupValues?.get(1) == nonce
    }

    fun nodePid(healthBody: String?): Int? = healthBody?.let { PID.find(it)?.groupValues?.get(1)?.toIntOrNull() }?.takeIf { it > 1 }

    /** Every probe refused with 401 or 403 (a 2xx, 4xx-other, 5xx or no answer is NOT locked down). */
    fun lockedDown(statuses: List<Int>): Boolean = statuses.size == SESSIONLESS_PROBES.size && statuses.all { it == 401 || it == 403 }

    /**
     * After PRoot was destroyed: waits up to [graceMs] for node ([nodePid]) to be gone and the port to stop answering,
     * kills node if it is still alive, waits again. True only when both are true.
     */
    fun ensureDead(
        nodePid: Int?,
        isAlive: (Int) -> Boolean,
        kill: (Int) -> Unit,
        portAnswers: () -> Boolean,
        sleep: (Long) -> Unit,
        graceMs: Long = 2_000,
        stepMs: Long = 100,
    ): Boolean {
        fun gone() = (nodePid == null || !isAlive(nodePid)) && !portAnswers()
        fun waitGone(): Boolean {
            var waited = 0L
            while (waited < graceMs) {
                if (gone()) return true
                sleep(stepMs); waited += stepMs
            }
            return gone()
        }
        if (waitGone()) return true
        if (nodePid != null && isAlive(nodePid)) kill(nodePid)
        return waitGone()
    }
}

/**
 * ENG-M3 pure UI gates (RV-ENGM SHOULD-1/5): what the Moteurs screen may do, and when leaving the MausBot screen stops
 * the server. Unit-tested in MausBotGatesTest.
 */
object MausBotGates {
    /** Install only while the switch is on. */
    fun canInstall(enabled: Boolean): Boolean = enabled

    /** Open (and so start the server) only while on AND installed. */
    fun canOpen(enabled: Boolean, installed: Boolean): Boolean = enabled && installed

    /** Turning the switch off always stops the server. */
    fun stopOnToggle(enabled: Boolean): Boolean = !enabled

    /**
     * The MausBot screen leaves composition: a configuration change (rotation, dark mode, font, language) recreates the
     * Activity and the screen comes back (its open state is saveable), so the server keeps running; any other exit stops it.
     */
    fun stopOnLeave(isChangingConfigurations: Boolean): Boolean = !isChangingConfigurations

    /** 0.2.5 item 7: « Garder MausBot actif en arrière-plan » keeps the server (and its inbox) when the screen closes. */
    fun stopOnLeave(isChangingConfigurations: Boolean, keepInBackground: Boolean): Boolean = !isChangingConfigurations && !keepInBackground
}
