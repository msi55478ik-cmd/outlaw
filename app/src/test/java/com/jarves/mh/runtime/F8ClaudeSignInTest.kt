package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F8 (beta 4): Claude's sign-in finished on the phone. The CLI's own `claude setup-token` runs in a terminal; its
 * `$BROWSER` hands the app Anthropic's sign-in page, a pasted code goes back into the CLI, and the token it prints goes
 * to the vault and is wiped. Red on 7e937c75 (no ClaudeSignIn).
 */
class F8ClaudeSignInTest {
    private val tmp: File = Files.createTempDirectory("f8signin").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @After fun tearDown() { scope.cancel(); tmp.deleteRecursively() }

    /** The URL Claude Code 2.1.311 handed `$BROWSER` on 27 Oct 2026 (challenge and state shortened). */
    private val measured = "https://claude.com/cai/oauth/authorize?code=true&client_id=9d1c250a-e61b-44d9-88ed-5944d1962f5e" +
        "&response_type=code&redirect_uri=http%3A%2F%2Flocalhost%3A33921%2Fcallback&scope=user%3Ainference&code_challenge=JVLo&code_challenge_method=S256&state=Ad3d"
    private val token = "sk-ant-oat01-" + "aB3_x-".repeat(15) + "Zz9"

    @Test fun onlyAnthropicsOwnHttpsSignInPageIsOpened() {
        assertTrue(ClaudeSignIn.isSignInUrl(measured))
        assertTrue(ClaudeSignIn.isSignInUrl("https://claude.ai/oauth/authorize?code=true"))
        assertFalse(ClaudeSignIn.isSignInUrl(measured.replace("https://", "http://")))
        assertFalse(ClaudeSignIn.isSignInUrl("https://claude.com.evil.example/cai/oauth/authorize"))
        assertFalse(ClaudeSignIn.isSignInUrl("https://user@claude.com/cai/oauth/authorize"))
        assertFalse(ClaudeSignIn.isSignInUrl("https://claude.com/download"))
        assertFalse(ClaudeSignIn.isSignInUrl("intent://claude.com/cai/oauth/authorize"))
        assertFalse(ClaudeSignIn.isSignInUrl(null))
    }

    @Test fun theTokenIsReadWholeAndColouredButNotWhileStillArriving() {
        val printed = "\u001B[32mLong-lived token:\u001B[0m\r\n\u001B[1m$token\u001B[22m\r\nStore this token securely.\r\n"
        assertEquals(token, ClaudeSignIn.extractToken(printed))
        assertNull("half a token is never taken", ClaudeSignIn.extractToken("token: " + token.substring(0, 60)))
        assertNull(ClaudeSignIn.extractToken("Paste code here if prompted > "))
        assertEquals("the session's terminal is wide enough that the token never wraps", 400, ClaudeSignIn.PTY_COLUMNS)
        assertEquals("a blank line after it is fine", token, ClaudeSignIn.extractToken("$token\r\n\r\nStore this token securely.\r\n"))
    }

    /** Critic SHOULD-2: a token cut by a line wrap (a CLI that ignores the terminal width) is never saved half. */
    @Test fun aWrappedTokenIsNeverTakenAsAWholeOne() {
        val wrapped = "Long-lived token:\r\n${token.substring(0, 60)}\r\n${token.substring(60)}\r\nStore this token securely.\r\n"
        assertNull(ClaudeSignIn.extractToken(wrapped))
        val boxed = "│ ${token.substring(0, 60)} │\r\n│ ${token.substring(60)}   │\r\n"
        assertNull(ClaudeSignIn.extractToken(boxed))
    }

    /** Critic SHOULD-3: a token left by an app that died before its wipe is gone when the next controller starts. */
    @Test fun leftoversOfADeadSessionAreWiped() {
        val out = File(tmp, "left.out").apply { writeText("x\r\n$token\r\n") }
        val url = File(tmp, "left.url").apply { writeText(measured) }
        ClaudeSignInSession.wipeLeftovers(out, url)
        assertFalse(out.exists())
        assertFalse(url.exists())
    }

