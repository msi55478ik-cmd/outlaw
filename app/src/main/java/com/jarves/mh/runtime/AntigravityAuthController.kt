package com.jarves.mh.runtime

import android.content.Context
import com.jarves.mh.R
import com.jarves.mh.ui.AppStrings
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** Drives only agy's official interactive OAuth flow; it never reads the resulting credentials. */
class AntigravityAuthController(
    private val context: Context,
    initiallySignedIn: Boolean,
    initialAccountEmail: String,
    private val onSignedInChanged: (Boolean, String?) -> Unit,
) {
    private val installer = RuntimeInstaller(context)
    private val mutableState = MutableStateFlow(
        AntigravityAuthState(
            status = if (initiallySignedIn) AntigravityAuthStatus.SIGNED_IN else AntigravityAuthStatus.SIGNED_OUT,
            message = initialAccountEmail.takeIf(String::isNotBlank)?.let { AppStrings.get(context, R.string.rt_agy_connected_as, it) },
            accountEmail = initialAccountEmail.takeIf(String::isNotBlank),
        ),
    )
    val state: StateFlow<AntigravityAuthState> = mutableState.asStateFlow()
    private fun str(@androidx.annotation.StringRes id: Int, vararg args: Any): String = AppStrings.get(context, id, *args)
    private val authOutput = File(context.cacheDir, "antigravity-auth-output.log")
    private val logoutOutput = File(context.cacheDir, "antigravity-logout-output.log")
    @Volatile private var process: Process? = null
    @Volatile private var codeSubmitted = false
    @Volatile private var codeSubmittedAt = 0L
    @Volatile private var loginStartedAt = 0L

    init {
        // Remove output left by an app/process crash before starting a new OAuth flow.
        authOutput.delete()
        logoutOutput.delete()
    }

    private fun officialCredentialFile() = File(
        context.filesDir,
        "runtime/ubuntu/root/.gemini/antigravity-cli/antigravity-oauth-token",
    )

    fun hasOfficialCredential(): Boolean = officialCredentialFile().isFile

    /** Positive evidence of a completed sign-in: agy wrote its credential file after [sinceMillis]. */
    private fun credentialWrittenSince(sinceMillis: Long): Boolean = officialCredentialFile().let {
        it.isFile && it.length() > 0 && it.lastModified() >= sinceMillis - 2_000L
    }

    private fun diag(message: String) = AgentDiagnostics.log(context, "sign-in", message)

    /** agy's own log lines about where/how it stored the login (redacted when written). */
    private fun agyAuthLogExcerpt(): String = runCatching {
        val dir = File(context.filesDir, "runtime/ubuntu/root/.gemini/antigravity-cli/log")
        val latest = dir.listFiles()?.filter { it.isFile && it.name.startsWith("cli-") }?.maxByOrNull(File::lastModified)
            ?: return@runCatching "(no agy log)"
        latest.readText().takeLast(200_000).lineSequence()
            .filter { line ->
                AGY_AUTH_LOG_HINTS.any { line.contains(it, ignoreCase = true) } ||
                    ((line.startsWith("E") || line.startsWith("F")) && !line.contains("not logged into Antigravity"))
            }
            .toList().takeLast(30).joinToString("\n")
            .ifBlank { "(no auth lines in ${latest.name})" }
    }.getOrDefault("(agy log unreadable)")

    /**
     * Called by the app when agy itself proved the account works (for example `agy models`
     * returned the live list). This is the only way, besides the login flow, to become SIGNED_IN.
     */
    fun markSignedInFromEvidence(evidence: String) {
        if (mutableState.value.status == AntigravityAuthStatus.SIGNED_IN) return
        if (process?.isAlive == true) return
        val email = mutableState.value.accountEmail
        diag("signed in (evidence: $evidence)")
        onSignedInChanged(true, email)
        mutableState.value = AntigravityAuthState(
            AntigravityAuthStatus.SIGNED_IN,
            message = email?.let { str(R.string.rt_agy_connected_as, it) } ?: str(R.string.rt_agy_google_connected),
            accountEmail = email,
        )
    }

    /**
     * agy shows its signed-in screen (and Google shows "connexion réussie") before its token is
     * necessarily on disk. On a slow phone under PRoot, closing agy right away (0.1.1 waited 1 s)
     * can lose the token, so the next agy run is signed out. Wait for agy's credential file, quit
     * gracefully, and only then report SIGNED_IN; otherwise say plainly that it was not saved.
     */
    private suspend fun finishSignedIn(running: Process?, email: String?) {
        if (running != null) {
            val waitUntil = System.currentTimeMillis() + CREDENTIAL_SAVE_WAIT_MS
            while (!credentialWrittenSince(loginStartedAt) && running.isAlive && System.currentTimeMillis() < waitUntil) delay(250)
            diag("credential file after sign-in: ${if (credentialWrittenSince(loginStartedAt)) "saved" else "not yet"}; asking agy to quit")
            runCatching {
                running.outputStream.write("/quit\r\n".toByteArray())
                running.outputStream.flush()
            }
            val exitUntil = System.currentTimeMillis() + 10_000L
            while (running.isAlive && System.currentTimeMillis() < exitUntil) delay(100)
            if (running.isAlive) {
                diag("agy did not quit in 10 s; stopping it")
                running.destroy()
            }
        }
        diag("agy log (auth):\n" + agyAuthLogExcerpt())
        if (!hasOfficialCredential()) {
            diag("agy reported success but no credential file exists at ~/.gemini/antigravity-cli/antigravity-oauth-token")
            error(str(R.string.hci_agy_credential_not_saved))
        }
        onSignedInChanged(true, email)
        mutableState.value = AntigravityAuthState(
            AntigravityAuthStatus.SIGNED_IN,
            message = email?.let { str(R.string.rt_agy_connected_as, it) } ?: str(R.string.rt_agy_google_connected),
            accountEmail = email,
        )
    }

    suspend fun beginLogin() = withContext(Dispatchers.IO) {
        if (process?.isAlive == true) return@withContext
        if (!installer.isAgentInstalled(com.jarves.mh.model.AgentKind.ANTIGRAVITY)) {
            mutableState.value = AntigravityAuthState(
                AntigravityAuthStatus.ERROR,
                message = str(R.string.rt_agy_install_first),
            )
            return@withContext
        }
        mutableState.value = AntigravityAuthState(AntigravityAuthStatus.STARTING, message = str(R.string.rt_agy_starting))
        codeSubmitted = false
        codeSubmittedAt = 0L
        loginStartedAt = System.currentTimeMillis()
        val hadCredential = hasOfficialCredential()
        diag("login started (agy ${installer.installedAgentVersions()[com.jarves.mh.model.AgentKind.ANTIGRAVITY] ?: "?"}, credential file present: $hadCredential)")
        // FL5: each screen is logged once per sign-in. `clean` holds the whole screen, so the URL
        // and the login menu were both "seen" on every chunk and alternated ~10 times a second.
        val loggedStages = mutableSetOf<String>()
        fun stage(name: String) {
            if (loggedStages.add(name)) {
                diag("screen: $name")
            }
        }
        authOutput.delete()
        val runtime = installer.installedRuntime()
        // AGY-FIX: which resolvers agy will use (the phone log showed UDP to 8.8.8.8 refused; only agy's
        // telemetry failed, but the next journal should say which servers were listed).
        diag("guest resolvers: " + guestResolvers(runtime.rootfs))
        // AGY2: "localhost" must come from the guest's own files (agy listens on localhost:<port> at start).
        // FA-1 (FEATURE_AUDIT #41): a failed repair is written to the sign-in journal instead of vanishing (class name only).
        val hostsRepaired = runCatching { GuestHosts.ensure(runtime.rootfs) }
            .onFailure { diag("guest localhost repair failed: " + it.javaClass.simpleName) }
            .getOrDefault(emptyList())
        diag("guest localhost: " + when {
            hostsRepaired.isNotEmpty() -> "repaired " + hostsRepaired.joinToString(", ")
            GuestHosts.resolvesLocalhostLocally(runtime.rootfs) -> "local (/etc/hosts)"
            else -> "NOT local"
        })
        val workspace = java.io.File(context.filesDir, "workspaces/antigravity-auth").apply { mkdirs() }
        val running = installer.process(
            runtime.proot,
            runtime.rootfs,
            workspace,
            // SSH selects agy's official manual browser URL + one-time code flow.
            // NativeSpawn supplies a real PTY; PocketDev remains only the terminal.
            mapOf(
                "SSH_CONNECTION" to "127.0.0.1 1 127.0.0.1 1",
                "TERM" to "xterm-256color",
                "NO_COLOR" to "1",
                // v2j: a network change never ends a sign-in in progress (AgyProcessReaper skips this marker).
                AgyProcessReaper.MARKER_KEY to AgyProcessReaper.AUTH_MARKER_VALUE,
            ),
            listOf(RuntimeInstaller.AGY_GUEST_PATH),
            guestWorkspacePath = "/workspace/antigravity-auth",
            emulateHardLinks = false,
            outputFile = authOutput,
            pseudoTerminal = true,
            ptyRows = 40,
            ptyColumns = 120,
        )
        process = running
        val native = running as? NativeSpawnProcess ?: error("Unsupported Antigravity authentication process")
        var offset = 0L
        val output = StringBuilder()
        val utf8 = Utf8ChunkDecoder()
        var handshakeReplies = 0
        var lastHandshakeReplyLength = 0
        var loginMenuAdvanced = false
        var colorScreenCompleted = false
        var renderingScreenCompleted = false
        var privacyScreenCompleted = false
        var workspaceTrustCompleted = false
        var lastOutputAt = System.currentTimeMillis()
        var credentialSeenAt = 0L
        try {
            while (running.isAlive || native.outputFile.length() > offset) {
                val available = native.outputFile.length() - offset
                if (available <= 0) {
                    val now = System.currentTimeMillis()
                    if (codeSubmitted && credentialSeenAt == 0L && credentialWrittenSince(loginStartedAt)) {
                        credentialSeenAt = now
                        diag("credential file written after the code")
                    }
                    // agy saved its credential and the screen went quiet: that file is the proof, even
                    // if this agy version's home screen text is not one we recognise. Give the setup
                    // screens (colour, privacy, trust) time to be answered first.
                    if (credentialSeenAt > 0 && now - credentialSeenAt > 20_000L && now - lastOutputAt > 8_000L) {
                        diag("signed in (credential saved, screen quiet)")
                        finishSignedIn(running, extractSignedInEmail(sanitizeTerminalOutput(output.toString())))
                        break
                    }
                    if (codeSubmitted && codeSubmittedAt > 0 &&
                        System.currentTimeMillis() - codeSubmittedAt > LOGIN_CONFIRM_TIMEOUT_MS
                    ) {
                        diag("no output and no credential 3 min after the code")
                        error(str(R.string.hci_agy_login_no_confirmation))
                    }
                    delay(80)
                    continue
                }
                val bytes = ByteArray(minOf(available, 16L * 1024).toInt())
                val count = RandomAccessFile(native.outputFile, "r").use { file ->
                    file.seek(offset)
                    file.read(bytes)
                }
                if (count <= 0) continue
                offset += count
                output.append(utf8.decode(bytes, count))
                val clean = sanitizeTerminalOutput(output.toString()).takeLast(40_000)
                // Antigravity's renderer asks a real terminal for DEC mode and
                // Kitty keyboard-protocol status before it paints its UI, and it
                // may ask again on every new screen. NativeSpawn is pipe-backed,
                // so answer the standard queries ourselves; `script` forwards
                // this to agy's PTY unchanged.
                if (handshakeReplies < 5 &&
                    output.length - lastHandshakeReplyLength > 200 &&
                    output.substring(lastHandshakeReplyLength).contains("\u001B[?u")
                ) {
                    running.outputStream.write(TERMINAL_HANDSHAKE_REPLY.toByteArray())
                    running.outputStream.flush()
                    handshakeReplies++
                    lastHandshakeReplyLength = output.length
                }
                if (handshakeReplies > 0 &&
                    !loginMenuAdvanced &&
                    clean.contains("Select login method", true) &&
                    clean.contains("> 1. Google OAuth", true) &&
                    extractGoogleOAuthUrl(clean) == null
                ) {
                    // agy's TUI (Ink) runs the PTY in raw mode. In raw mode
                    // the kernel does not translate CR to LF, so we must send
                    // the byte Ink treats as the Enter key (0x0A) explicitly.
                    // A lone CR is mapped to the arrow-right key and only
                    // re-paints the menu, while a real terminal transmits
                    // CR LF on Enter, which Ink accepts even with raw input.
                    running.outputStream.write("\r\n".toByteArray())
                    running.outputStream.flush()
                    loginMenuAdvanced = true
                    stage("google oauth chosen")
                    if (mutableState.value.status == AntigravityAuthStatus.STARTING) {
                        mutableState.value = mutableState.value.copy(
                            message = str(R.string.rt_agy_oauth_selected),
                        )
                    }
                }
                val url = extractGoogleOAuthUrl(clean)
                if (url != null && mutableState.value.authorizationUrl == null) {
                    mutableState.value = AntigravityAuthState(
                        AntigravityAuthStatus.AWAITING_CODE,
                        authorizationUrl = url,
                        message = str(R.string.rt_agy_finish_sign_in),
                    )
                }
                if (url != null) stage("google url shown")
                if (clean.contains("Select login method", true)) stage("login method menu")
                lastOutputAt = System.currentTimeMillis()
                val credentialEvidence = codeSubmitted && credentialWrittenSince(loginStartedAt)
                if (credentialEvidence && credentialSeenAt == 0L) {
                    credentialSeenAt = lastOutputAt
                    diag("credential file written after the code")
                }
                if (isSignedInScreen(clean)) {
                    diag(if (credentialEvidence) "signed-in screen after the credential was saved" else "signed-in screen detected")
                    finishSignedIn(running, extractSignedInEmail(clean))
                    break
                }
                if (!colorScreenCompleted && clean.contains("Choose your color scheme", true)) {
                    // Keep the official terminal color scheme selected by default.
                    running.outputStream.write("\r\n".toByteArray())
                    running.outputStream.flush()
                    colorScreenCompleted = true
                    stage("colour scheme")
                }
                if (!renderingScreenCompleted &&
                    clean.contains("no flickering (altscreen)", true) &&
                    clean.contains("Native Terminal experience (inline)", true)
                ) {
                    // Select inline rendering, which is the appropriate mode for
                    // PocketDev's captured PTY output.
                    running.outputStream.write("\u001B[B\r\n".toByteArray())
                    running.outputStream.flush()
                    renderingScreenCompleted = true
                    stage("rendering mode")
                }
                if (!privacyScreenCompleted &&
                    clean.contains("Terms of Service & Data Use", true) &&
                    clean.contains("help improve Antigravity CLI", true)
                ) {
                    // Optional interaction-data collection is selected by default.
                    // PocketDev uses the privacy-preserving choice: Space clears
                    // the checkbox, then two Tabs focus Done and Enter confirms.
                    val optOutAndFinish = if (clean.contains("[x] Yes", true)) {
                        " \t\t\r\n"
                    } else {
                        "\t\t\r\n"
                    }
                    running.outputStream.write(optOutAndFinish.toByteArray())
                    running.outputStream.flush()
                    privacyScreenCompleted = true
                    stage("privacy choice")
                    mutableState.value = mutableState.value.copy(
                        message = str(R.string.rt_agy_finishing_setup),
                    )
                }
                if (!workspaceTrustCompleted &&
                    clean.contains("Do you trust the contents of this project", true) &&
                    clean.contains("Yes, I trust this folder", true)
                ) {
                    // The authentication workspace is created and owned privately
                    // by PocketDev and contains no user project files.
                    running.outputStream.write("\r\n".toByteArray())
                    running.outputStream.flush()
                    workspaceTrustCompleted = true
                    stage("workspace trust")
                }
                val tail = clean.takeLast(1_500)
                if (codeSubmitted && AGY_LOGIN_ERRORS.any { tail.contains(it, true) }) {
                    diag("agy rejected the code: " + tail.lineSequence().map(String::trim)
                        .firstOrNull { line -> AGY_LOGIN_ERRORS.any { line.contains(it, true) } }.orEmpty())
                    error(str(R.string.hci_agy_code_rejected))
                }
                if (codeSubmitted && codeSubmittedAt > 0 &&
                    System.currentTimeMillis() - codeSubmittedAt > LOGIN_CONFIRM_TIMEOUT_MS
                ) {
                    diag("no confirmation 3 min after the code; screen tail:\n" + tail.takeLast(600))
                    error(str(R.string.hci_agy_login_no_confirmation))
                }
            }
            if (mutableState.value.status != AntigravityAuthStatus.SIGNED_IN) {
                val exit = running.waitFor()
                when {
                    codeSubmitted && credentialWrittenSince(loginStartedAt) -> {
                        diag("agy exited ($exit) after saving the credential: signed in")
                        finishSignedIn(null, extractSignedInEmail(sanitizeTerminalOutput(output.toString())))
                    }
                    else -> {
                        val screenTail = sanitizeTerminalOutput(output.toString()).takeLast(600)
                        diag("agy exited with code $exit before sign-in finished; screen tail:\n" + screenTail)
                        // AGY2: the card shows agy's own reason (e.g. « Failed to start: listen tcp: … »), not only the code.
                        error(agyClosedEarlyMessage(str(R.string.rt_agy_closed_early, exit), screenTail))
                    }
                }
            }
        } catch (error: Throwable) {
            if (mutableState.value.status != AntigravityAuthStatus.SIGNED_IN) {
                diag("sign-in failed: ${error.message}\nagy log (auth):\n" + agyAuthLogExcerpt())
                mutableState.value = AntigravityAuthState(
                    AntigravityAuthStatus.ERROR,
                    message = error.message?.let(::cardMessage) ?: str(R.string.rt_agy_sign_in_failed),
                )
            }
        } finally {
            if (running.isAlive) running.destroy()
            runCatching { running.outputStream.close() }
            native.outputFile.delete() // OAuth terminal output is intentionally ephemeral.
            process = null
            codeSubmitted = false
        }
    }

    fun submitCode(code: String) {
        val value = code.trim()
        require(value.isNotBlank()) { str(R.string.rt_agy_paste_code) }
        val running = process ?: error(str(R.string.rt_agy_start_again))
        check(running.isAlive) { str(R.string.rt_agy_session_expired) }
        // agy's interactive editor runs the PTY in raw mode and treats CR+LF as
        // the Enter key. LF alone inserts/repaints a line without submitting it.
        running.outputStream.write((value + "\r\n").toByteArray())
        running.outputStream.flush()
        codeSubmitted = true
        codeSubmittedAt = System.currentTimeMillis()
        diag("code submitted (${value.length} characters)")
        mutableState.value = mutableState.value.copy(
            status = AntigravityAuthStatus.COMPLETING,
            message = str(R.string.rt_agy_completing),
        )
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        process?.destroy()
        val previousEmail = mutableState.value.accountEmail
        mutableState.value = AntigravityAuthState(
            status = AntigravityAuthStatus.STARTING,
            message = str(R.string.rt_agy_signing_out),
            accountEmail = previousEmail,
        )
        try {
            // Under Android PRoot agy deliberately uses this file instead of a
            // Linux Secret Service keyring. Deleting this exact app-private file
            // is the deterministic equivalent of agy's /logout; its contents are
            // never read, copied, or logged by PocketDev.
            val credential = officialCredentialFile()
            if (credential.exists()) {
                check(credential.delete()) {
                    str(R.string.rt_agy_remove_credential_failed)
                }
            }
            check(!hasOfficialCredential()) { str(R.string.rt_agy_logout_incomplete) }
            onSignedInChanged(false, null)
            mutableState.value = AntigravityAuthState(AntigravityAuthStatus.SIGNED_OUT, message = str(R.string.rt_agy_signed_out))
        } catch (error: Throwable) {
            mutableState.value = AntigravityAuthState(
                status = AntigravityAuthStatus.SIGNED_IN,
                message = error.message?.take(240) ?: str(R.string.rt_agy_logout_failed),
                accountEmail = previousEmail,
            )
            throw error
        } finally {
            process = null
            logoutOutput.delete()
        }
    }

    fun cancel() {
        process?.destroy()
        mutableState.value = AntigravityAuthState(AntigravityAuthStatus.SIGNED_OUT)
    }

    fun invalidateSession(message: String) {
        onSignedInChanged(false, null)
        mutableState.value = AntigravityAuthState(AntigravityAuthStatus.ERROR, message = message)
    }
}

