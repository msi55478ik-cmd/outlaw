package com.jarves.mh.ui.voice

import android.content.Context
import java.io.File
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 0.2.5 item 10b (Omarchy pick: 100 % local dictation). Vosk (github.com/alphacep/vosk-api, Apache-2.0) listens on the
 * phone: once the person accepts the one-time offer, the small model of the app's language is downloaded (size shown,
 * sha256 pinned) and the composer's mic uses it — nothing heard leaves the phone. Arabic is Linagora's Tunisian model.
 */
object LocalDictation {
    data class Model(val lang: String, val name: String, val sha256: String, val bytes: Long) {
        val url: String get() = "https://alphacephei.com/vosk/models/$name.zip"
        val megabytes: Int get() = ((bytes + 999_999) / 1_000_000).toInt()
    }

    val models: Map<String, Model> = listOf(
        Model("fr", "vosk-model-small-fr-0.22", "cabf6180e177eb9b3a9a9d43a437bd5e549f3a7d09525e5d69a3fed787be12ad", 42_233_323L),
        Model("en", "vosk-model-small-en-us-0.15", "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498", 41_205_931L),
        Model("es", "vosk-model-small-es-0.42", "09b239888f633ef2f0b4e09736e3d9936acfd810bc65d53fad45261762c6511f", 39_817_833L),
        Model("ru", "vosk-model-small-ru-0.22", "961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4", 46_236_750L),
        Model("zh", "vosk-model-small-cn-0.22", "3af8b0e7e0f835ae9d414ce5df580237a3cfb08d586c9fbbb0f7ff29ad5b14ba", 43_898_754L),
        Model("hi", "vosk-model-small-hi-0.22", "7c50a10866889f0ac21d912c20537a055a597ed09fc1d3e5bcd798f9f0017e48", 44_458_845L),
        Model("ar", "vosk-model-small-ar-tn-0.1-linto", "dec314da301a22ceee91a9c7121f469e17f6be9dbb6fce8c3d37739a20d16b38", 165_703_754L)
    ).associateBy { it.lang }

    fun modelFor(locale: Locale): Model? = models[locale.language] ?: models["en"]

    fun dir(context: Context, m: Model): File = File(context.filesDir, "vosk/${m.name}")
    fun installed(context: Context, m: Model): Boolean = File(dir(context, m), ".ok").isFile

    private fun prefs(context: Context) = context.getSharedPreferences("outlaw_dictation", Context.MODE_PRIVATE)
    fun enabled(context: Context): Boolean = prefs(context).getBoolean("local", false)
    fun setEnabled(context: Context, on: Boolean) { prefs(context).edit().putBoolean("local", on).apply() }
    /** The offer is made once; « Plus tard » is an answer too. */
    fun offered(context: Context): Boolean = prefs(context).getBoolean("offered", false)
    fun setOffered(context: Context) { prefs(context).edit().putBoolean("offered", true).apply() }

    /** Local dictation is used when the person turned it on and the model of [locale] is on the phone. */
    fun ready(context: Context, locale: Locale): Boolean = enabled(context) && modelFor(locale)?.let { installed(context, it) } == true

    data class Install(val running: Boolean = false, val progress: Float = 0f, val failed: Boolean = false)
    private val mutable = MutableStateFlow(Install())
    val install: StateFlow<Install> = mutable
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun download(context: Context, m: Model) {
        if (mutable.value.running) return
        val app = context.applicationContext
        mutable.value = Install(running = true)
        scope.launch {
            val ok = runCatching {
                val zip = File(app.cacheDir, "${m.name}.zip")
                com.jarves.mh.runtime.RuntimeInstaller(app).downloadVerified(m.url, zip, m.sha256) { b, _ -> mutable.value = Install(true, (b.toFloat() / m.bytes).coerceIn(0f, 0.95f)) }
                unzip(zip, dir(app, m).parentFile!!, m.name)
                zip.delete()
                File(dir(app, m), ".ok").writeText(m.sha256)
            }.isSuccess
            if (ok) setEnabled(app, true)
            mutable.value = Install(failed = !ok)
        }
    }