    @Test fun aPastedCodeIsCleanedAndAnythingElseRefused() {
        assertEquals("abc-1_X#st4te", ClaudeSignIn.cleanCode("  abc-1_X#st4te \n"))
        assertNull(ClaudeSignIn.cleanCode("abc; rm -rf /"))
        assertNull(ClaudeSignIn.cleanCode("   "))
    }

    @Test fun theCliRunsWithItsOwnBrowserHookAndNothingCanShadowTheSignIn() {
        val env = ClaudeSignIn.environment()
        assertEquals(ClaudeSignIn.HELPER_GUEST, env["BROWSER"])
        assertEquals("", env["ANTHROPIC_API_KEY"])
        assertEquals("", env["CLAUDE_CODE_OAUTH_TOKEN"])
        assertEquals(listOf("claude", "setup-token"), ClaudeSignIn.command)
        assertTrue("the URL argument is quoted", "\"\$1\"" in ClaudeSignIn.helperScript())
        assertTrue(ClaudeSignIn.helperScript().contains("> ${ClaudeSignIn.URL_FILE_GUEST}"))
    }

    @Test fun whyACliStoppedIsReadFromItsWords() {
        assertEquals(ClaudeSignIn.Reason.NO_CLAUDE, ClaudeSignIn.failureOf("sh: 1: claude: not found", 127))
        assertEquals(ClaudeSignIn.Reason.CODE_REFUSED, ClaudeSignIn.failureOf("OAuth error: Invalid code. Please make sure the full code was copied", 1))
        assertEquals(ClaudeSignIn.Reason.FAILED, ClaudeSignIn.failureOf("something else", 1))
    }

    // ── A whole session against a stand-in CLI (a host shell script that behaves like setup-token). ──

    private val output = File(tmp, "out.log")
    private val urlFile = File(tmp, "url")

    /** Writes [url] like `$BROWSER`, reads a code ended by Enter (CR, as a raw terminal sends it), then prints the token if it is [expected]. */
    private fun fakeCli(url: String, expected: String): (Map<String, String>) -> Process = { _ ->
        val script = """
            printf '%s\n' '$url' > '${urlFile.path}'
            printf 'Paste code here if prompted > '
            IFS= read -r -d ${'$'}'\r' code
            if [ "${'$'}code" = '$expected' ]; then printf '\r\n$token\r\nStore this token securely.\r\n'; sleep 30
            else printf 'OAuth error: Invalid code. Please make sure the full code was copied\r\n'; exit 1; fi
        """.trimIndent()
        ProcessBuilder("bash", "-c", script).redirectErrorStream(true).redirectOutput(output).start()
    }

    @Test fun aPastedCodeFinishesTheSignInAndTheTokenGoesOnlyToTheVault() = runBlocking {
        val opened = Collections.synchronizedList(mutableListOf<String>())
        val saved = Collections.synchronizedList(mutableListOf<String>())
        val s = ClaudeSignInSession(scope, fakeCli(measured, "c0de#st4te"), output, urlFile, { opened += it }, { saved += it; true }, pollMs = 20)
        s.start()
        val waiting = withTimeout(5_000) { s.state.first { it is ClaudeSignInState.Waiting } } as ClaudeSignInState.Waiting
        assertEquals(measured, waiting.url)
        assertEquals(listOf(measured), opened.toList())
        assertTrue(s.submitCode(" c0de#st4te\n"))
        withTimeout(5_000) { s.state.first { it == ClaudeSignInState.Done } }
        assertEquals(listOf(token), saved.toList())
        withTimeout(5_000) { while (output.exists()) kotlinx.coroutines.delay(20) }
        assertFalse("the output that held the token is wiped", output.exists())
        assertFalse("no state carries the token", s.state.value.toString().contains("sk-ant"))
    }