/** AGY-FIX: the nameservers in the guest's /etc/resolv.conf, for the sign-in journal (addresses only). */
internal fun guestResolvers(rootfs: File): String = runCatching {
    File(rootfs, "etc/resolv.conf").readLines()
        .map(String::trim).filter { it.startsWith("nameserver") }
        .joinToString(", ") { it.removePrefix("nameserver").trim() }
        .ifBlank { "(none)" }
}.getOrDefault("(unreadable)")

/**
 * AGY2: the last line of agy's own screen that says why it stopped (« Failed to start: listen tcp: lookup
 * localhost on 8.8.8.8:53: no such host »), for the error card. A line carrying a URL is never cut.
 */
internal fun agyClosedEarlyDetail(screen: String): String? {
    val line = screen.lines()
        .map { it.trim().trim('│', '┃', '║', '|').trim() }
        .filter { it.isNotEmpty() }
        .let { lines -> AGY_FATAL_HINTS.firstNotNullOfOrNull { hint -> lines.lastOrNull { it.contains(hint, ignoreCase = true) } } }
        ?: return null
    return if ("https://" in line || line.length <= AGY_DETAIL_MAX) line else line.take(AGY_DETAIL_MAX - 1) + "…"
}

internal fun agyClosedEarlyMessage(base: String, screen: String): String =
    agyClosedEarlyDetail(screen)?.let { "$base\n$it" } ?: base

