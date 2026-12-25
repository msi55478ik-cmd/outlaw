package com.jarves.mh.ui

import com.jarves.mh.model.AgentKind
import com.jarves.mh.runtime.DiagnosticSecrets
import com.jarves.mh.runtime.NativeSpawnProcess
import com.jarves.mh.runtime.acp.AcpEngineProfile
import com.jarves.mh.runtime.acp.AcpEngines
import com.jarves.mh.runtime.acp.AcpLoginOutput
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the ACP sign-in card shows for the engine whose login runs (or ran last). */
data class AcpAuthUiState(
    val agent: AgentKind? = null,
    val running: Boolean = false,
    val url: String? = null,
    val code: String? = null,
    val signedIn: Boolean = false,
    val failed: Boolean = false,
    /** F2 (audit C #42): the provider's answer to a key Hermes Agent / OpenClaw was given (null = none asked). */
    val keyCheck: OpenRouterKeyCheck.Result? = null,
)

/**
 * F2 (audit C #42, P1): Hermes Agent and OpenClaw run on an OpenRouter key, and any pasted text became « Connecté ».
 * The key is now asked of OpenRouter first (GET /api/v1/key, the key's own info): only a key it accepts is saved.
 */
object OpenRouterKeyCheck {
    enum class Result { OK, REFUSED, UNREACHABLE }

    const val URL = "https://openrouter.ai/api/v1/key"

    /** HTTP status of the key-info request (-1 when no answer). Tests replace it. */
    @Volatile var status: (key: String) -> Int = { key ->
        val c = java.net.URL(URL).openConnection() as java.net.HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 10_000; c.instanceFollowRedirects = false
            c.setRequestProperty("Authorization", "Bearer $key")
            c.responseCode
        } finally { c.disconnect() }
    }

    fun check(key: String): Result = when (runCatching { status(key) }.getOrDefault(-1)) {
        in 200..299 -> Result.OK
        401, 403 -> Result.REFUSED
        else -> Result.UNREACHABLE
    }

    /** The engines whose key is an OpenRouter key (checked before it is saved). */
    fun applies(kind: AgentKind): Boolean = kind == AgentKind.HERMES_AGENT || kind == AgentKind.OPENCLAW
}

data class AcpAuthActions(
    val state: AcpAuthUiState = AcpAuthUiState(),
    val hasToken: (AgentKind) -> Boolean = { false },
    val onStartLogin: (AgentKind) -> Unit = {},
    val onSaveToken: (AgentKind, String) -> Unit = { _, _ -> },
    val onForgetToken: (AgentKind) -> Unit = {},
    /** v22-gem: Gemini CLI's picked model id (AcpEngineGemini.MODELS) and its setter. */
    val geminiModel: String = com.jarves.mh.runtime.acp.AcpEngineGemini.AUTO_MODEL,
    val onGeminiModel: (String) -> Unit = {},
)

/**
 * 0.6 Cursor / Copilot sign-in: the CLI's own login (`agent login` with NO_OPEN_BROWSER=1, `copilot login` device
 * flow) runs in the guest and its URL (and device code) is shown; or the person saves a token, passed to the CLI as
 * CURSOR_API_KEY / COPILOT_GITHUB_TOKEN. Not yet run against a real account (lane L6: no accounts).
 */
internal class AcpAuthController(vm: MainViewModel) : VmPart(vm) {
    private val _ui = MutableStateFlow(AcpAuthUiState())
    val ui: StateFlow<AcpAuthUiState> = _ui.asStateFlow()
    private var job: Job? = null
    /** F2 fix round (critic S2): the OpenRouter key checks, one per engine, apart from the sign-in [job]. */
    private val keyJobs = java.util.concurrent.ConcurrentHashMap<AgentKind, Job>()
    /** r5: held for a key check's vault write and for the cancel of that check (never across network or shutdown). */
    private val saveLock = Any()

    fun token(profile: AcpEngineProfile): String? =
        runCatching { vm.vault.get(vaultId(profile)) }.getOrNull()?.takeIf { it.isNotBlank() }?.also(DiagnosticSecrets::register)

    fun hasToken(kind: AgentKind): Boolean = AcpEngines.of(kind)?.let { token(it) != null } == true

