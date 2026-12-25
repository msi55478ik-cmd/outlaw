package com.jarves.mh.ui.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** V1 « Lire »: what is read aloud of an answer — its prose. Code blocks, inline code paths, links and markup are skipped. */
object ReadAloudText {
    private val fence = Regex("(?ms)^[ \\t]*(```|~~~).*?^[ \\t]*\\1[ \\t]*$\\n?")
    private val openFence = Regex("(?ms)^[ \\t]*(```|~~~).*\\z")
    private val inlineCode = Regex("`([^`\\n]*)`")
    private val image = Regex("!\\[([^\\]]*)]\\([^)]*\\)")
    private val link = Regex("\\[([^\\]]+)]\\([^)]*\\)")
    private val url = Regex("https?://\\S+")
    private val html = Regex("<[^>\\n]+>")
    private val heading = Regex("(?m)^[ \\t]*#{1,6}[ \\t]*")
    private val quote = Regex("(?m)^[ \\t]*>[ \\t]?")
    private val bullet = Regex("(?m)^[ \\t]*([-*+]|\\d+[.)])[ \\t]+")
    private val tableRule = Regex("(?m)^[ \\t]*\\|?[ \\t]*:?-{2,}.*$")
    private val emphasis = Regex("(\\*\\*|__|\\*|_|~~)(?=\\S)(.+?)(?<=\\S)\\1")
    private val rule = Regex("(?m)^[ \\t]*([-*_][ \\t]*){3,}$")

    fun prepare(markdown: String): String {
        var t = markdown.replace("\r\n", "\n")
        t = fence.replace(t, "\n")
        t = openFence.replace(t, "\n") // an unclosed block at the end is code too
        // Inline code: a short word (`npm test`) is read; a long path or snippet is not.
        t = inlineCode.replace(t) { m -> val s = m.groupValues[1].trim(); if (s.length <= 24 && !s.contains('/') && !s.contains('(')) s else "" }
        t = image.replace(t, "$1")
        t = link.replace(t, "$1")
        t = url.replace(t, "")
        t = html.replace(t, "")
        t = tableRule.replace(t, "")
        t = rule.replace(t, "")
        t = heading.replace(t, "")
        t = quote.replace(t, "")
        t = bullet.replace(t, "")
        repeat(2) { t = emphasis.replace(t, "$2") }
        t = t.replace('|', ' ')
        return t.lines().map { it.replace(Regex("[ \\t]+"), " ").trim() }
            .joinToString("\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    /** Pieces under [max] characters, cut at a sentence or line end when possible (TextToSpeech has an input limit). */
    fun chunks(text: String, max: Int = 3_500): List<String> {
        val out = mutableListOf<String>()
        var rest = text.trim()
        while (rest.length > max) {
            val window = rest.substring(0, max)
            val cut = listOf(window.lastIndexOf("\n"), window.lastIndexOf(". "), window.lastIndexOf("! "), window.lastIndexOf("? "))
                .maxOrNull()?.takeIf { it > max / 3 }?.plus(1) ?: (window.lastIndexOf(' ').takeIf { it > 0 } ?: max)
            out += rest.substring(0, cut).trim()
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) out += rest
        return out.filter { it.isNotBlank() }
    }
}

/**
 * One TextToSpeech for the chat screen, created on the first « Lire » and released when the screen leaves
 * ([release] in the provider's onDispose). Reads in the app's language (French by default), falls back to the phone's.
 */
class ReadAloudController(private val context: Context, private val locale: () -> Locale) {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: Pair<String, List<String>>? = null

    private val _speaking = MutableStateFlow<String?>(null)
    /** The id of the message being read, or null. */
    val speaking: StateFlow<String?> = _speaking.asStateFlow()

    private val _unavailable = MutableStateFlow(false)
    /** No speech engine (or no voice for the language) on this phone. */
    val unavailable: StateFlow<Boolean> = _unavailable.asStateFlow()

    fun toggle(id: String, markdown: String) {
        if (_speaking.value == id) {
            stop()
            return
        }
        val parts = ReadAloudText.chunks(ReadAloudText.prepare(markdown))
        if (parts.isEmpty()) return
        _speaking.value = id
        val engine = tts
        if (engine == null) {
            pending = id to parts
            tts = TextToSpeech(context.applicationContext) { status -> onInit(status) }
        } else if (ready) {
            speak(engine, id, parts)
        } else {
            pending = id to parts
        }
    }

    fun stop() {
        pending = null
        runCatching { tts?.stop() }
        _speaking.value = null
    }

    fun release() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
        ready = false
    }

    private fun onInit(status: Int) {
        val engine = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            _unavailable.value = true
            stop()
            return
        }
        val wanted = locale()
        val result = runCatching { engine.setLanguage(wanted) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            runCatching { engine.setLanguage(Locale.getDefault()) }
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (utteranceId?.endsWith(LAST) == true) _speaking.compareAndSet(utteranceId.substringBefore('#'), null)
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { _speaking.value = null }
            override fun onError(utteranceId: String?, errorCode: Int) { _speaking.value = null }
        })
        ready = true
        pending?.let { (id, parts) -> pending = null; speak(engine, id, parts) }
    }

    private fun speak(engine: TextToSpeech, id: String, parts: List<String>) {
        engine.stop()
        parts.forEachIndexed { i, part ->
            val utterance = "$id#$i" + if (i == parts.lastIndex) LAST else ""
            engine.speak(part, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, utterance)
        }
    }

    private companion object {
        const val LAST = "#last"
    }
}

val LocalReadAloud = staticCompositionLocalOf<ReadAloudController?> { null }
