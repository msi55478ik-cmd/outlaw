package com.jarves.mh.runtime

import java.io.File
import java.net.URI
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * F8 (beta 4): « Se connecter » for Claude, finished on the phone. The real Claude Code CLI runs `claude setup-token`
 * under PRoot in a pseudo-terminal. Its own sign-in opens a browser through `$BROWSER`; a tiny guest script hands that
 * URL to the app, which opens it with an Android intent. After sign-in the browser comes back to the CLI's callback on
 * localhost (PRoot shares the phone's loopback), or Claude shows a code the person pastes; the app types it into the
 * CLI. The CLI then prints the long-lived token, which the app reads once, hands to the encrypted vault and wipes from
 * the output file. The token is never logged, never put in a state and never shown.
 *
 * Measured with Claude Code 2.1.311 (Linux, 27 Oct 2026): without a terminal the CLI calls `$BROWSER` with
 * `…/oauth/authorize?…redirect_uri=http://localhost:<port>/callback` and listens on 127.0.0.1:<port>; in a terminal it
 * also prints the manual URL (redirect platform.claude.com/oauth/code/callback) and « Paste code here if prompted > ».
 * Docs: https://code.claude.com/docs/en/authentication (« Generate a long-lived token »).
 */
object ClaudeSignIn {
    /** Where the guest script writes the sign-in URL (inside the rootfs). */
    const val URL_FILE_GUEST = "/tmp/outlaw-claude-signin-url"
    const val HELPER_GUEST = "/tmp/outlaw-claude-open-url.sh"

    val command: List<String> = listOf("claude", "setup-token")

    /** The guest `$BROWSER`: writes its URL argument to [URL_FILE_GUEST], nothing else. */
    fun helperScript(): String = "#!/bin/sh\nprintf '%s\\n' \"\$1\" > $URL_FILE_GUEST\n"

    /** No API key or earlier token may shadow the sign-in; no updater or telemetry inside PRoot. */
    fun environment(): Map<String, String> = linkedMapOf(
        "BROWSER" to HELPER_GUEST,
        "DISABLE_AUTOUPDATER" to "1",
        "CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC" to "1",
        "DISABLE_TELEMETRY" to "1",
        "DISABLE_ERROR_REPORTING" to "1",
        "ANTHROPIC_API_KEY" to "",
        "ANTHROPIC_AUTH_TOKEN" to "",
        "CLAUDE_CODE_OAUTH_TOKEN" to "",
    )

    private val SIGN_IN_HOSTS = setOf("claude.com", "claude.ai", "platform.claude.com", "console.anthropic.com")

    /** Only Anthropic's own https authorize page is ever opened from the CLI's words, never another URL. */
    fun isSignInUrl(url: String?): Boolean {
        val u = runCatching { URI(url?.trim().orEmpty()) }.getOrNull() ?: return false
        return u.scheme == "https" && u.host in SIGN_IN_HOSTS && u.rawPath.orEmpty().endsWith("/oauth/authorize") && u.userInfo == null && u.port == -1
    }

    private val ANSI = Regex("\u001B(?:\\[[0-?]*[ -/]*[@-~]|\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\)|[@-Z\\\\-_])")

    fun plain(output: String): String = ANSI.replace(output, "")

    /**
     * The token the CLI printed; null until it is there whole. The terminal is 400 columns wide, so the token (about 110
     * characters) should never wrap: it ends at the first character that cannot be part of it, and is taken only once the
     * line after it is whole. Critic SHOULD-2: if that next line is nothing but token characters (a CLI that wrapped it
     * anyway, framed or not), the token was cut and nothing is taken — a half token is never saved.
     */
    fun extractToken(output: String): String? {
        val text = plain(output)
        val start = text.lastIndexOf(TOKEN_PREFIX).takeIf { it >= 0 } ?: return null
        var end = start
        while (end < text.length && isTokenChar(text[end])) end++
        if (end >= text.length) return null
        val token = text.substring(start, end).takeIf { it.length >= TOKEN_PREFIX.length + 40 } ?: return null
        var i = end
        while (i < text.length && text[i] in FRAME) i++
        if (i >= text.length) return null
        if (text[i] != '\r' && text[i] != '\n') return token
        if (text[i] == '\r') i++
        if (i < text.length && text[i] == '\n') i++
        val lineEnd = text.indexOf('\n', i).takeIf { it >= 0 } ?: return null
        val next = text.substring(i, lineEnd).trimEnd('\r').trim { it in FRAME }
        return token.takeUnless { next.isNotEmpty() && next.all(::isTokenChar) }
    }

    private fun isTokenChar(c: Char) = c.isLetterOrDigit() || c == '-' || c == '_'

    /** What may surround a token on its line: spaces and the box lines a terminal UI draws. */
    private const val FRAME = " \t│┃║|"

    /** A pasted code: whitespace removed; only the characters Claude's codes use (letters, digits, - _ #). */
    fun cleanCode(input: String): String? =
        input.filterNot(Char::isWhitespace).takeIf { it.isNotEmpty() && it.length <= 512 && it.all { c -> c.isLetterOrDigit() || c in "-_#" } }

    enum class Reason { NO_CLAUDE, CODE_REFUSED, TIMEOUT, NOT_SAVED, FAILED }

    /** Why a CLI that ended without a token stopped, from its own words (nothing of them is kept or shown). */
    fun failureOf(output: String, exitCode: Int?): Reason {
        val t = plain(output).lowercase()
        return when {
            exitCode == 127 || "command not found" in t || "not found: claude" in t -> Reason.NO_CLAUDE
            "invalid code" in t || "oauth error" in t -> Reason.CODE_REFUSED
            else -> Reason.FAILED
        }
    }

    const val TOKEN_PREFIX = "sk-ant-oat01-"
    const val TIMEOUT_MS: Long = 10 * 60 * 1000L
    /** Critic SHOULD-1: how long « Vérification… » waits for the CLI before the Code field comes back. */
    const val CHECK_MS: Long = 60 * 1000L
    /** The pseudo-terminal's size: wide enough that the token is printed on one line. */
    const val PTY_COLUMNS = 400
    const val PTY_ROWS = 50
}

/** What the « Se connecter » row shows. No state carries the token. */
sealed interface ClaudeSignInState {
    data object Idle : ClaudeSignInState
    data object Starting : ClaudeSignInState
    /** The browser was asked to open [url]; a code may be pasted. */
    data class Waiting(val url: String) : ClaudeSignInState
    data object Checking : ClaudeSignInState
    data object Done : ClaudeSignInState
    data class Failed(val reason: ClaudeSignIn.Reason) : ClaudeSignInState
}

/**
 * One sign-in: [spawn] starts `claude setup-token` with [ClaudeSignIn.environment] in a pseudo-terminal, its output going
 * to [output] (app-private); [urlFile] is [ClaudeSignIn.URL_FILE_GUEST] seen from the app. [open] asks Android to open the
 * sign-in page; [save] puts the token into the encrypted vault and says whether it is there.
 */
class ClaudeSignInSession(
    private val scope: CoroutineScope,
    private val spawn: (Map<String, String>) -> Process,
    private val output: File,
    private val urlFile: File,
    private val open: (String) -> Unit,
    private val save: suspend (String) -> Boolean,
    private val pollMs: Long = 300,
    private val timeoutMs: Long = ClaudeSignIn.TIMEOUT_MS,
    private val checkMs: Long = ClaudeSignIn.CHECK_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<ClaudeSignInState>(ClaudeSignInState.Idle)
    val state: StateFlow<ClaudeSignInState> = _state.asStateFlow()

    @Volatile private var process: Process? = null
    @Volatile private var checkingSince = 0L
    @Volatile private var lastUrl: String? = null
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        _state.value = ClaudeSignInState.Starting
        job = scope.launch(Dispatchers.IO) {
            var p: Process? = null
            try {
                wipe(output)
                urlFile.delete()
                p = spawn(ClaudeSignIn.environment())
                process = p
                val started = clock()
                var opened = false
                while (isActive) {
                    if (!opened) {
                        val url = runCatching { urlFile.readText().trim() }.getOrNull()
                        if (ClaudeSignIn.isSignInUrl(url)) {
                            opened = true
                            lastUrl = url!!
                            _state.value = ClaudeSignInState.Waiting(url)
                            runCatching { open(url) }
                        }
                    }
                    val alive = p.isAlive
                    val text = runCatching { output.readText() }.getOrDefault("")
                    // A CLI that ended right after printing the token: its last line is whole.
                    val token = ClaudeSignIn.extractToken(if (alive) text else text + "\n")
                    if (token != null) {
                        // Critic NIT-1: a cancel during the vault write stays a cancel, never « not saved ».
                        val kept = try { save(token) } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
                        _state.value = if (kept) ClaudeSignInState.Done else ClaudeSignInState.Failed(ClaudeSignIn.Reason.NOT_SAVED)
                        return@launch
                    }
                    if (!alive) {
                        _state.value = ClaudeSignInState.Failed(ClaudeSignIn.failureOf(text, runCatching { p.exitValue() }.getOrNull()))
                        return@launch
                    }
                    // Critic SHOULD-1: a CLI that asks again (or never answers) gives the Code field back.
                    val url = (_state.value as? ClaudeSignInState.Checking)?.let { lastUrl }
                    if (url != null && clock() - checkingSince >= checkMs) _state.compareAndSet(ClaudeSignInState.Checking, ClaudeSignInState.Waiting(url))
                    if (clock() - started >= timeoutMs) {
                        _state.value = ClaudeSignInState.Failed(ClaudeSignIn.Reason.TIMEOUT)
                        return@launch
                    }
                    delay(pollMs)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ClaudeSignInState.Failed(ClaudeSignIn.Reason.FAILED)
            } finally {
                p?.let { runCatching { it.destroyForcibly() } }
                process = null
                wipe(output)
                urlFile.delete()
            }
        }
    }

    /** The code Claude showed in the browser, typed into the CLI's « Paste code here » prompt. */
    suspend fun submitCode(input: String): Boolean {
        val code = ClaudeSignIn.cleanCode(input) ?: return false
        val p = process?.takeIf { it.isAlive } ?: return false
        val waiting = _state.value as? ClaudeSignInState.Waiting ?: return false
        // Critic NIT-2: one code per prompt, even with two taps on « Valider ».
        checkingSince = clock()
        if (!_state.compareAndSet(waiting, ClaudeSignInState.Checking)) return false
        val written = withContext(Dispatchers.IO) {
            runCatching { p.outputStream.apply { write("$code\r".toByteArray()); flush() } }.isSuccess
        }
        if (!written) _state.compareAndSet(ClaudeSignInState.Checking, waiting)
        return written
    }

    fun cancel() {
        job?.cancel()
        _state.value = ClaudeSignInState.Idle
    }

    private fun wipe(f: File) = wipeFile(f)

    companion object {
        /** The output file held the token: zeroed, then deleted. */
        internal fun wipeFile(f: File) {
            runCatching {
                if (f.exists()) {
                    val n = f.length().toInt().coerceAtMost(1 shl 20)
                    f.writeBytes(ByteArray(n))
                    f.delete()
                }
            }
        }

        /** Critic SHOULD-3: what a session killed with the app (no `finally`) left behind, wiped before anything else. */
        fun wipeLeftovers(output: File, urlFile: File?) {
            wipeFile(output)
            urlFile?.let { runCatching { it.delete() } }
        }
    }
}