    fun saveToken(kind: AgentKind, token: String) {
        val profile = AcpEngines.of(kind) ?: return
        val clean = token.trim().ifEmpty { return }
        DiagnosticSecrets.register(clean)
        if (OpenRouterKeyCheck.applies(kind)) {
            // F2 (audit C #42): only a key OpenRouter accepts is saved (and only then « Connecté »).
            // Fix round (critic S2): its own job per engine (a sign-in's job is never cancelled by it nor overwritten);
            // a cancel (Oublier, a new key) stops it before the save; its result lands only on its own engine's state.
            synchronized(saveLock) { keyJobs.remove(kind)?.cancel() }
            _ui.value = AcpAuthUiState(agent = kind, running = true)
            keyJobs[kind] = viewModelScope.launch(Dispatchers.IO) {
                val r = kotlinx.coroutines.runInterruptible { OpenRouterKeyCheck.check(clean) }
                ensureActive()
                // r5: a vault that cannot store (Keystore failure) reads failed; it never crashes the app from here.
                // The save and « Oublier »'s cancel share [saveLock]: a cancel that lands after the check answered still
                // wins (re-checked under the lock), and a save already under way ends before Oublier removes the key.
                val saved = r == OpenRouterKeyCheck.Result.OK && run {
                    com.jarves.mh.runtime.WarmCliSessions.shutdownAllCli()
                    synchronized(saveLock) {
                        ensureActive()
                        try { vm.vault.put(vaultId(profile), clean); true } catch (_: Exception) { false }
                    }
                }
                val next = when {
                    saved -> AcpAuthUiState(agent = kind, keyCheck = r)
                    r == OpenRouterKeyCheck.Result.OK -> AcpAuthUiState(agent = kind, failed = true)
                    else -> AcpAuthUiState(agent = kind, failed = true, keyCheck = r)
                }
                _ui.update { cur -> if (cur.agent == kind) next else cur }
            }
            return
        }
        // v2k: a warm agent started with the previous token never answers with it again.
        com.jarves.mh.runtime.WarmCliSessions.shutdownAllCli()
        vm.vault.put(vaultId(profile), clean)
        // F2 (audit B #11-12, #29): a pasted Cursor / Copilot token is saved, not signed in (nothing tried it yet).
        _ui.value = AcpAuthUiState(agent = kind)
    }

    fun forgetToken(kind: AgentKind) {
        val profile = AcpEngines.of(kind) ?: return
        // Fix round (critic S2): a key check still running never saves the key back after « Oublier ».
        synchronized(saveLock) { keyJobs.remove(kind)?.cancel() }
        // v2k: a warm agent never outlives the token it was started with.
        com.jarves.mh.runtime.WarmCliSessions.shutdownAllCli()
        vm.vault.remove(vaultId(profile))
        _ui.value = AcpAuthUiState(agent = kind)
    }

    fun startLogin(kind: AgentKind) {
        val profile = AcpEngines.of(kind) ?: return
        // v2k: a sign-in replaces the account a warm agent was started with.
        com.jarves.mh.runtime.WarmCliSessions.shutdownAllCli()
        job?.cancel()
        _ui.value = AcpAuthUiState(agent = kind, running = true)
        job = viewModelScope.launch(Dispatchers.IO) {
            val ok = try { runLogin(profile) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false }
            // Fix round (critic S2): only onto this engine's own state.
            _ui.update { cur -> if (cur.agent == kind) cur.copy(running = false, signedIn = ok, failed = !ok) else cur }
        }
    }

    private suspend fun runLogin(profile: AcpEngineProfile): Boolean {
        val installed = vm.installer.installedRuntime()
        val process = vm.installer.process(
            installed.proot,
            installed.rootfs,
            File(installed.rootfs, "root"),
            profile.environment,
            listOf("/usr/bin/env", "bash", "-lc", profile.loginCommand),
        )
        val output = (process as? NativeSpawnProcess)?.outputFile
        val deadline = System.currentTimeMillis() + LOGIN_TIMEOUT_MS
        var offset = 0L
        val seen = StringBuilder()
        try {
            while (process.isAlive && System.currentTimeMillis() < deadline) {
                if (output != null && output.length() > offset) {
                    RandomAccessFile(output, "r").use { f ->
                        f.seek(offset)
                        val bytes = ByteArray((f.length() - offset).coerceAtMost(64 * 1024).toInt())
                        f.readFully(bytes)
                        offset += bytes.size
                        seen.append(bytes.toString(Charsets.UTF_8))
                    }
                    if (seen.length > 64 * 1024) seen.delete(0, seen.length - 64 * 1024)
                    val prompt = AcpLoginOutput.parse(seen.toString())
                    if (prompt.url != _ui.value.url || prompt.code != _ui.value.code) {
                        _ui.value = _ui.value.copy(url = prompt.url, code = prompt.code)
                    }
                }
                delay(200)
            }
            return !process.isAlive && process.exitValue() == 0
        } finally {
            if (process.isAlive) process.destroy()
            output?.delete()
        }
    }

    private fun vaultId(profile: AcpEngineProfile) = "ACP_" + profile.engineId.uppercase()

    companion object {
        private const val LOGIN_TIMEOUT_MS = 10 * 60_000L
    }
}