/**
 * The card's text: bounded. A verification URL is never cut (old redactDiagnostic lesson); RV-AGY2 S4: the text around
 * it is still capped (the head, the words just before the URL, a short tail), so a URL never makes the card unbounded.
 */
internal fun cardMessage(message: String): String {
    val url = Regex("https://\\S+").find(message) ?: return message.take(CARD_MESSAGE_MAX)
    var before = message.substring(0, url.range.first)
    var after = message.substring(url.range.last + 1)
    if (before.length + after.length <= CARD_MESSAGE_MAX) return message
    if (after.length > CARD_AFTER_URL_MAX) after = after.take(CARD_AFTER_URL_MAX - 1) + "…"
    val room = CARD_MESSAGE_MAX - after.length
    if (before.length > room) {
        val tail = minOf(CARD_BEFORE_URL_TAIL, room / 2)
        before = before.take(room - tail - 1) + "…" + before.takeLast(tail)
    }
    return before + url.value + after
}

// RV-AGY2 S3: strongest first; the generic « error » only when nothing more specific was printed (a later telemetry
// « error sending… » line must not hide the real reason).
private val AGY_FATAL_HINTS = listOf("failed to start", "panic:", "fatal", "no such host", "permission denied", "error")
private const val AGY_DETAIL_MAX = 220
private const val CARD_MESSAGE_MAX = 420
private const val CARD_AFTER_URL_MAX = 100
private const val CARD_BEFORE_URL_TAIL = 160

