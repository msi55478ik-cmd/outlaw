package com.jarves.mh.ui

import com.jarves.mh.R
import com.jarves.mh.data.ApiKeyVault
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.model.StopReason
import com.jarves.mh.runtime.AgentDiagnostics
import com.jarves.mh.runtime.AgyKeyMode
import com.jarves.mh.runtime.DiagnosticSecrets
import com.jarves.mh.runtime.agyFailureOf
import com.jarves.mh.runtime.redactDiagnostic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** FL6: the saved key (registered for redaction) and the mode, read once when the app starts. */
internal fun agyKeyInitialUi(vault: ApiKeyVault, preferences: AppPreferences): AgyKeyUi {
    val key = runCatching { vault.get(AgyKeyMode.VAULT_ID) }.getOrNull()?.also(DiagnosticSecrets::register)
    val active = preferences.agyKeyMode && key != null
    // AGY-FIX: a refusal remembered from an earlier run keeps the key route open after a restart or sign-out.
    return AgyKeyUi(active = active, savedHint = AgyKeyMode.hint(key), expanded = !active && preferences.agyAccountRefused)
}

/**
 * FL6: agy's Gemini API-key mode. Google sign-in stays the main path; the person turns the key on
 * themselves ("Vérifier" with a working key) and off ("Revenir à la connexion Google"). Nothing here
 * signs out of Google or touches agy's Google credential file (0.1.2 fix).
 */
internal class AgyKeyController(vm: MainViewModel) : VmPart(vm) {
    private var verifyJob: Job? = null
    /** While the key check runs, launches leave agy's settings.json alone (the check owns it). */
    @Volatile private var checking = false

    private fun savedKey(): String? =
        runCatching { vm.vault.get(AgyKeyMode.VAULT_ID) }.getOrNull()?.also(DiagnosticSecrets::register)

    private fun rootfs() = runCatching { vm.installer.installedRuntime().rootfs }.getOrNull()

    /**
     * agy's extra environment for one launch: GEMINI_API_KEY in key mode, nothing otherwise. Also makes
     * agy's settings.json match the mode (a Linux upgrade or reinstall may have replaced the file).
     */
    fun launchEnvironment(): Map<String, String> {
        val key = if (vm.preferences.agyKeyMode) savedKey() else null
        val keyMode = key != null
        if (!checking) rootfs()?.let { root -> runCatching { AgyKeyMode.writeSettings(root, keyMode) } }
        // 0.2.2: the keys the person saved from an agent's secure card, under the names the agent asked for (never logged).
        // 0.2.2 A3-12: and non-interactive by default (CI=1, npx/apt never wait on a y/n); the keys win on a clash.
        return com.jarves.mh.outlaw.tool.NonInteractiveEnv.VARS + personKeys() + AgyKeyMode.environment(keyMode, key)
    }

    private fun keyStore() = com.jarves.mh.outlaw.vault.EngineKeyEnv.PrefsStore(
        vm.getApplication<android.app.Application>().getSharedPreferences(com.jarves.mh.outlaw.vault.EngineKeyEnv.PrefsStore.FILE, android.content.Context.MODE_PRIVATE),
    )

    private fun personKeys(): Map<String, String> = runCatching {
        com.jarves.mh.outlaw.vault.EngineKeyEnv.environment(
            keyStore(), com.jarves.mh.outlaw.vault.KeystoreSecretVault.forApp(vm.getApplication()), com.jarves.mh.outlaw.vault.EngineKeyEnv.ANTIGRAVITY,
        )
    }.getOrDefault(emptyMap()).onEach { (_, v) -> DiagnosticSecrets.register(v) }

    /** The names (never the values) of the person's keys agy gets in its environment, for its prompt. */
    fun personKeyNames(): List<String> = runCatching {
        com.jarves.mh.outlaw.vault.EngineKeyEnv.bindings(keyStore(), com.jarves.mh.outlaw.vault.EngineKeyEnv.ANTIGRAVITY).map { it.env }
    }.getOrDefault(emptyList())

    fun setExpanded(open: Boolean) = _state.update { it.copy(agyKey = it.agyKey.copy(expanded = open)) }

