package com.jarves.mh.ui.voice

import java.text.Normalizer
import java.util.Locale

/**
 * V1 (FINAL_SCOPE 18, MASTER_SPEC §6.6): the four spoken commands. Each one is ONLY a tap on a control that is on screen
 * (the approval card's « Autoriser » / « Refuser » buttons, the composer's Stop, the « Reprendre » button) — see
 * [VoiceTargets]. There is deliberately no command for « Toujours autoriser » and none that changes the mode.
 */
enum class VoiceCommand { ALLOW, DENY, STOP, RESUME }

/**
 * Whole-utterance, exact matching after normalisation (case, accents, apostrophes, punctuation, spaces). Anything that is
 * not one of the phrases below — « autorise toujours », « n'autorise pas », « autorise tout », « mode auto », a sentence
 * that merely contains the word — is NOT a command (the caller then treats it as dictation, which is never sent).
 */
object VoiceCommandParser {
    private val ALLOW = setOf(
        "autorise", "autoriser", "autorisez", "autorises", "j autorise", "oui autorise", "ok autorise",
        "autorise le", "autorise la", "autorise ca", "autorise une fois",
        // English UI: the same single words.
        "allow", "allow it", "allow once",
    )
    private val DENY = setOf(
        "refuse", "refuser", "refusez", "refuses", "je refuse", "non refuse",
        "refuse le", "refuse la", "refuse ca",
        "deny", "deny it", "reject",
    )
    private val STOP = setOf(
        "stop", "stoppe", "stopper", "stoppez", "arrete", "arreter", "arretez", "arrete toi", "stop stop",
    )
    private val RESUME = setOf(
        "reprends", "reprend", "reprendre", "reprenez", "continue", "continuer", "continuez",
        "resume", // English « resume »; French « résume » normalises to the same word but only on an English UI (see parse)
    )

    /** Lower case, accents removed, apostrophes/hyphens/punctuation → spaces, spaces collapsed. */
    fun normalize(text: String): String {
        val lower = text.lowercase(Locale.ROOT)
        val noAccents = Normalizer.normalize(lower, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        return noAccents
            .replace(Regex("[\\p{P}\\p{S}’]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * The command [utterance] names, or null. [frenchUi]: on a French UI « résume » (= summarise) is not « resume »;
     * only the French « reprends » family resumes.
     */
    fun parse(utterance: String?, frenchUi: Boolean = true): VoiceCommand? {
        if (utterance.isNullOrBlank()) return null
        val n = normalize(utterance)
        if (n.isEmpty() || n.length > 24) return null
        return when (n) {
            in ALLOW -> VoiceCommand.ALLOW
            in DENY -> VoiceCommand.DENY
            in STOP -> VoiceCommand.STOP
            "resume" -> if (frenchUi) null else VoiceCommand.RESUME
            in RESUME -> VoiceCommand.RESUME
            else -> null
        }
    }
}