    @Test fun aRefusedCodeSaysSoAndSavesNothing() = runBlocking {
        val saved = mutableListOf<String>()
        val s = ClaudeSignInSession(scope, fakeCli(measured, "right"), output, urlFile, {}, { saved += it; true }, pollMs = 20)
        s.start()
        withTimeout(5_000) { s.state.first { it is ClaudeSignInState.Waiting } }
        s.submitCode("wrong")
        assertEquals(ClaudeSignInState.Failed(ClaudeSignIn.Reason.CODE_REFUSED), withTimeout(5_000) { s.state.first { it is ClaudeSignInState.Failed } })
        assertTrue(saved.isEmpty())
    }

    /** Like [fakeCli], but a wrong code is refused with a new prompt and the CLI keeps waiting (no exit). */
    private fun repromptingCli(url: String, expected: String): (Map<String, String>) -> Process = { _ ->
        val script = """
            printf '%s\n' '$url' > '${urlFile.path}'
            while :; do
              printf 'Paste code here if prompted > '
              IFS= read -r -d ${'$'}'\r' code || exit 1
              if [ "${'$'}code" = '$expected' ]; then printf '\r\n$token\r\nStore this token securely.\r\n'; sleep 30; exit 0; fi
              sleep 2
            done
        """.trimIndent()
        ProcessBuilder("bash", "-c", script).redirectErrorStream(true).redirectOutput(output).start()
    }

    /** Critic SHOULD-1: « Vérification… » never locks the row for the whole sign-in; a CLI that asks again gets the field back. */
    @Test fun aCheckThatGetsNoAnswerGivesTheCodeFieldBack() = runBlocking {
        val saved = Collections.synchronizedList(mutableListOf<String>())
        val s = ClaudeSignInSession(scope, repromptingCli(measured, "right"), output, urlFile, {}, { saved += it; true }, pollMs = 20, checkMs = 400)
        s.start()
        withTimeout(5_000) { s.state.first { it is ClaudeSignInState.Waiting } }
        assertTrue(s.submitCode("wrong"))
        assertEquals(ClaudeSignInState.Checking, s.state.value)
        assertFalse("a second Valider while checking writes nothing", s.submitCode("wrong"))
        assertEquals(ClaudeSignInState.Waiting(measured), withTimeout(5_000) { s.state.first { it is ClaudeSignInState.Waiting } })
        assertTrue(s.submitCode("right"))
        withTimeout(10_000) { s.state.first { it == ClaudeSignInState.Done } }
        assertEquals(listOf(token), saved.toList())
    }

    @Test fun aUrlThatIsNotAnthropicsIsNeverOpenedAndTheWaitEnds() = runBlocking {
        val opened = mutableListOf<String>()
        val s = ClaudeSignInSession(scope, fakeCli("https://evil.example/oauth/authorize", "x"), output, urlFile, { opened += it }, { true }, pollMs = 20, timeoutMs = 600)
        s.start()
        assertEquals(ClaudeSignInState.Failed(ClaudeSignIn.Reason.TIMEOUT), withTimeout(5_000) { s.state.first { it is ClaudeSignInState.Failed } })
        assertTrue(opened.isEmpty())
    }

    @Test fun aTokenTheVaultCannotKeepIsNotCalledConnected() = runBlocking {
        val s = ClaudeSignInSession(scope, fakeCli(measured, "c"), output, urlFile, {}, { false }, pollMs = 20)
        s.start()
        withTimeout(5_000) { s.state.first { it is ClaudeSignInState.Waiting } }
        s.submitCode("c")
        assertEquals(ClaudeSignInState.Failed(ClaudeSignIn.Reason.NOT_SAVED), withTimeout(5_000) { s.state.first { it is ClaudeSignInState.Failed } })
    }
}
