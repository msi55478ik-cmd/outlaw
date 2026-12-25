package com.jarves.mh.ui.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** What the composer shows about the mic. */
sealed interface VoiceUi {
    data object Idle : VoiceUi
    /** Listening; [partial] is shown live under the field, it is not in the field yet. */
    data class Listening(val partial: String = "", val level: Float = 0f) : VoiceUi
    /** A spoken command was recognised: the word, and what it did (or why nothing happened). */
    data class Heard(val word: String, val command: VoiceCommand, val outcome: VoiceOutcome) : VoiceUi
    /** Listening ended without words; [keptPartial] = the partial text was put in the field. */
    data class Failed(val error: VoiceError, val keptPartial: Boolean) : VoiceUi
}

/**
 * V1 dictation + voice commands for the composer (MASTER_SPEC §6.6).
 * - Dictation: the final text goes to [insert] (the composer puts it at the cursor). Nothing here can send a message.
 * - Commands: only when [targets] has something on screen, only for an exact [VoiceCommandParser] phrase, and only
 *   through [VoiceTargets.dispatch] with the snapshot taken when listening started.
 * - An error keeps the partial text (inserted) and says why (no match, slow network, busy…).
 */
class VoiceInputController(
    private val engine: SpeechEngine,
    private val targets: VoiceTargets?,
    private val insert: (String) -> Unit,
    private val locale: () -> Locale = { Locale.FRANCE },
    private val preferOffline: () -> Boolean = { false },
    private val frenchUi: () -> Boolean = { true },
    /** Called with each recognised command and its outcome (haptics). */
    private val onCommand: (VoiceOutcome) -> Unit = {},
) {
    private val _state = MutableStateFlow<VoiceUi>(VoiceUi.Idle)
    val state: StateFlow<VoiceUi> = _state.asStateFlow()

    private var generation = 0
    private var partial = ""
    private var snapshot: VoiceTargets.Snapshot? = null

    val isListening: Boolean get() = _state.value is VoiceUi.Listening

    /** First tap starts, second tap stops (what was heard so far is delivered). */
    fun toggle() { if (isListening) stop() else start() }

    fun start() {
        val gen = ++generation
        partial = ""
        snapshot = targets?.snapshot()
        _state.value = VoiceUi.Listening()
        engine.start(locale(), preferOffline(), Bridge(gen))
    }

    fun stop() {
        if (isListening) engine.stop()
    }

    /** The screen left or the app went to the background: drop everything, act on nothing. */
    fun cancel() {
        generation++
        snapshot = null
        partial = ""
        engine.cancel()
        _state.value = VoiceUi.Idle
    }

    /** Clears a feedback line (Heard / Failed). */
    fun dismiss() {
        if (!isListening) _state.value = VoiceUi.Idle
    }

    fun release() {
        cancel()
        engine.release()
    }

    private inner class Bridge(private val gen: Int) : SpeechEngine.Listener {
        private fun live() = gen == generation

        override fun onLevel(level: Float) {
            val s = _state.value
            if (live() && s is VoiceUi.Listening) _state.value = s.copy(level = level)
        }

        override fun onPartial(text: String) {
            if (!live()) return
            partial = text
            val s = _state.value
            _state.value = VoiceUi.Listening(partial = text, level = (s as? VoiceUi.Listening)?.level ?: 0f)
        }

        override fun onFinal(candidates: List<String>) {
            if (!live()) return
            generation++
            val top = candidates.firstOrNull()?.trim().orEmpty()
            val snap = snapshot
            snapshot = null
            partial = ""
            if (top.isEmpty()) {
                _state.value = VoiceUi.Failed(VoiceError.NO_MATCH, keptPartial = false)
                return
            }
            // Only the best candidate can be a command; a lesser candidate never acts.
            val command = VoiceCommandParser.parse(top, frenchUi())
            if (command != null && targets != null && snap != null && targets.hasAnyTarget()) {
                val outcome = targets.dispatch(command, snap)
                onCommand(outcome)
                _state.value = VoiceUi.Heard(top, command, outcome)
            } else {
                insert(top)
                _state.value = VoiceUi.Idle
            }
        }

        override fun onError(error: VoiceError) {
            if (!live()) return
            generation++
            snapshot = null
            val kept = partial.isNotBlank()
            // A partial dictation is kept (never a command: a cut-off word is not an exact command).
            if (kept) insert(partial.trim())
            partial = ""
            _state.value = VoiceUi.Failed(error, kept)
        }
    }
}

/** Puts [text] at the cursor of [value] (replacing a selection), with a space on each side when needed. */
fun insertAtCursor(value: androidx.compose.ui.text.input.TextFieldValue, text: String): androidx.compose.ui.text.input.TextFieldValue {
    val words = text.trim()
    if (words.isEmpty()) return value
    val current = value.text
    val start = value.selection.min.coerceIn(0, current.length)
    val end = value.selection.max.coerceIn(0, current.length)
    val before = current.substring(0, start)
    val after = current.substring(end)
    val lead = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
    val trail = if (after.isNotEmpty() && !after.first().isWhitespace()) " " else ""
    val inserted = lead + words + trail
    val cursor = before.length + lead.length + words.length
    return androidx.compose.ui.text.input.TextFieldValue(
        text = before + inserted + after,
        selection = androidx.compose.ui.text.TextRange(cursor),
    )
}
