package com.jarves.mh.outlaw.agents

/*
 * Portions ported from Block's Buzz (https://github.com/block/buzz), crates/buzz-acp — queue.rs (per-scope event queue,
 * oldest-pending flush that drains every pending event into one batch, steer merge framing), lib.rs / pool.rs (👀 "seen"
 * and 💬 "working" lifecycle reactions, typing while a turn runs), config.rs (RespondTo gate, ignore-self,
 * context_message_limit = 12), base_prompt.md (Communication Patterns: reply to a human who asked, otherwise silence is
 * correct, never a bare acknowledgement, @Name only to get attention) and desktop managed_agents/personas.rs (the
 * built-in personas' occasional-emoji voice). Copyright Block, Inc. Licensed under the Apache License, Version 2.0.
 * Rewritten in Kotlin for Outlaw; see NOTICE.
 */

/**
 * 0.2.4 group room (Guest 5 nov. 14:12: « les agents s'arrêtent après chaque tour… ça ne ressemble même pas à des
 * discussions humaines… regarde Buzz »). The Buzz harness loop, pure (no Android): every message in the room — the
 * person's or an agent's — is an event; each member other than its author is woken by it (only the @named ones when a
 * message names members); a member's pending events are drained into ONE turn, oldest pending first; events that land
 * while a member works are merged into its next turn as a steer; a member with nothing new answers `[silence]` and posts
 * nothing; a reply that is only an ```outlaw-react``` block is a reaction on the message, not a bubble. Agents' messages
 * wake the others, so the room keeps talking on its own, until [Config.agentChainBudget] agent messages since the
 * person last spoke — then it rests until the person speaks again.
 */
object BuzzRoom {
    data class Member(val id: String, val name: String)

    /** One message of the room. [authorId] null = the person. */
    data class Event(val id: String, val authorId: String?, val text: String, val seq: Long)

    /** Port of buzz-acp `RespondTo`: whose messages wake a member (the allowlist mode has no use in one room). */
    enum class RespondTo { OWNER_ONLY, ANYONE, NOBODY }

    data class Config(
        val respondTo: RespondTo = RespondTo.ANYONE,
        /** buzz-acp `--context-message-limit` default. */
        val contextMessageLimit: Int = 12,
        /** Agent messages since the person's last one that still wake other members (Buzz relies on silence alone). */
        val agentChainBudget: Int = 6,
        /** buzz-acp `MAX_BATCH_EVENTS`. */
        val maxBatchEvents: Int = 50,
    )

    /** One member's turn: the events drained for it, and whether some arrived while it was working (steer framing). */
    data class Turn(val member: Member, val events: List<Event>, val steer: Boolean, val prior: Event? = null)

    /** What a finished turn did: the message it posted (null when silent or reaction-only) and its reaction, if any. */
    data class Outcome(val posted: Event?, val reaction: String?)

    const val SEEN = "👀"
    const val WORKING = "💬"
    const val SILENCE = "[silence]"
    /** Wraps the room framing in an engine prompt (the session then adds no « Déjà répondu » of its own). */
    const val MARK = "<outlaw-room>"
    const val MARK_END = "</outlaw-room>"

    /**
     * [relay] (0.2.6 item 1): who an agent's message may wake — « Les agents peuvent s’écrire entre eux » and Paperclip's
     * cap on back-and-forths between the same two agents ([AgentRelay]); the person's messages always wake.
     */
    class Room(val members: List<Member>, val config: Config = Config(), val relay: AgentRelay = AgentRelay()) {
        private val log = ArrayList<Event>()
        private val pending = LinkedHashMap<String, ArrayList<Event>>()
        private val steerFlag = HashSet<String>()
        private val inFlight = HashMap<String, Turn>()
        private val reactions = HashMap<String, LinkedHashMap<String, String>>()
        private val prior = HashMap<String, Event>()
        private var openFrom = 0
        private var freshPerson = false
        private var seq = 0L
        private var chain = 0

