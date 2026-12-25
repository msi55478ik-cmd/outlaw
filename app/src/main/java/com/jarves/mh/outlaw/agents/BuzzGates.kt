package com.jarves.mh.outlaw.agents

import com.jarves.mh.model.ChatMessage

/**
 * OUTLAW 0.2.5 item 5 B (Guest 10:59 Nov 6, Buzz « approve by reaction », block/buzz Apache-2.0): before an action that
 * leaves the room (send, publish, pay, delete…), a member asks the go-ahead for the EXACT action in a ```outlaw-gate```
 * block of its message. The block never shows as text: the bubble carries a card « Feu vert demandé » with the action, and
 * the person answers 👍 / ❌ (a reaction or the card's buttons). The answer is the person's message with
 * [com.jarves.mh.model.PromptWrap.answers] = the asking message; it reaches the asking member only. « Toujours » (this kind of
 * action goes ahead without asking in this room) is never offered for a payment or a send.
 */
object BuzzGates {
    const val LANG = "outlaw-gate"
    const val YES = "👍"
    const val NO = "❌"
    /** The person's answer text for « Toujours » (👍 plus the room remembers the kind). */
    const val ALWAYS = "👍 ∞"
    const val MAX_ACTION = 200

    enum class Kind { SEND, PAY, DELETE, PUBLISH, OTHER }
    enum class Decision { APPROVED, REFUSED, ALWAYS }
    /** Design loop r7 (judges r6 + r6b: the card must show WHAT will be done): the block's next lines (up to
     *  [MAX_PREVIEW]) are the action's preview — the recipients, the subject, the amount — shown inline in the card. */
    data class Gate(val action: String, val kind: Kind, val preview: List<String> = emptyList())
    const val MAX_PREVIEW = 3

    private val fence = Regex("```" + LANG + "[ \\t]*\\n(.*?)\\n?```", RegexOption.DOT_MATCHES_ALL)

    /** The gate of [text] (its first block), or null: none, or an empty action. */
    fun of(text: String): Gate? {
        val lines = fence.find(text)?.groupValues?.get(1)?.lineSequence()?.map { it.trim() }?.filter { it.isNotEmpty() }?.toList().orEmpty()
        val raw = lines.firstOrNull() ?: return null
        val action = raw.take(MAX_ACTION)
        return Gate(action, kindOf(action), lines.drop(1).take(MAX_PREVIEW).map { it.take(MAX_ACTION) })
    }

    /** [text] without its gate blocks (what the bubble shows). */
    fun strip(text: String): String = fence.replace(text, "").trim()

    // Design loop r15 (the Arabic room in Arabic): an Arabic action is sorted the same way (its words sit outside \b, which
    // only knows ASCII letters).
    private val pay = Regex("\\b(pa(y|ie|ye|yer|yez|iement|yment)|achet\\w*|buy|purchase|vir(e|er|ement)|transf[eé]r\\w*|commande[rz]?|order|r[eè]gl(e|er)\\s+la\\s+facture|abonne\\w*|subscribe)\\b|ادفع|دفع|اشتر|شراء", RegexOption.IGNORE_CASE)
    private val send = Regex("\\b(envo(i|y)\\w*|send\\w*|mail\\w*|e-mail\\w*|courriel|sms|texto|message\\s+à|écri(s|re|vez)\\s+à|r[eé]pond(s|re)\\s+à|post(e|er|ez)?\\s+(sur|on)|tweet\\w*|dm|reply|forward|transf[eé]rer\\s+le\\s+mail)\\b|إرسال|أرسل|ارسل|بالبريد", RegexOption.IGNORE_CASE)
    private val delete = Regex("\\b(supprim\\w*|effac\\w*|delete\\w*|remove\\w*|rm\\s+-|drop\\w*|d[eé]truire|vider)\\b|احذف|حذف", RegexOption.IGNORE_CASE)
    private val publish = Regex("\\b(publi\\w*|publish\\w*|d[eé]ploi\\w*|d[eé]ploy\\w*|deploy\\w*|release\\w*|push\\w*|merge\\w*|mettre\\s+en\\s+ligne|mise\\s+en\\s+ligne)\\b|انشر|نشر", RegexOption.IGNORE_CASE)

    /** The kind of [action] — payments first, then sends (the two never go ahead without asking). */
    fun kindOf(action: String): Kind = when {
        pay.containsMatchIn(action) -> Kind.PAY
        send.containsMatchIn(action) -> Kind.SEND
        delete.containsMatchIn(action) -> Kind.DELETE
        publish.containsMatchIn(action) -> Kind.PUBLISH
        else -> Kind.OTHER
    }

    /** « Toujours » is never offered for a payment or a send (Guest's rule). */
    fun mayAlways(kind: Kind): Boolean = kind != Kind.PAY && kind != Kind.SEND

    fun decisionOf(emoji: String): Decision? = when (emoji.trim()) {
        YES, "👍🏻", "👍🏼", "👍🏽", "👍🏾", "👍🏿", "✅" -> Decision.APPROVED
        ALWAYS -> Decision.ALWAYS
        NO, "👎", "🚫", "✖️" -> Decision.REFUSED
        else -> null
    }

    fun emojiOf(d: Decision): String = when (d) { Decision.APPROVED -> YES; Decision.REFUSED -> NO; Decision.ALWAYS -> ALWAYS }

    /** The person's reactions, message id → emoji in order (the person's answers carry [com.jarves.mh.model.PromptWrap.answers]). */
    fun personReactions(messages: List<ChatMessage>): Map<String, List<String>> {
        val out = LinkedHashMap<String, MutableList<String>>()
        for (m in messages) {
            if (!m.fromUser) continue
            val target = m.brief?.answers ?: continue
            out.getOrPut(target) { ArrayList() } += m.text.trim()
        }
        return out
    }

    /** Each gate message's decision: the person's first 👍 / ❌ on it (null while it waits). */
    fun decisions(messages: List<ChatMessage>): Map<String, Decision> {
        val gates = messages.filter { !it.fromUser && of(it.text) != null }.map { it.id }.toSet()
        val out = HashMap<String, Decision>()
        for ((id, emojis) in personReactions(messages)) {
            if (id !in gates) continue
            emojis.firstNotNullOfOrNull { decisionOf(it) }?.let { out[id] = it }
        }
        return out
    }

    /** What the asking member hears (engine words, never a bubble). */
    fun answerText(d: Decision, action: String): String = when (d) {
        Decision.APPROVED -> "La personne a répondu 👍 à ta demande de feu vert : « $action ». Fais exactement cette action, puis dis en une phrase ce que tu as fait."
        Decision.ALWAYS -> "La personne a répondu 👍 (Toujours, pour ce genre d’action dans ce salon) à ta demande : « $action ». Fais exactement cette action, puis dis en une phrase ce que tu as fait."
        Decision.REFUSED -> "La personne a répondu ❌ à ta demande de feu vert : « $action ». Ne fais PAS cette action. Dis en une phrase que tu ne l’as pas faite, et propose autre chose si c’est utile."
    }

    /** The room rule (engine words): how to ask the go-ahead. */
    fun rule(): String =
        "- Avant une action qui sort du salon (envoyer un message ou un mail, publier, déployer, payer, acheter, supprimer), demande le feu vert : " +
            "écris l’action exacte sur une ligne dans un bloc ```$LANG```, puis arrête-toi. La personne répond 👍 ou ❌ ; ne fais rien avant sa réponse."
}
