package com.jarves.mh.runtime

import com.jarves.mh.model.ChatMessage
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PERF127 #1: a Claude Code chat keeps its CLI session across messages (`--resume <uuid>`) and sends only the new
 * message, instead of re-sending the whole history every turn. Reached by reflection so that on aecf7698 (where
 * none of it exists) these tests fail red instead of not compiling.
 */
class Perf127ClaudeResumeTest {
    private val inv by lazy { Class.forName("com.jarves.mh.runtime.ClaudeCliInvocation") }
    private val storeCls by lazy { Class.forName("com.jarves.mh.runtime.ClaudeResumeStore") }
    private fun call(name: String, vararg a: Any?): Any? =
        inv.methods.first { it.name == name && it.parameterCount == a.size }.invoke(null, *a)
    private fun on(o: Any, name: String, vararg a: Any?): Any? =
        o.javaClass.methods.first { it.name == name && it.parameterCount == a.size }.invoke(o, *a)

    private val sid = "3f1c2b7e-9a4d-4e21-b0c3-5d6e7f809a1b"
    private val tmp = Files.createTempDirectory("perf127").toFile()
    private val guestProjects = File(tmp, "root/.claude/projects").apply { mkdirs() }
    private fun store(): Any = storeCls.constructors.first().newInstance(File(tmp, "claude-resume"), { id: String ->
        storeCls.getMethod("guestSessionExists", File::class.java, String::class.java).invoke(null, guestProjects, id) as Boolean
    })
    private fun fp(project: String, history: List<ChatMessage>, key: String = "CLAUDE|https://api.anthropic.com|claude-sonnet-4-6"): String =
        call("fingerprint", project, key, call("userParts", history)) as String
    private fun putSessionFile(id: String) = File(guestProjects, "-workspace-demo").apply { mkdirs() }.let { File(it, "$id.jsonl").writeText("{}") }

    private val turn1 = listOf(ChatMessage(fromUser = true, text = "Crée une app météo"))
    private val turn2 = turn1 + ChatMessage(fromUser = false, text = "C’est fait.") + ChatMessage(fromUser = true, text = "Ajoute un thème sombre")

    @Test
    fun theSecondMessageResumesTheSessionAndSendsOnlyTheNewMessage() {
        putSessionFile(sid)
        val s = store()
        on(s, "save", fp("p1", turn1), sid)
        val resume = on(s, "resumeIdFor", fp("p1", turn2.dropLast(1))) as String?
        assertEquals(sid, resume)
        val plan = call("plan", "claude", "claude-sonnet-4-6", null, "FULL HISTORY + Ajoute un thème sombre", "Ajoute un thème sombre", resume)!!
        @Suppress("UNCHECKED_CAST") val args = on(plan, "getArgs") as List<String>
        val i = args.indexOf("--resume")
        assertTrue(i >= 0)
        assertEquals(sid, args[i + 1])
        assertEquals("Ajoute un thème sombre", on(plan, "getStdin"))
    }

    @Test
    fun anEditedChatAnotherProjectOrAnotherModelStartsFresh() {
        putSessionFile(sid)
        val s = store()
        on(s, "save", fp("p1", turn1), sid)
        val edited = listOf(ChatMessage(fromUser = true, text = "Crée une app calculatrice"))
        assertNull(on(s, "resumeIdFor", fp("p1", edited)))
        assertNull(on(s, "resumeIdFor", fp("p2", turn1)))
        assertNull(on(s, "resumeIdFor", fp("p1", turn1, key = "CLAUDE|https://api.anthropic.com|claude-opus-4-7")))
        val plan = call("plan", "claude", "m", null, "FULL", "new", null)!!
        @Suppress("UNCHECKED_CAST") val args = on(plan, "getArgs") as List<String>
        assertFalse(args.contains("--resume"))
        assertEquals("FULL", on(plan, "getStdin"))
    }

    @Test
    fun aMissingSessionFileOrAForgottenOneStartsFresh() {
        val s = store()
        on(s, "save", fp("p1", turn1), sid)
        assertNull(on(s, "resumeIdFor", fp("p1", turn1)))
        putSessionFile(sid)
        assertNotNull(on(s, "resumeIdFor", fp("p1", turn1)))
        on(s, "forget", fp("p1", turn1))
        assertNull(on(s, "resumeIdFor", fp("p1", turn1)))
    }

    @Test
    fun onlyAPlainUuidCanReachArgv() {
        val plan = call("plan", "claude", "m", null, "FULL", "new", "--dangerously-skip-permissions")!!
        @Suppress("UNCHECKED_CAST") val args = on(plan, "getArgs") as List<String>
        assertFalse(args.contains("--resume"))
        assertFalse(args.contains("--dangerously-skip-permissions"))
        assertEquals("FULL", on(plan, "getStdin"))
        putSessionFile(sid)
        val s = store()
        on(s, "save", fp("p1", turn1), "../../etc/passwd")
        assertNull(on(s, "resumeIdFor", fp("p1", turn1)))
    }

    @Test
    fun theSessionIdIsReadFromTheStream() {
        assertEquals(sid, call("sessionIdFrom", """{"type":"system","subtype":"init","session_id":"$sid","tools":[]}"""))
        assertEquals(sid, call("sessionIdFrom", """{"type":"result","subtype":"success","session_id":"$sid"}"""))
        assertNull(call("sessionIdFrom", """{"type":"result","session_id":"not-a-uuid"}"""))
        assertNull(call("sessionIdFrom", "plain text"))
    }
}