        /** Posts a message into the room (the person's when [authorId] is null) and wakes the members it reaches. */
        fun post(authorId: String?, text: String): Event {
            val ev = Event("m" + (++seq), authorId, text, seq)
            log += ev
            if (authorId == null) { chain = 0; freshPerson = true; relay.onPerson() } else chain++
            for (m in recipients(ev)) {
                pending.getOrPut(m.id) { ArrayList() }.let { q -> q += ev; while (q.size > 500) q.removeAt(0) }
                inFlight[m.id]?.let { working -> steerFlag += m.id; prior.putIfAbsent(m.id, working.events.last()) }
                react(ev.id, m.id, SEEN)
            }
            return ev
        }

        private fun recipients(ev: Event): List<Member> {
            val gate = when (config.respondTo) {
                RespondTo.NOBODY -> false
                RespondTo.OWNER_ONLY -> ev.authorId == null
                RespondTo.ANYONE -> ev.authorId == null || chain <= config.agentChainBudget
            }
            if (!gate) return emptyList()
            val others = members.filter { it.id != ev.authorId } // ignore-self
            val named = mentions(ev.text, others)
            val reached = if (named.isNotEmpty()) others.filter { it.id in named } else others
            // 0.2.6 item 1: an agent's message wakes another only through the relay (switch, no ping-pong).
            return if (ev.authorId == null) reached else reached.filter { relay.relay(ev.authorId, it.id) }
        }

        /** The pairs of agents that went back and forth too often since the person last spoke (each once). */
        fun escalations(): List<Set<String>> = relay.escalations()

        /**
         * The next turn to run, or null: the member (not already working) whose pending queue holds the oldest event;
         * on a tie the order starts after the member who opened last time, so the same member does not always open. All its pending events
         * are drained into the turn (up to [Config.maxBatchEvents]); the 👀 on them becomes 💬.
         */
        fun nextTurn(): Turn? {
            val ready = pending.filter { (id, q) -> q.isNotEmpty() && !inFlight.containsKey(id) }
            if (ready.isEmpty()) return null
            val n = members.size.coerceAtLeast(1)
            val id = ready.minWith(compareBy<Map.Entry<String, ArrayList<Event>>>({ it.value.first().seq }, { (members.indexOfFirst { m -> m.id == it.key } - openFrom + n) % n })).key
            if (freshPerson) { freshPerson = false; openFrom = members.indexOfFirst { it.id == id } + 1 }
            val q = pending.getValue(id)
            val batch = q.take(config.maxBatchEvents)
            q.subList(0, batch.size).clear()
            val member = members.first { it.id == id }
            val steer = steerFlag.remove(id)
            val turn = Turn(member, batch, steer = steer, prior = prior.remove(id).takeIf { steer })
            inFlight[id] = turn
            batch.forEach { react(it.id, id, WORKING) }
            return turn
        }

        /** Ends [turn] with the member's [reply]: posts it unless silent, a bare acknowledgement or reaction-only. */
        fun complete(turn: Turn, reply: String): Outcome {
            val id = turn.member.id
            inFlight.remove(id)
            turn.events.forEach { e -> reactions[e.id]?.let { if (it[id] == WORKING || it[id] == SEEN) it.remove(id) } }
            val emoji = AgentReactions.of(reply)
            emoji?.let { react(turn.events.last().id, id, it) }
            val body = stripReaction(reply)
            val askedByName = turn.events.any { it.authorId == null && turn.member.id in mentions(it.text, members) }
            if (isSilence(body) || (isBareAck(body) && !askedByName)) return Outcome(null, emoji)
            return Outcome(post(id, body), emoji)
        }

        /** Logs a message that is already in the conversation (a reopened group): history only, nobody is woken. */
        fun seed(authorId: String?, text: String): Event = Event("m" + (++seq), authorId, text, seq).also { log += it }