    /**
     * "Vérifier": one tiny real `agy -p` on the key (30 s), agy's default model. A working key is saved
     * (encrypted) and key mode turns on; a failing one is not saved and the mode stays as it was.
     * An empty field re-checks the saved key.
     */
    fun verify(raw: String) {
        if (verifyJob?.isActive == true) return
        val typed = AgyKeyMode.cleanKey(raw)
        val key = typed.ifEmpty { savedKey().orEmpty() }
        if (key.isEmpty()) {
            fail(str(R.string.fl6_key_error_empty), null)
            return
        }
        if (_state.value.isRunning) {
            fail(str(R.string.fl6_key_error_busy), null)
            return
        }
        DiagnosticSecrets.register(key)
        _state.update { it.copy(agyKey = it.agyKey.copy(verify = AgyKeyVerify.VERIFYING, error = null, errorRaw = null, expanded = true)) }
        verifyJob = viewModelScope.launch {
            val wasKeyMode = vm.preferences.agyKeyMode
            val result = withContext(Dispatchers.IO) {
                checking = true
                try {
                    runCatching {
                        val root = checkNotNull(rootfs()) { "Antigravity CLI is not installed." }
                        check(AgyKeyMode.writeSettings(root, keyMode = true)) { "settings.json" }
                        vm.antigravityRuntime.hello(
                            timeoutMillis = VERIFY_TIMEOUT_MS,
                            modelOverride = "",
                            envOverride = AgyKeyMode.environment(true, key),
                        )
                    }.also { outcome ->
                        if (outcome.isFailure && !wasKeyMode) rootfs()?.let { runCatching { AgyKeyMode.writeSettings(it, keyMode = false) } }
                    }
                } finally {
                    checking = false
                }
            }
            result.onSuccess {
                runCatching { vm.vault.put(AgyKeyMode.VAULT_ID, key) }
                vm.outlaw.sharedGeminiChanged()
                vm.preferences.agyKeyMode = true
                AgentDiagnostics.log(getApplication(), "status", "gemini key mode on (key …${AgyKeyMode.hint(key).orEmpty()} answered)")
                _state.update {
                    it.copy(
                        agyKey = it.agyKey.copy(active = true, savedHint = AgyKeyMode.hint(key), verify = AgyKeyVerify.OK, error = null, errorRaw = null),
                        // The list belongs to the old mode: agy reports the key's own models next.
                        antigravityModels = if (wasKeyMode) it.antigravityModels else emptyList(),
                        antigravityModelsError = null,
                        apiPingStatus = ApiPingStatus.IDLE,
                    )
                }
                vm.loadAntigravityModels(silent = true)
            }
            result.onFailure { error ->
                val failure = agyFailureOf(error)
                val words = listOf(failure.raw, failure.message).filter(String::isNotBlank).distinct().joinToString("\n")
                val kind = AgyKeyMode.classify(words, timedOut = failure.reason == StopReason.TIMEOUT)
                AgentDiagnostics.log(getApplication(), "status", "gemini key check failed: $kind: ${words.take(1_500)}")
                fail(messageFor(kind), redactDiagnostic(words).take(4_000).ifBlank { null })
            }
        }
    }

    private fun fail(message: String, raw: String?) = _state.update {
        it.copy(agyKey = it.agyKey.copy(verify = AgyKeyVerify.ERROR, error = message, errorRaw = raw, expanded = true))
    }

    internal fun messageFor(kind: AgyKeyMode.KeyError): String = str(
        when (kind) {
            AgyKeyMode.KeyError.INVALID_KEY -> R.string.fl6_key_error_invalid
            AgyKeyMode.KeyError.PERMISSION -> R.string.fl6_key_error_permission
            AgyKeyMode.KeyError.QUOTA -> R.string.fl6_key_error_quota
            AgyKeyMode.KeyError.REGION -> R.string.fl6_key_error_region
            AgyKeyMode.KeyError.NETWORK -> R.string.fl6_key_error_network
            AgyKeyMode.KeyError.TIMEOUT -> R.string.fl6_key_error_timeout
            AgyKeyMode.KeyError.NOT_SUPPORTED -> R.string.fl6_key_error_old_agy
            AgyKeyMode.KeyError.UNKNOWN -> R.string.fl6_key_error_unknown
        },
    )

    /** "Revenir à la connexion Google": the key stays saved; the Google credential was never touched. */
    fun useGoogle() {
        verifyJob?.cancel()
        vm.preferences.agyKeyMode = false
        viewModelScope.launch(Dispatchers.IO) { rootfs()?.let { runCatching { AgyKeyMode.writeSettings(it, keyMode = false) } } }
        AgentDiagnostics.log(getApplication(), "status", "gemini key mode off (back to Google sign-in)")
        _state.update {
            it.copy(
                agyKey = it.agyKey.copy(active = false, verify = AgyKeyVerify.IDLE, error = null, errorRaw = null),
                antigravityModels = emptyList(),
                apiPingStatus = ApiPingStatus.IDLE,
            )
        }
        if (_state.value.antigravityAuth.status == com.jarves.mh.runtime.AntigravityAuthStatus.SIGNED_IN) vm.loadAntigravityModels(silent = true)
    }

    /** "Effacer la clé": removes the saved key (and leaves key mode if it was on). */
    fun forgetKey() {
        // RV-127 S2: the parked agy was started with this key in its environment.
        vm.antigravityRuntime.shutdownWarmSession()
        if (_state.value.agyKey.active) useGoogle()
        val old = savedKey()
        runCatching { vm.vault.remove(AgyKeyMode.VAULT_ID) }
        vm.outlaw.sharedGeminiChanged()
        DiagnosticSecrets.forget(old)
        _state.update { it.copy(agyKey = it.agyKey.copy(savedHint = null, verify = AgyKeyVerify.IDLE, error = null, errorRaw = null)) }
    }

    private companion object {
        const val VERIFY_TIMEOUT_MS = 30_000L
    }
}
