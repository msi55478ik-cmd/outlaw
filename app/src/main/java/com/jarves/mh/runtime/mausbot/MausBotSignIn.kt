package com.jarves.mh.runtime.mausbot

import java.net.URI

/**
 * B4.4 E (Guest's phone, 2026-10-29 17:00: « unauthorized: this browser is not signed in »): MausBot's WebView signs
 * in with a single-use /pair link that the screen used to take once from [MausBotServer.start] and forget. Any new
 * WebView after that (the screen reopened, the activity recreated, a cookie that did not stick) or a restarted
 * server (its sessions gone) landed on MausBot's own « not signed in » page with no way back.
 *
 * Now each new WebView signs in with the held link or a FRESH one minted with the owner token ([mint], memory only,
 * never shown, never logged), and a page of ours that answers « not signed in » (HTTP 401, or MausBot's
 * « unauthorized: » page) loads a fresh link again — at most once per page load and [maxRepairs] times in a row, so a cookie
 * that never sticks cannot loop. Nothing here opens the server to anyone else: the link only ever goes to this WebView.
 */
internal class MausBotSignIn(
    private val mint: suspend () -> String?,
    private val maxRepairs: Int = 2,
) {
    private var repairs = 0
    private var busy = false
    /** The page whose HTTP error already started a repair: its own finish is not a second report (code review SHOULD 8). */
    private var httpHandled: String? = null

    /**
     * The main frame answered [status] (WebView's onReceivedHttpError): true when it is a « not signed in » page of ours,
     * then the same load's onPageFinished does not repair it again ([bodyCheckWanted] says false once).
     */
    fun httpError(url: String?, status: Int): Boolean {
        if (!isOurs(url) || isPairPage(url) || !signedOut(status, null)) return false
        httpHandled = url
        return true
    }

    /** False once for the page whose HTTP error was already handled; true for any other finished page of ours. */
    fun bodyCheckWanted(url: String?): Boolean {
        if (url != null && url == httpHandled) {
            httpHandled = null
            return false
        }
        return true
    }

    /** A page of ours loaded signed in: the next sign-out (a server restart later on) may be repaired again. */
    fun signedIn(url: String?) { if (isOurs(url) && !isPairPage(url)) repairs = 0 }

    /** Out of tries: the screen offers « Réessayer » instead of leaving MausBot's « not signed in » page as a dead end. */
    val exhausted: Boolean get() = repairs >= maxRepairs

    /** The URL a new WebView opens: the held one-time link, else a fresh one, else the base page (no server of ours). */
    suspend fun firstUrl(held: String?, base: String?): String? = held ?: mint() ?: base

    /**
     * A page finished or failed: the fresh /pair link to load when it is ours and says « not signed in », else null
     * (signed in, another site, MausBot's own /pair page, a repair already running, or out of tries).
     */
    suspend fun onPage(url: String?, status: Int?, bodyHead: String?): String? {
        if (busy || !isOurs(url) || isPairPage(url) || !signedOut(status, bodyHead) || repairs >= maxRepairs) return null
        busy = true
        return try {
            repairs++
            mint()
        } finally {
            busy = false
        }
    }

    companion object {
        /** MausBot's answer to a browser with no valid session: 401, or its « unauthorized: … not signed in » page. */
        fun signedOut(status: Int?, bodyHead: String?): Boolean =
            status == 401 || bodyHead?.trimStart()?.lowercase()?.startsWith("unauthorized") == true

        /** Only MausBot's own server on 127.0.0.1:8799 is ever re-signed in. */
        fun isOurs(url: String?): Boolean = runCatching {
            val u = URI(url ?: return false)
            u.scheme == "http" && u.host == MausBotPins.HOST && u.port == MausBotPins.PORT
        }.getOrDefault(false)

        fun isPairPage(url: String?): Boolean = runCatching { URI(url ?: return false).path == "/pair" }.getOrDefault(false)

        /** evaluateJavascript hands back a JSON string literal (or « null »). */
        fun jsString(result: String?): String? = runCatching { org.json.JSONArray("[" + (result ?: "null") + "]").optString(0, "") }.getOrNull()
    }
}