        /** Members currently working (shown as « … écrit » under the room). */
        fun typing(): Set<String> = inFlight.keys.toSet()
        fun pendingMembers(): Set<String> = pending.filter { it.value.isNotEmpty() }.keys.toSet()
        fun pendingFor(id: String): List<Event> = pending[id].orEmpty().toList()
        fun reactionsOn(eventId: String): Map<String, String> = reactions[eventId].orEmpty().toMap()
        fun history(): List<Event> = log.toList()

        private fun react(eventId: String, memberId: String, emoji: String) {
            reactions.getOrPut(eventId) { LinkedHashMap() }[memberId] = emoji
        }
    }

    /** 0.2.4: what a group chat shows of its members' answers. */
    data class GroupView(
        /** Agent messages that are no bubble: [silence], a bare acknowledgement, a reaction alone. */
        val hidden: Set<String>,
        /** Message id → the members' reactions on it, in order (member id, emoji). */
        val reactions: Map<String, List<Pair<String, String>>>,
    )

    /**
     * The group's [messages] as the screen shows them: a member's silence or bare acknowledgement is hidden, and a member's
     * reaction lands on the last visible message before its answer that is not its own — the person's or another member's.
     */
    fun groupView(messages: List<com.jarves.mh.model.ChatMessage>, speakers: Map<String, String>): GroupView {
        val hidden = HashSet<String>()
        val reactions = LinkedHashMap<String, MutableList<Pair<String, String>>>()
        val visible = ArrayList<Pair<String, String?>>() // (message id, author: null = the person)
        for (m in messages) {
            if (m.fromUser) {
                if (!m.auto && m.autoKind != com.jarves.mh.model.AutoKind.GROUP_TURN) visible += m.id to null
                continue
            }
            val who = speakers[m.id] ?: continue
            val emoji = AgentReactions.of(m.text)
            if (emoji != null) visible.lastOrNull { it.second != who }?.let { (target, _) -> reactions.getOrPut(target) { ArrayList() } += who to emoji }
            val body = stripReaction(m.text)
            if (m.workItems.isEmpty() && (isSilence(body) || isBareAck(body))) hidden += m.id else visible += m.id to who
        }
        return GroupView(hidden, reactions)
    }

    /** The member whose turn runs now (the last turn message's speaker), or null when nothing runs. */
    fun answering(messages: List<com.jarves.mh.model.ChatMessage>, running: Boolean): String? =
        if (!running) null else messages.lastOrNull { it.fromUser }?.brief?.speaker

    /** The members @named in [text] (« @Honey », « @Pollen, ») — exact display names, as in Buzz. */
    fun mentions(text: String, members: List<Member>): Set<String> =
        members.filter { m -> Regex("(^|\\s)@" + Regex.escape(m.name) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE).containsMatchIn(text) }.map { it.id }.toSet()

    fun isSilence(text: String): Boolean {
        val t = text.trim()
        return t.isEmpty() || t.equals(SILENCE, true) || t.equals("(silence)", true)
    }

    private val acks = listOf(
        "ok", "okay", "d’accord", "compris", "bien reçu", "reçu", "noté", "c’est noté", "parfait", "entendu",
        "ça marche", "got it", "confirmed", "acknowledged", "noted", "aligned", "standing by", "sounds good", "agreed", "je suis d’accord",
    )

    /** Buzz base_prompt « Never publish a bare acknowledgement »: a message that only confirms, agrees or signs off. */
    fun isBareAck(text: String): Boolean {
        // A typed apostrophe (') and the typographic one (’) read the same.
        val t = text.trim().lowercase().replace('\'', '’').trimEnd('.', '!', ' ', '…').trim()
        return t.length <= 24 && acks.any { t == it || t == "$it merci" || t == "merci, $it" }
    }

    private val reactFence = Regex("```" + AgentReactions.LANG + "[ \\t]*\\n.*?\\n?```", RegexOption.DOT_MATCHES_ALL)
    fun stripReaction(text: String): String = reactFence.replace(text, "").trim()

