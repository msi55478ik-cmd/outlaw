package com.jarves.mh.ui.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.staticCompositionLocalOf
import java.util.Locale

/** Why listening ended without words. */
enum class VoiceError { NO_MATCH, NETWORK, NO_PERMISSION, BUSY, AUDIO, LANGUAGE, OTHER }

/** The device's speech recogniser, behind an interface so the composer flow is tested with a fake one. */
interface SpeechEngine {
    interface Listener {
        fun onReady() {}
        /** Input level, 0..1. */
        fun onLevel(level: Float) {}
        fun onPartial(text: String)
        /** Candidates, best first. */
        fun onFinal(candidates: List<String>)
        fun onError(error: VoiceError)
    }

    /** A recognition service exists on this phone. */
    fun isAvailable(): Boolean
    fun start(locale: Locale, preferOffline: Boolean, listener: Listener)
    /** Stop listening and deliver what was heard (onFinal or onError follows). */
    fun stop()
    /** Drop everything; no callback follows. */
    fun cancel()
    fun release()

    /** Whether [locale] is installed on-device (offline dictation); answers once, false when unknown. */
    fun checkOffline(locale: Locale, onResult: (Boolean) -> Unit) { onResult(false) }
}

fun interface SpeechEngineFactory {
    fun create(context: Context): SpeechEngine
}

/** Tests provide a fake engine here; the app uses Android's [SpeechRecognizer]. */
/** 0.2.5 item 10b: the app's own factory (Android's recogniser, or Vosk once local dictation is on). */
val DefaultSpeechEngineFactory = SpeechEngineFactory { SwitchingSpeechEngine(it) }
val LocalSpeechEngineFactory = staticCompositionLocalOf<SpeechEngineFactory> { DefaultSpeechEngineFactory }

/**
 * Android's SpeechRecognizer: partial results on, the app's language (fr-FR by default), EXTRA_PREFER_OFFLINE when the
 * phone has that language installed on-device (Android 13+ tells us) or when there is no network.
 * Must be used on the main thread (SpeechRecognizer's own rule).
 */
class AndroidSpeechEngine(private val context: Context) : SpeechEngine {
    private var recognizer: SpeechRecognizer? = null
    private var listener: SpeechEngine.Listener? = null

    override fun isAvailable(): Boolean = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

    override fun start(locale: Locale, preferOffline: Boolean, listener: SpeechEngine.Listener) {
        cancel()
        this.listener = listener
        val r = recognizer ?: runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        if (r == null) {
            listener.onError(VoiceError.OTHER)
            return
        }
        recognizer = r
        r.setRecognitionListener(Bridge())
        val tag = locale.toLanguageTag()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, tag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            if (preferOffline) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        runCatching { r.startListening(intent) }.onFailure { listener.onError(VoiceError.OTHER) }
    }

    override fun stop() { runCatching { recognizer?.stopListening() } }

    override fun cancel() {
        listener = null
        runCatching { recognizer?.cancel() }
    }

    override fun release() {
        cancel()
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    /**
     * Android 13+: whether [locale] is installed for on-device recognition. Calls [onResult] once (false when unknown).
     * Older phones: false (EXTRA_PREFER_OFFLINE is then only set without network).
     */
    override fun checkOffline(locale: Locale, onResult: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < 33) {
            onResult(false)
            return
        }
        val r = recognizer ?: runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        if (r == null) {
            onResult(false)
            return
        }
        recognizer = r
        OfflineCheck33.check(context, r, locale, onResult)
    }

    private inner class Bridge : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { listener?.onReady() }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) { listener?.onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)) }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onError(error: Int) {
            val l = listener ?: return
            listener = null
            l.onError(mapError(error))
        }
        override fun onResults(results: Bundle?) {
            val l = listener ?: return
            listener = null
            val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().filter { it.isNotBlank() }
            if (list.isEmpty()) l.onError(VoiceError.NO_MATCH) else l.onFinal(list)
        }
        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (text.isNotBlank()) {
                listener?.onPartial(text)
            }
        }
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    companion object {
        /** SpeechRecognizer.ERROR_* (numeric so older SDK levels compile the same mapping). */
        fun mapError(code: Int): VoiceError = when (code) {
            1, 2 -> VoiceError.NETWORK // ERROR_NETWORK_TIMEOUT, ERROR_NETWORK
            3 -> VoiceError.AUDIO // ERROR_AUDIO
            4, 11 -> VoiceError.NETWORK // ERROR_SERVER, ERROR_SERVER_DISCONNECTED
            6, 7 -> VoiceError.NO_MATCH // ERROR_SPEECH_TIMEOUT, ERROR_NO_MATCH
            8, 10 -> VoiceError.BUSY // ERROR_RECOGNIZER_BUSY, ERROR_TOO_MANY_REQUESTS
            9 -> VoiceError.NO_PERMISSION // ERROR_INSUFFICIENT_PERMISSIONS
            12, 13 -> VoiceError.LANGUAGE // ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE
            else -> VoiceError.OTHER // ERROR_CLIENT (5) and anything newer
        }
    }
}

@androidx.annotation.RequiresApi(33)
private object OfflineCheck33 {
    fun check(context: Context, recognizer: SpeechRecognizer, locale: Locale, onResult: (Boolean) -> Unit) {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.toLanguageTag())
        var answered = false
        val done: (Boolean) -> Unit = { if (!answered) { answered = true; onResult(it) } }
        runCatching {
            recognizer.checkRecognitionSupport(
                intent,
                context.mainExecutor,
                object : android.speech.RecognitionSupportCallback {
                    override fun onSupportResult(support: android.speech.RecognitionSupport) {
                        val lang = locale.language
                        done(support.installedOnDeviceLanguages.any { Locale.forLanguageTag(it).language == lang })
                    }
                    override fun onError(error: Int) { done(false) }
                },
            )
        }.onFailure { done(false) }
    }
}
