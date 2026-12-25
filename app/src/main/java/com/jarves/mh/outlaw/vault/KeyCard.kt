package com.jarves.mh.outlaw.vault

/**
 * 0.2.5 key card (Guest 6 nov. 14:46 « carte sécurisée où on insère les clés api », 15:06; inspi/CARTE_CLE_025.md
 * « À copier », Hark base + Grok states). Pure: the card's save path, the cheap read call that checks a key, and the
 * rule that an agent asks with the card. No value ever leaves [KeyCardFlow.submit] except into the vault's store.
 */
object KeyCheck {
    enum class Verdict { OK, REJECTED, UNREACHABLE, NOT_CHECKED }

    /** One read-only request that proves a key works: where, how the key rides (header name and prefix). */
    data class Probe(val url: String, val header: String, val prefix: String = "", val method: String = "GET")

    private val bearer = { url: String -> Probe(url, "Authorization", "Bearer ") }

    /** Known services' cheapest read call (a model list, the account), else null: the key is saved unchecked. */
    fun probeFor(service: String, host: String?): Probe? {
        val s = service.trim().lowercase().replace(Regex("[^a-z0-9]"), "")
        val h = host?.trim()?.lowercase()
        return when {
            s == "openai" || h == "api.openai.com" -> bearer("https://api.openai.com/v1/models")
            s == "anthropic" || s == "claude" || h == "api.anthropic.com" -> Probe("https://api.anthropic.com/v1/models", "x-api-key")
            s == "github" || h == "api.github.com" -> bearer("https://api.github.com/user")
            s == "nvidia" || s == "nvidianim" || h == "integrate.api.nvidia.com" -> bearer("https://integrate.api.nvidia.com/v1/models")
            s == "groq" || h == "api.groq.com" -> bearer("https://api.groq.com/openai/v1/models")
            s == "mistral" || h == "api.mistral.ai" -> bearer("https://api.mistral.ai/v1/models")
            s == "openrouter" || h == "openrouter.ai" -> bearer("https://openrouter.ai/api/v1/key")
            s == "deepseek" || h == "api.deepseek.com" -> bearer("https://api.deepseek.com/models")
            s == "xai" || s == "grok" || h == "api.x.ai" -> bearer("https://api.x.ai/v1/models")
            s == "huggingface" || s == "hf" || h == "huggingface.co" -> bearer("https://huggingface.co/api/whoami-v2")
            s == "gemini" || s == "google" || s == "googleai" || h == "generativelanguage.googleapis.com" ->
                Probe("https://generativelanguage.googleapis.com/v1beta/models", "x-goog-api-key")
            s == "elevenlabs" || h == "api.elevenlabs.io" -> Probe("https://api.elevenlabs.io/v1/user", "xi-api-key")
            else -> null
        }
    }

    /** An HTTP status in, a verdict out: 2xx (and 429, which only a known key gets) is OK; 401/403 refused; the rest unreachable. */
    fun verdictOf(code: Int?): Verdict = when {
        code == null -> Verdict.UNREACHABLE
        code in 200..299 || code == 429 -> Verdict.OK
        code == 401 || code == 403 -> Verdict.REJECTED
        else -> Verdict.UNREACHABLE
    }

    /**
     * Runs [probe] with the key over plain HTTPS (10 s at most): the key rides one header to the service's own host and
     * nowhere else; the response body is never read. [status] is replaceable in tests.
     */
    fun check(probe: Probe?, key: CharArray, status: (Probe, CharArray) -> Int? = ::httpStatus): Verdict =
        if (probe == null) Verdict.NOT_CHECKED else verdictOf(runCatching { status(probe, key) }.getOrNull())

    private fun httpStatus(probe: Probe, key: CharArray): Int? {
        val c = java.net.URL(probe.url).openConnection() as javax.net.ssl.HttpsURLConnection
        return try {
            c.requestMethod = probe.method
            c.connectTimeout = 5_000
            c.readTimeout = 5_000
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.setRequestProperty(probe.header, probe.prefix + String(key))
            c.responseCode
        } catch (_: java.io.IOException) { null } finally { c.disconnect() }
    }
}

object KeyCardFlow {
    enum class State { EMPTY, TYPING, CHECKING, SAVED, REJECTED, UNREACHABLE, VAULT_FAILED, DECLINED, EXPIRED }

    /** What a press of « Enregistrer » gave: the card's next state, whether the field keeps its text, the run's answer. */
    data class Outcome(val state: State, val keepInput: Boolean, val result: SecretRequestResult?, val last4: String?) {
        override fun toString(): String = "Outcome(state=$state, keepInput=$keepInput, saved=${result != null}, masked=${mask(last4)})"
    }

    /** « ••••1a2b », or « •••• » when the key is under 12 characters or unknown. */
    fun mask(last4: String?): String = "••••" + (last4 ?: "")

    fun lastFour(key: CharArray): String? = if (key.size >= 12) String(key, key.size - 4, 4) else null

    /**
     * The save path: check (unless [force] after an unreachable service), then [store] — which must hand the value to
     * the vault and nothing else. [value] is wiped on every path; on a refused key or a vault failure the CARD keeps its
     * own text so the person can fix it (Grok), never this copy.
     */
    suspend fun submit(
        req: SecretRequest,
        value: CharArray,
        force: Boolean,
        check: suspend (CharArray) -> KeyCheck.Verdict,
        store: (CharArray) -> Boolean,
    ): Outcome {
        try {
            if (value.isEmpty() || value.all { it.isWhitespace() }) return Outcome(State.EMPTY, false, null, null)
            val verdict = runCatching { check(value.copyOf()) }.getOrDefault(KeyCheck.Verdict.UNREACHABLE)
            if (verdict == KeyCheck.Verdict.REJECTED) return Outcome(State.REJECTED, true, null, null)
            if (verdict == KeyCheck.Verdict.UNREACHABLE && !force) return Outcome(State.UNREACHABLE, true, null, null)
            val last4 = lastFour(value)
            val copy = value.copyOf()
            val ok = try { store(copy) } catch (_: Exception) { false } finally { copy.fill('\u0000') }
            if (!ok) return Outcome(State.VAULT_FAILED, true, null, null)
            return Outcome(State.SAVED, false, SecretRequestResult.Stored(req.handle, last4, verified = verdict == KeyCheck.Verdict.OK), last4)
        } finally {
            value.fill('\u0000')
        }
    }
}

/** An agent asks for a key with the card (`request_secret`); a reply sending the person to Settings for a key breaks the rule. */
object KeyAskPolicy {
    private val settings = Regex("(?i)(réglages|paramètres|settings|ajustes|configuración|настройк|设置|設定|الإعدادات|सेटिंग)")
    private val key = Regex("(?i)(clé|cle |api key|key|token|clave|ключ|密钥|مفتاح|कुंजी)")
    fun sendsToSettings(reply: String): Boolean = settings.containsMatchIn(reply) && key.containsMatchIn(reply)
}