    /**
     * 0.2.5 (Guest 6 nov. 10:55, x-refs/guest-bugs-025/salon-mariner-latex.jpg: « Mariner : … » inside Mariner's own bubble):
     * the room's history reads « Nom : texte », and a member copies it. Its own name in front of its message is taken off —
     * plain, bold or italic, any colon; a name later in the text stays.
     */
    fun stripOwnName(text: String, name: String): String {
        if (name.isBlank()) return text
        val r = Regex("^\\s*([*_]{1,2})?" + Regex.escape(name.trim()) + "([*_]{1,2})?\\s*[:：]([*_]{1,2})?\\s*", RegexOption.IGNORE_CASE)
        return r.replaceFirst(text, "")
    }

    /** The room rules every member is given (French, like the other briefs), from Buzz's Communication Patterns. */
    fun rules(me: String, others: List<String>): String =
        "Tu es « $me » dans une discussion de groupe avec la personne et ${others.joinToString(", ")}. " +
            "Parle comme dans un vrai groupe d’amis : court, naturel, en ton nom, un emoji de temps en temps quand il vient tout seul (jamais à chaque phrase). " +
            "Réponds aux autres membres aussi, pas seulement à la personne : rebondis, complète, contredis gentiment. " +
            "Pour t’adresser à quelqu’un, écris @Nom. " +
            "N’écris jamais ton propre nom en tête de ton message (pas de « $me : »), l’appli l’affiche déjà au-dessus de ta bulle. " +
            "Si la personne t’a posé une question, réponds-lui toujours. Sinon, si tu n’as rien de neuf à ajouter, réponds seulement $SILENCE : c’est normal et c’est mieux. " +
            "Jamais de message qui ne fait qu’acquiescer (« D’accord », « Compris », « Bien reçu »). " +
            "Pour simplement réagir à un message, mets un seul emoji dans un bloc ```outlaw-react``` et rien d’autre.\n" +
            // 0.2.5 Buzz B: the go-ahead by reaction.
            BuzzGates.rule() + "\n" +
            // 0.2.5 Buzz C: the shared canvas.
            BuzzCanvas.rule()

    /** The turn's prompt: rules, the recent room history by name, then the event(s) to answer (Buzz semantic sections). */
    fun prompt(turn: Turn, history: List<Event>, members: List<Member>, contextLimit: Int = Config().contextMessageLimit): String {
        val nameOf = { id: String? -> if (id == null) "La personne" else members.firstOrNull { it.id == id }?.name ?: "Un membre" }
        val first = turn.events.first().seq
        val context = history.filter { it.seq < first }.takeLast(contextLimit)
        val sb = StringBuilder(rules(turn.member.name, members.filter { it.id != turn.member.id }.map { it.name })).append("\n\n")
        if (context.isNotEmpty()) sb.append(section("conversation-context", context.joinToString("\n") { line(nameOf(it.authorId), it.text) })).append("\n\n")
        if (turn.steer && turn.prior != null) {
            sb.append(section("what-you-were-working-on", line(nameOf(turn.prior.authorId), turn.prior.text))).append("\n\n")
            val rest = turn.events
            sb.append("<new-message-arrived-while-you-were-working count=\"${rest.size}\">\n")
                .append(rest.joinToString("\n") { line(nameOf(it.authorId), it.text) }).append("\n</new-message-arrived-while-you-were-working>\n\n")
            sb.append("Un message est arrivé pendant que tu répondais. Tiens-en compte s’il te concerne.")
        } else {
            sb.append(section("messages", turn.events.joinToString("\n") { line(nameOf(it.authorId), it.text) }))
        }
        return sb.toString()
    }

    private fun line(name: String, text: String) = "$name : " + esc(stripReaction(text)).take(1_200)
    private fun section(tag: String, body: String) = "<$tag>\n$body\n</$tag>"
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