    /** Unzips [zip] (one top folder, [top]) into [into]; refuses any entry that would land outside. */
    internal fun unzip(zip: File, into: File, top: String) {
        val root = File(into, top).canonicalFile
        root.deleteRecursively()
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            var e = z.nextEntry
            while (e != null) {
                val out = File(into, e.name).canonicalFile
                require(out.path == root.path || out.path.startsWith(root.path + File.separator)) { "bad entry" }
                if (e.isDirectory) out.mkdirs() else { out.parentFile?.mkdirs(); out.outputStream().use { z.copyTo(it) } }
                e = z.nextEntry
            }
        }
    }

    /** The words of a Vosk result line ({"text": …} or {"partial": …}). */
    fun words(json: String?): String = runCatching { JSONObject(json ?: "").let { it.optString("text").ifBlank { it.optString("partial") } }.trim() }.getOrDefault("")
}

/** [SpeechEngine] over Vosk: partial words while the person speaks, the final words on stop; never the network. */
class VoskSpeechEngine(private val context: Context) : SpeechEngine {
    private var service: org.vosk.android.SpeechService? = null
    private var model: org.vosk.Model? = null
    private var listener: SpeechEngine.Listener? = null
    private var heard = StringBuilder()

    override fun isAvailable(): Boolean = true

    override fun start(locale: Locale, preferOffline: Boolean, listener: SpeechEngine.Listener) {
        cancel()
        this.listener = listener
        heard = StringBuilder()
        val m = LocalDictation.modelFor(locale)
        if (m == null || !LocalDictation.installed(context, m)) { listener.onError(VoiceError.LANGUAGE); return }
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread({
            val result = runCatching {
                val loaded = model ?: org.vosk.Model(LocalDictation.dir(context, m).absolutePath).also { model = it }
                org.vosk.android.SpeechService(org.vosk.Recognizer(loaded, 16_000f), 16_000f)
            }
            main.post {
                val s = result.getOrNull()
                if (s == null || this.listener !== listener) { if (s == null) listener.onError(VoiceError.AUDIO); return@post }
                service = s
                runCatching { s.startListening(Bridge(listener)) }.onSuccess { listener.onReady() }.onFailure { listener.onError(VoiceError.AUDIO) }
            }
        }, "outlaw-vosk-load").start()
    }

    private inner class Bridge(private val l: SpeechEngine.Listener) : org.vosk.android.RecognitionListener {
        override fun onPartialResult(hypothesis: String?) {
            val p = LocalDictation.words(hypothesis)
            if (p.isNotEmpty()) l.onPartial((heard.toString() + " " + p).trim())
        }
        override fun onResult(hypothesis: String?) {
            val t = LocalDictation.words(hypothesis)
            if (t.isNotEmpty()) { if (heard.isNotEmpty()) heard.append(' '); heard.append(t); l.onPartial(heard.toString()) }
        }
        override fun onFinalResult(hypothesis: String?) {
            onResult(hypothesis)
            val all = heard.toString().trim()
            if (all.isEmpty()) l.onError(VoiceError.NO_MATCH) else l.onFinal(listOf(all))
        }
        override fun onError(exception: Exception?) { l.onError(VoiceError.AUDIO) }
        override fun onTimeout() { onFinalResult(null) }
    }

    override fun stop() { service?.stop() }

    override fun cancel() {
        listener = null
        service?.let { runCatching { it.cancel(); it.shutdown() } }
        service = null
    }

    override fun release() {
        cancel()
        model?.let { runCatching { it.close() } }
        model = null
    }

    override fun checkOffline(locale: Locale, onResult: (Boolean) -> Unit) { onResult(true) }
}

/** The composer's engine: Vosk when local dictation is on and its model is on the phone, else Android's recogniser. */
class SwitchingSpeechEngine(private val context: Context) : SpeechEngine {
    private val android = AndroidSpeechEngine(context)
    private var vosk: VoskSpeechEngine? = null
    private var current: SpeechEngine = android

    override fun isAvailable(): Boolean = android.isAvailable() || LocalDictation.enabled(context)

    override fun start(locale: Locale, preferOffline: Boolean, listener: SpeechEngine.Listener) {
        current.cancel()
        current = if (LocalDictation.ready(context, locale)) (vosk ?: VoskSpeechEngine(context).also { vosk = it }) else android
        current.start(locale, preferOffline, listener)
    }

    override fun stop() = current.stop()
    override fun cancel() = current.cancel()
    override fun release() { android.release(); vosk?.release() }
    override fun checkOffline(locale: Locale, onResult: (Boolean) -> Unit) =
        if (LocalDictation.ready(context, locale)) onResult(true) else android.checkOffline(locale, onResult)
}