internal fun extractGoogleOAuthUrl(output: String): String? {
    val compact = output.replace(Regex("[\\r\\n\\t ]+"), "")
    // agy's Ink renderer wraps the URL across terminal rows. Removing that
    // whitespace reconstructs it, but the next rendered labels may then become
    // adjacent to the URL. The PKCE `state` value is the final parameter emitted
    // by agy, so terminate at its base64url-safe value instead of consuming TUI
    // copy such as "Copy and paste the URL".
    GOOGLE_OAUTH_URL.find(compact)?.value
        ?.takeIf { "client_id=" in it && "code_challenge=" in it }
        ?.let { return it }
    // Fallback for post-menu screens that print the browser URL in a different
    // shape (wrapped lines, shortened query display). Only apply once the login
    // menu has left the screen so help text cannot produce a false positive.
    if (!output.contains("Select login method", true) &&
        (output.contains("browser", true) || output.contains("visit", true) ||
            output.contains("open", true) || output.contains("code", true) ||
            output.contains("paste", true))
    ) {
        val candidates = Regex("https://[^\\s\"']{20,}")
            .findAll(compact)
            .map { it.value.trimEnd { char -> char !in URL_CHARACTERS } }
            .filter { it.length >= 30 && "." in it }
            .toList()
        return candidates.firstOrNull { "google" in it } ?: candidates.firstOrNull()
    }
    return null
}

