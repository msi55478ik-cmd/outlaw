package com.jarves.mh.outlaw.agents

import com.jarves.mh.model.ChatMessage

/**
 * OUTLAW 0.2.0 audit A3 (Guest 25 oct. 3:49 « l'agent doit pouvoir utiliser des emoji aussi répondre »): an agent reacts to
 * the person's message with one emoji, written in a ```outlaw-react``` block of its reply. The block never shows as text;
 * the emoji sits on the corner of the person's bubble it answers. Only emoji are taken (no letters or digits), at most
 * [MAX_CHARS] chars — a reaction, never a sentence. The emoji is the agent's content, not an interface string.
 */
object AgentReactions {
    const val LANG = "outlaw-react"
    const val MAX_CHARS = 16
    private val fence = Regex("```" + LANG + "[ \\t]*\\n(.*?)\\n?```", RegexOption.DOT_MATCHES_ALL)

    /** The emoji of [text]'s first reaction block, or null (none, empty, or words instead of an emoji). */
    fun of(text: String): String? {
        val raw = fence.find(text)?.groupValues?.get(1)?.trim() ?: return null
        return raw.takeIf { valid(it) }
    }

    fun valid(s: String): Boolean =
        s.isNotEmpty() && s.length <= MAX_CHARS && s.none { it.isLetterOrDigit() || it.isWhitespace() } &&
            s.codePoints().anyMatch { Character.getType(it) == Character.OTHER_SYMBOL.toInt() || it in 0x1F000..0x1FAFF || it in 0x2600..0x27BF }

    /**
     * The person's message each reaction answers: an agent's reply reacts to the person's last message before it (an
     * automatic message — a reconnect, an auto-fix — is not the person's). Message id → emoji.
     */
    fun byUserMessage(messages: List<ChatMessage>): Map<String, String> {
        val out = HashMap<String, String>()
        var lastPerson: String? = null
        for (m in messages) {
            if (m.fromUser) { if (!m.auto) lastPerson = m.id; continue }
            val target = lastPerson ?: continue
            of(m.text)?.let { out[target] = it }
        }
        return out
    }
}
