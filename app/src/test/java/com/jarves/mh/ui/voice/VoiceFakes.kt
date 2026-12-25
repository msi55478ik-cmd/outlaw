package com.jarves.mh.ui.voice

import java.util.Locale

/** A recogniser driven by the test: [partial], [final] and [error] call back exactly like Android's. */
class FakeSpeechEngine(var available: Boolean = true, var offline: Boolean = false) : SpeechEngine {
    var listener: SpeechEngine.Listener? = null
    val starts = mutableListOf<Pair<Locale, Boolean>>()
    var stops = 0
    var cancels = 0
    var released = false

    override fun isAvailable(): Boolean = available
    override fun start(locale: Locale, preferOffline: Boolean, listener: SpeechEngine.Listener) {
        starts += locale to preferOffline
        this.listener = listener
        listener.onReady()
    }
    override fun stop() { stops++ }
    override fun cancel() { cancels++; listener = null }
    override fun release() { released = true; listener = null }
    override fun checkOffline(locale: Locale, onResult: (Boolean) -> Unit) = onResult(offline)

    fun partial(text: String) { listener?.onPartial(text) }
    fun level(v: Float) { listener?.onLevel(v) }
    fun final(vararg candidates: String) { val l = listener; listener = null; l?.onFinal(candidates.toList()) }
    fun error(e: VoiceError) { val l = listener; listener = null; l?.onError(e) }
}

/** A permission the test answers: [grantOnRequest] / [forever] decide what Android "says". */
class FakeMicPermission(
    var granted: Boolean = true,
    var grantOnRequest: Boolean = true,
    var forever: Boolean = false,
) : MicPermission {
    var requests = 0
    var settingsOpened = 0
    override fun granted(): Boolean = granted
    override fun request(onResult: (granted: Boolean, permanentlyDenied: Boolean) -> Unit) {
        requests++
        if (grantOnRequest) granted = true
        onResult(grantOnRequest, !grantOnRequest && forever)
    }
    override fun openSettings() { settingsOpened++ }
}
