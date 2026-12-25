package com.jarves.mh.outlaw.brain

import com.jarves.mh.model.ChatMessage

/** A case the detector found in a chat, before it is saved (and scrubbed again) by [VecuStore]. */
data class VecuDraft(val problem: String, val cause: String, val fix: String, val verifiedBy: String, val sourceId: String)

/**
 * Finds the fixes an agent made that were VERIFIED, in one chat, and only those:
 *  - tests went red then green: a harness check failed, the agent then changed files, and the same check passed;
 *  - the person said it worked: they described a failure, the agent changed files, and their next message confirms.
 * A red check never followed by a green one, a green with no red before it, a green with no change in between (a flaky
 * run), a « merci » with no change before it: nothing is saved. Pure (unit-tested): same messages, same drafts.
 *
 * The agent may name the cause itself in an ```outlaw-vecu``` block ({"probleme","cause","correction"}); the block is
 * only words until the fix is verified as above, and is never saved on its own.
 */
object VecuDetector {
    const val LANG = "outlaw-vecu"

    fun detect(messages: List<ChatMessage>): List<VecuDraft> {
        val out = ArrayList<VecuDraft>()
        var red: Int = -1
        var lastRequest: Int = -1
        var testsSince = false // a red→green draft since the person's last message: their « merci » is the same fix (critic R2)
        for (i in messages.indices) {
            val m = messages[i]
            val v = m.verify
            if (v != null) {
                if (!v.passed && !v.timedOut) { if (red < 0 || messages[red].verify?.command != v.command) red = i }
                else if (v.passed && red >= 0 && messages[red].verify?.command == v.command) {
                    if (changedBetween(messages, red, i)) { out += draft(messages, red, i, problemOfRed(messages[red]), VecuCase.VERIFY_TESTS, m.id); testsSince = true }
                    red = -1
                }
                continue
            }
            if (m.fromUser && !m.auto) {
                if (lastRequest >= 0 && !testsSince && isConfirmation(m.text)) {
                    val req = messages[lastRequest]
                    val redInWindow = (lastRequest until i).firstOrNull { messages[it].verify?.passed == false }
                    if (changedBetween(messages, lastRequest, i) && (FAILURE.containsMatchIn(req.text) || redInWindow != null)) {
                        val problem = redInWindow?.let { problemOfRed(messages[it]) } ?: firstLine(req.text)
                        out += draft(messages, lastRequest, i, problem, VecuCase.VERIFY_PERSON, m.id)
                    }
                }
                lastRequest = i
                red = -1
                testsSince = false
            }
        }
        return out.distinctBy { it.sourceId }
    }

    /** v25: the person reports a failure (« ça plante », « erreur »…) — [LessonDetector] reads the agent's own mistakes with it. */
    fun isFailure(text: String): Boolean = FAILURE.containsMatchIn(text) && !isConfirmation(text)

    /** The person confirms: a « ça marche » with no question mark, no negation and no failure word in it (critic M2). */
    fun isConfirmation(text: String): Boolean =
        CONFIRM.containsMatchIn(text) && !NEGATION.containsMatchIn(text) && '?' !in text && '؟' !in text && !FAILURE.containsMatchIn(text) &&
            !CONTRAST.containsMatchIn(text)

    private fun changedBetween(ms: List<ChatMessage>, from: Int, to: Int): Boolean =
        (from + 1 until to).any { !ms[it].fromUser && (ms[it].changes?.files?.isNotEmpty() == true) }

    private fun draft(ms: List<ChatMessage>, from: Int, to: Int, problem: String, how: String, sourceId: String): VecuDraft {
        val window = ms.subList(from + 1, to).filter { !it.fromUser }
        val block = window.asReversed().firstNotNullOfOrNull { block(it.text) }
        val files = window.flatMap { it.changes?.files.orEmpty().map { f -> f.path.substringAfterLast('/') } }.distinct()
        val fixFallback = if (files.isEmpty()) "" else "Modifié\u00A0: " + files.take(4).joinToString(", ") + if (files.size > 4) "…" else ""
        return VecuDraft(
            problem = block?.first?.takeIf { it.isNotBlank() } ?: problem,
            cause = block?.second.orEmpty(),
            fix = block?.third?.takeIf { it.isNotBlank() } ?: fixFallback,
            verifiedBy = how,
            sourceId = sourceId,
        )
    }

    /** The agent's own words for the case: (problème, cause, correction), or null. v25: an ```outlaw-lecon``` block carries them too. */
    fun block(text: String): Triple<String, String, String>? = FENCE.findAll(text).filter { it.groupValues[1] == LANG || it.groupValues[1] == LessonDetector.LANG }.lastOrNull()?.let { m ->
        runCatching {
            val o = org.json.JSONObject(m.groupValues[2].trim())
            Triple(o.optString("probleme").ifBlank { o.optString("problem") }, o.optString("cause"), o.optString("correction").ifBlank { o.optString("fix") })
        }.getOrNull()
    }

    /** The first line of a failed check's log that reads like an error, else « <command> : échec (code n) ». */
    fun problemOfRed(m: ChatMessage): String {
        val v = m.verify ?: return ""
        val line = v.log.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && ERROR_LINE.containsMatchIn(it) }
        return line ?: (v.command.take(80) + " : échec (code " + v.exitCode + ")")
    }

    private fun firstLine(s: String) = s.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()

    private val FENCE = Regex("```" + "([a-z-]+)[ \\t]*\\n(.*?)\\n?```", RegexOption.DOT_MATCHES_ALL)
    private val ERROR_LINE = Regex("(?i)(error|erreur|exception|failed|failure|fail:|assert|expected|undefined|cannot|unresolved|traceback|panic)")
    private val CONFIRM = Regex("(?i)(ça|ca|cela|c['’]est)\\s+(marche|fonctionne|bon|réglé|regle|résolu|resolu|ok)|\\b(it|that)\\s+works|works now|\\bfixed\\b|\\brésolu\\b|\\bc['’]est corrigé")
    private val NEGATION = Regex("(?i)(marche|fonctionne)\\s+(pas|toujours pas|plus)|ne\\s+(marche|fonctionne)|n['’]est\\s+pas|doesn['’]?t\\s+work|still|toujours|not\\s+(fixed|working)")
    private val CONTRAST = Regex("(?i)(^|[^\\p{L}])(mais|sauf|par contre|cependant|but|except|however)([^\\p{L}]|$)")
    private val FAILURE = Regex("(?i)(erreur|error|crash|plante|bug|échoue|echoue|fail|exception|bloqu|cass|marche pas|fonctionne pas|ne marche|ne fonctionne|rouge|ko\\b)")
}
