package com.jarves.mh.runtime

import com.jarves.mh.model.ChatMessage
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RV-127 MUST-1: « Modifier » / « Renvoyer » never resume the Claude Code session that holds the replaced turn, and two
 * chats that open with the same words never share a session. Runs the real store, the real resume choice and the real
 * argv/stdin plan, turn after turn as the bridge does (reflection, so these fail red on sources without them).
 */
class Perf127ResumeEditTest {
    private val inv by lazy { Class.forName("com.jarves.mh.runtime.ClaudeCliInvocation") }
    private val storeCls by lazy { Class.forName("com.jarves.mh.runtime.ClaudeResumeStore") }
    private fun call(name: String, vararg a: Any?): Any? =
        inv.methods.first { it.name == name && it.parameterCount == a.size }.invoke(null, *a)
    private fun on(o: Any, name: String, vararg a: Any?): Any? =
        o.javaClass.methods.first { it.name == name && it.parameterCount == a.size }.invoke(o, *a)
    private val tmp = Files.createTempDirectory("perf127edit").toFile()
    private val store: Any by lazy { storeCls.constructors.first().newInstance(File(tmp, "claude-resume"), { _: String -> true }) }
    private val key = "CLAUDE|https://api.anthropic.com|claude-sonnet-4-6"

    /** One Claude turn as the bridge runs it: take the resume id, build argv + stdin, save after a good exit. */
    private fun turn(history: List<ChatMessage>, sessionAfter: String?): Pair<List<String>, String> {
        val choice = call("takeResume", store, "p1", key, history)!!
        val resumeId = on(choice, "getResumeId") as String?
        val full = "FULL:" + history.joinToString("|") { it.text }
        val plan = call("plan", "claude", "claude-sonnet-4-6", null, full, history.last().text, resumeId)!!
        @Suppress("UNCHECKED_CAST") val args = on(plan, "getArgs") as List<String>
        if (sessionAfter != null) on(store, "save", on(choice, "getFingerprintAfter"), sessionAfter)
        return args to (on(plan, "getStdin") as String)
    }
    private fun resumed(args: List<String>): String? = args.indexOf("--resume").takeIf { it >= 0 }?.let { args[it + 1] }

    private val s1 = "11111111-1111-4111-8111-111111111111"
    private val s2 = "22222222-2222-4222-8222-222222222222"
    private val s3 = "33333333-3333-4333-8333-333333333333"
    private val u1 = ChatMessage(fromUser = true, text = "Crée une app météo")
    private val a1 = ChatMessage(fromUser = false, text = "C’est fait.")
    private val u2 = ChatMessage(fromUser = true, text = "Ajoute un thème sombre")

    @Test
    fun modifierAndRenvoyerNeverResumeTheReplacedTurn() {
        assertNull(resumed(turn(listOf(u1), s1).first))
        val (args2, stdin2) = turn(listOf(u1, a1, u2), s2)
        assertEquals("the normal next message resumes", s1, resumed(args2))
        assertEquals("Ajoute un thème sombre", stdin2)

        // « Modifier » message 2: same earlier user side, new words → fresh session, the full prompt on stdin.
        val (args3, stdin3) = turn(listOf(u1, a1, ChatMessage(fromUser = true, text = "Ajoute plutôt un thème clair")), null)
        assertFalse(args3.contains("--resume"))
        assertEquals("FULL:Crée une app météo|C’est fait.|Ajoute plutôt un thème clair", stdin3)

        // « Renvoyer » message 2 as it was → fresh again, never the session that already holds it.
        val (args4, stdin4) = turn(listOf(u1, a1, u2), null)
        assertFalse(args4.contains("--resume"))
        assertEquals("FULL:Crée une app météo|C’est fait.|Ajoute un thème sombre", stdin4)
    }

    @Test
    fun aGoodResumedTurnIsResumedByTheNextMessage() {
        turn(listOf(u1), s1)
        assertEquals(s1, resumed(turn(listOf(u1, a1, u2), s2).first))
        val a2 = ChatMessage(fromUser = false, text = "Voilà.")
        val u3 = ChatMessage(fromUser = true, text = "Et une icône")
        val (args3, stdin3) = turn(listOf(u1, a1, u2, a2, u3), s3)
        assertEquals(s2, resumed(args3))
        assertEquals("Et une icône", stdin3)
    }

    @Test
    fun twoChatsThatOpenWithTheSameWordsNeverShareASession() {
        val chatA = ChatMessage(fromUser = true, text = "salut")
        val chatB = ChatMessage(fromUser = true, text = "salut")
        turn(listOf(chatA), s1)
        val (argsB, stdinB) = turn(listOf(chatB, ChatMessage(fromUser = false, text = "Salut !"), ChatMessage(fromUser = true, text = "fais un jeu")), null)
        assertFalse("chat B never resumes chat A's session", argsB.contains("--resume"))
        assertTrue(stdinB.startsWith("FULL:salut|"))
        val (argsA, _) = turn(listOf(chatA, ChatMessage(fromUser = false, text = "Salut !"), ChatMessage(fromUser = true, text = "fais une liste")), s2)
        assertEquals("chat A still resumes its own session", s1, resumed(argsA))
    }
}
