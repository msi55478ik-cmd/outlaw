package com.jarves.mh.outlaw.agents

import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.ChatMessage

/**
 * 0.2.4: the group chats on the Buzz room loop ([BuzzRoom]). One room per group conversation (key « projet:chat »), made
 * from the conversation's visible messages the first time the person writes there after the app started. A group's chat
 * runs ONE engine turn at a time: the person's message is the first member's visible turn; every later member's turn is
 * silent (no bubble of the person's) and carries the room — the rules, the recent messages by name and what to answer —
 * in its wrap. When a turn ends its answer goes back into the room, which wakes the others, and the next turn is handed
 * out, until nobody is woken (silence, chain budget). A failed turn stops the loop. Pure: no Android.
 */
class GroupRooms(private val agentChainBudget: Int = DEFAULT_CHAIN_BUDGET) {
    /** One engine turn to start: whose, the text of its user message, the room framing for the engine, silent or not. */
    data class Dispatch(val member: BuzzRoom.Member, val bubble: String, val room: String, val silent: Boolean)

    private class Live(val room: BuzzRoom.Room, var turn: BuzzRoom.Turn? = null)
    private val rooms = HashMap<String, Live>()

    /** 0.2.6 item 1: « Les agents peuvent s’écrire entre eux », read at each agent-to-agent hop (set by the app). */
    @Volatile var talk: () -> Boolean = { true }

    /**
     * 0.2.6 item 1 (Paperclip: rounds exhausted → the person decides): the members of [key] who went back and forth too
     * often since the person last spoke — each pair once; the room rests and the person is told.
     */
    @Synchronized
    fun takeLoops(key: String): List<List<BuzzRoom.Member>> {
        val room = rooms[key]?.room ?: return emptyList()
        return room.escalations().map { ids -> room.members.filter { it.id in ids } }
    }

    /** The person wrote [text] in the group chat [key]. Returns the turn to start now, or null when one is running. */
    @Synchronized
    fun onPerson(key: String, members: List<BuzzRoom.Member>, thread: List<ChatMessage>, speakers: Map<String, String>, text: String): Dispatch? {
        val live = rooms[key]?.takeIf { it.room.members == members } ?: Live(seeded(members, thread, speakers)).also { rooms[key] = it }
        live.room.post(null, text)
        if (live.turn != null) return null
        return next(live, firstVisible = text)
    }

    /** The running turn of [key] ended with [reply]; returns the next turn to start, or null when the room rests. */
    @Synchronized
    fun onTurnEnded(key: String, reply: String, failed: Boolean = false): Dispatch? {
        val live = rooms[key] ?: return null
        val turn = live.turn ?: return null
        live.turn = null
        live.room.complete(turn, if (failed) "" else BuzzRoom.stripOwnName(reply, turn.member.name))
        if (failed) { rooms.remove(key); return null }
        return next(live, firstVisible = null)
    }

    @Synchronized fun typing(key: String): Set<String> = rooms[key]?.room?.typing().orEmpty()
    @Synchronized fun isRunning(key: String): Boolean = rooms[key]?.turn != null
    @Synchronized fun forget(key: String) { rooms.remove(key) }

    private fun next(live: Live, firstVisible: String?): Dispatch? {
        val turn = live.room.nextTurn() ?: return null
        live.turn = turn
        val room = BuzzRoom.MARK + "\n" + BuzzRoom.prompt(turn, live.room.history(), live.room.members) + "\n" + BuzzRoom.MARK_END
        val visible = firstVisible != null && turn.events.any { it.authorId == null && it.text == firstVisible }
        val bubble = if (visible) firstVisible!! else BuzzRoom.stripReaction(turn.events.last().text)
        return Dispatch(turn.member, bubble, room, silent = !visible)
    }

    private fun seeded(members: List<BuzzRoom.Member>, thread: List<ChatMessage>, speakers: Map<String, String>): BuzzRoom.Room {
        val room = BuzzRoom.Room(members, BuzzRoom.Config(agentChainBudget = agentChainBudget), AgentRelay(talk = { talk() }))
        for (m in thread) {
            if (m.fromUser) {
                if (!m.auto && m.autoKind != AutoKind.GROUP_TURN && m.text.isNotBlank()) room.seed(null, m.text)
            } else {
                val who = speakers[m.id] ?: continue
                // 0.2.5: without the « Nom : » a member may have copied from the room's lines (it would teach the next one).
                val body = BuzzRoom.stripOwnName(BuzzRoom.stripReaction(m.text), members.firstOrNull { it.id == who }?.name.orEmpty())
                if (!BuzzRoom.isSilence(body) && !BuzzRoom.isBareAck(body)) room.seed(who, body)
            }
        }
        return room
    }

    companion object {
        const val DEFAULT_CHAIN_BUDGET = 5

        /**
         * 0.2.5 (Guest 6 nov. 10:55, salon-astra.jpg: « Aucun moteur ne tourne… le dossier est vide »): every member's turn
         * says where the room works — the project and what is at its root — or that it is a free chat with no folder.
         */
        fun workspaceLine(project: String?, files: List<String>?): String {
            if (project.isNullOrBlank()) return "Cadre : discussion libre, sans projet ni dossier de travail ; réponds avec ce que tu sais, " +
                "ne cherche pas de fichiers."
            val shown = files.orEmpty().filter { it.isNotBlank() && !it.startsWith(".") }.sorted().take(MAX_FILES)
            val more = files.orEmpty().count { it.isNotBlank() && !it.startsWith(".") } - shown.size
            val list = when {
                shown.isEmpty() -> "son dossier est encore vide"
                more > 0 -> "à sa racine : " + shown.joinToString(", ") + " et $more autres"
                else -> "à sa racine : " + shown.joinToString(", ")
            }
            return "Cadre : le salon travaille dans le projet « ${project.trim()} » ($list). C’est ton dossier de travail, ouvre-le avant de dire qu’il manque quelque chose."
        }

        private const val MAX_FILES = 30
    }
}
