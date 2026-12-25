package com.jarves.mh.outlaw.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.7 polish (root review 20:10Z, Guest's « pas pro »): after 3 failures the agent asks in plain words — what it could not
 * do and why, in a person's words — never the tool's name nor the raw error.
 */
class V027PlainAskTest {
    private fun ask(tool: String, error: String, args: String) = LoopGuards.FailStreak().ask(tool, error, args)

    @Test fun installWithoutPermission_readsLikeAPerson() {
        assertEquals(
            "Je n’arrive pas à installer ffmpeg : il me manque une autorisation. Je change d’approche ou tu m’aides ?",
            ask("bash", "E: Could not open lock file /var/lib/dpkg/lock-frontend - open (13: Permission denied)", """{"command":"apt-get install -y ffmpeg"}"""),
        )
    }

    @Test fun otherSteps_plainWords() {
        assertEquals("Je n’arrive pas à lire Panier.kt : je ne le trouve pas. Je change d’approche ou tu m’aides ?",
            ask("read_file", "ENOENT: no such file or directory, open '/workspace/boutique/app/Panier.kt'", """{"path":"/workspace/boutique/app/Panier.kt"}"""))
        assertEquals("Je n’arrive pas à lancer les tests : ils échouent à chaque essai. Je change d’approche ou tu m’aides ?",
            ask("bash", "FAILURE: Build failed with an exception.\n> Task :app:test FAILED", """{"command":"./gradlew test"}"""))
        assertEquals("Je n’arrive pas à ouvrir la page de example.com : la connexion ne passe pas. Je change d’approche ou tu m’aides ?",
            ask("web_fetch", "java.net.UnknownHostException: Unable to resolve host \"example.com\"", """{"url":"https://example.com/a"}"""))
    }

    @Test fun neverAToolNameNorRawError() {
        val cases = listOf(
            Triple("bash", "bash: ffmpeg: command not found", """{"command":"ffmpeg -i a.mp4 b.mp3"}"""),
            Triple("edit_file", "Error: old_string not found in file", """{"path":"src/Panier.kt"}"""),
            Triple("mcp__github__create_issue", "HTTP 403 Forbidden: Resource not accessible by integration", "{}"),
            Triple("browser_navigate", "net::ERR_TIMED_OUT", """{"url":"https://shop.example.org"}"""),
            Triple("weird_tool", "", ""),
        )
        cases.forEach { (tool, err, args) ->
            val q = ask(tool, err, args)
            assertTrue(q, q.startsWith(LoopGuards.ASK_PREFIX) && q.endsWith("?"))
            assertFalse("no tool name: $q", q.contains(tool) || q.contains("mcp") || q.contains("bash") || q.contains("_"))
            assertFalse("no raw error: $q", Regex("(?i)error|forbidden|403|ERR_|not found in|command not found|exception").containsMatchIn(q))
            assertFalse("no fence nor quote of a command: $q", q.contains("«") || q.contains("`") || q.contains("("))
        }
    }

    @Test fun theLoopStillAsksAfterThree() {
        val s = LoopGuards.FailStreak()
        val a = """{"command":"apt install ffmpeg"}"""
        assertEquals(null, s.record("bash", true, "Permission denied", a))
        assertEquals(null, s.record("bash", true, "Permission denied", a))
        assertEquals("Je n’arrive pas à installer ffmpeg : il me manque une autorisation. Je change d’approche ou tu m’aides ?", s.record("bash", true, "Permission denied", a))
    }
}
