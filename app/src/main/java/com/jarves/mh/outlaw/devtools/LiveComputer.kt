package com.jarves.mh.outlaw.devtools

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.io.File
import java.net.URI

/**
 * OUTLAW 0.2.0 lot H (Hark / Muse / Dot « ordinateur en direct »): what the agent's browser shows right now, for the live
 * card in the thread and its full-screen view. The engine publishes; the UI only reads. A frame is a small JPEG the
 * browser tool writes at most once a second ([FrameThrottle]) — never a stream — and only the page's host is kept (no
 * path, no query string: a token in a URL never reaches the screen).
 */
object LiveComputer {
    enum class Action { OPEN, CLICK, TYPE, READ }

    data class Screen(
        /** The page's host only (« www.sncf-connect.com »); null before the first page. */
        val host: String?,
        /** The last frame written, or null when none could be taken. */
        val frame: File?,
        /** When [frame] was written (its version, so the UI re-reads it only when it changes). */
        val frameAt: Long,
        val action: Action,
    )

    private val _screen = MutableStateFlow<Screen?>(null)
    val screen: StateFlow<Screen?> = _screen.asStateFlow()

    /** The browser just did [action] on [url]; [frame] is the new frame when one was taken this time. */
    fun browser(action: Action, url: String?, frame: File?, now: Long = System.currentTimeMillis()) {
        val prev = _screen.value
        _screen.value = Screen(
            host = hostOnly(url) ?: prev?.host,
            frame = frame ?: prev?.frame,
            frameAt = if (frame != null) now else prev?.frameAt ?: 0L,
            action = action,
        )
    }

    /** H2: the browser's own WebView (never the Aperçu), lent to the full view while the person has the hand. */
    @Volatile var liveView: java.lang.ref.WeakReference<android.webkit.WebView>? = null

    /** The browser was closed or the turn ended: the card goes away. */
    fun clear() { _screen.value = null }

    /** « https://user:pw@www.a.com/x?token=1 » → « www.a.com »; anything that is not http(s) → null. */
    fun hostOnly(url: String?): String? {
        val u = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            val uri = URI(u)
            if (uri.scheme?.lowercase() !in setOf("http", "https")) null else uri.host?.lowercase()?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }
}

/** At most one frame per [minIntervalMs] (« économie » : the preview never costs more than one capture a second). */
class FrameThrottle(private val minIntervalMs: Long = 1_000L, private val clock: () -> Long = System::currentTimeMillis) {
    private var last = Long.MIN_VALUE
    @Synchronized fun tryAcquire(): Boolean {
        val now = clock()
        if (last != Long.MIN_VALUE && now - last < minIntervalMs) return false
        last = now
        return true
    }
}

/**
 * OUTLAW 0.2.0 H2 « Prendre la main / Rendre la main » (Dot take-over), browser only: while the person has the hand, the
 * agent's next browser action waits ([awaitAgentTurn]); « Rendre la main » lets it go on. Stopping the turn cancels the
 * waiting call like any other (it is a plain suspension). Each change is written to [journal] for the agent's Activité.
 */
object TakeOver {
    enum class Event { TAKEN, GIVEN_BACK }

    private val _personHasControl = MutableStateFlow(false)
    val personHasControl: StateFlow<Boolean> = _personHasControl.asStateFlow()

    private val _journal = MutableStateFlow<List<Pair<Event, Long>>>(emptyList())
    val journal: StateFlow<List<Pair<Event, Long>>> = _journal.asStateFlow()

    fun take(now: Long = System.currentTimeMillis()) {
        if (_personHasControl.value) return
        _personHasControl.value = true
        _journal.value = (_journal.value + (Event.TAKEN to now)).takeLast(50)
    }

    fun giveBack(now: Long = System.currentTimeMillis()) {
        if (!_personHasControl.value) return
        _personHasControl.value = false
        _journal.value = (_journal.value + (Event.GIVEN_BACK to now)).takeLast(50)
    }

    /** Returns at once while the agent has the hand; otherwise suspends until the person gives it back. */
    suspend fun awaitAgentTurn() {
        if (!_personHasControl.value) return
        _personHasControl.first { !it }
    }

    /** Tests and a stopped turn: the agent has the hand again, the journal is kept. */
    fun reset() { _personHasControl.value = false }
}