private fun isSignedInScreen(output: String): Boolean =
    output.contains("for shortcuts", true) ||
        (output.contains("Antigravity CLI", true) && output.contains("Google AI", true))

private fun extractSignedInEmail(output: String): String? =
    Regex("[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}", RegexOption.IGNORE_CASE)
        .findAll(output)
        .map { it.value }
        .firstOrNull { !it.endsWith(".apps.googleusercontent.com", ignoreCase = true) }

private val URL_CHARACTERS = ("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789" +
    "-._~:/?#[]@!$&'()*+,;=%").toSet()

private val GOOGLE_OAUTH_URL = Regex(
    "https://accounts\\.google\\.com/[^\\s\\\"'<>]*?[?&]state=[A-Za-z0-9._~-]+",
)

/** agy 1.3.x prints e.g. `Got an error: token exchange failed: oauth2: "invalid_grant"` for a bad code. */
private val AGY_LOGIN_ERRORS = listOf(
    "authentication failed",
    "failed to exchange",
    "token exchange failed",
    "invalid_grant",
    "Got an error",
)

private const val LOGIN_CONFIRM_TIMEOUT_MS = 180_000L
private const val CREDENTIAL_SAVE_WAIT_MS = 30_000L

private val AGY_AUTH_LOG_HINTS = listOf("token", "keyring", "credential", "auth_store", "storage", "logged in", "Auth succeeded")

private const val TERMINAL_HANDSHAKE_REPLY = "\u001B[?2026;1\$y\u001B[?2027;1\$y\u001B[?1u\n"

private val AUTH_ANSI = Regex("\\u001B(?:\\][^\\u0007]*(?:\\u0007|\\u001B\\\\)|\\[[0-?]*[ -/]*[@-~]|[()][A-Z0-9])")
private fun sanitizeTerminalOutput(text: String): String = text
    .replace(AUTH_ANSI, "")
    .filter { it == '\n' || it == '\r' || it == '\t' || it.code >= 0x20 }
