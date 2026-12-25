package com.jarves.mh.ui.f5

import androidx.compose.runtime.staticCompositionLocalOf
import com.jarves.mh.outlaw.agents.AgentAction
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

/**
 * AUDIT A P1 #22 / P2 #65: the person's answers to an agent's cards (action card « Envoyer » / « Pas maintenant », a
 * question's option, a delegation's « Pas maintenant »), kept per chat on disk. Before, only email cards remembered: any
 * other card asked again after a restart, a reopen or a long scroll, and could be answered twice.
 *
 * Small (one JSON object per chat, at most [MAX] answers, oldest dropped first); a broken file reads as no answers.
 */
class CardAnswerStore(private val file: File) {
    private var cache: LinkedHashMap<String, String>? = null

    @Synchronized
    fun get(key: String): String? = load()[key]

    @Synchronized
    fun put(key: String, value: String) {
        val m = load()
        m.remove(key)
        m[key] = value
        while (m.size > MAX) m.remove(m.keys.first())
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(JSONObject(m as Map<*, *>).toString())
            if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
        }
    }

    private fun load(): LinkedHashMap<String, String> = cache ?: LinkedHashMap<String, String>().also { m ->
        runCatching {
            if (file.isFile) {
                val j = JSONObject(file.readText())
                j.keys().forEach { k -> m[k] = j.optString(k) }
            }
        }
        cache = m
    }

    companion object {
        const val SENT = "sent"
        const val LATER = "later"
        const val MAX = 300

        fun choice(index: Int): String = "choice:$index"
        fun choiceOf(value: String?): Int = value?.removePrefix("choice:")?.takeIf { value.startsWith("choice:") }?.toIntOrNull() ?: -1

        /** CRITIC_F5 S6: [scope] = the message id and the card's place in it, so the same card twice keeps two answers. */
        fun actionKey(a: AgentAction, scope: String = ""): String =
            "a:" + digest(listOf(scope, a.kind, a.title, a.body, a.to.orEmpty(), a.draft.orEmpty()).joinToString("\u0001"))
        fun questionKey(key: String): String = "q:" + digest(key)
        fun delegationKey(key: String): String = "d:" + digest(key)
        /** B4.4 D: an `outlaw-ui` block's answer, per message and place ([scope]) and block id. */
        fun smartUiKey(scope: String, id: String): String = "u:" + digest(scope + "\u0001" + id)

        fun forChat(filesDir: File, chatId: String): CardAnswerStore =
            CardAnswerStore(File(filesDir, "outlaw/card-answers/" + chatId.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".json"))

        private fun digest(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    }
}

/** The open chat's card answers; null outside a chat (previews, shots): cards then keep their answer in memory only. */
val LocalCardAnswers = staticCompositionLocalOf<CardAnswerStore?> { null }

/** CRITIC_F5 S6: the chat message an agent card is drawn in (null outside the chat timeline). */
val LocalCardMessageId = staticCompositionLocalOf<String?> { null }
