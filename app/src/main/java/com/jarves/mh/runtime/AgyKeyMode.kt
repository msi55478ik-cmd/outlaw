package com.jarves.mh.runtime

import org.json.JSONObject
import java.io.File

/**
 * FL6: agy's Gemini API-key mode (agy >= 1.1.13, confirmed in the 1.3.x binary's changelog):
 * `modelProvider: "gemini"` in `/root/.gemini/antigravity-cli/settings.json` plus `GEMINI_API_KEY`
 * in agy's environment. No Google sign-in, so no Antigravity eligibility check; Gemini models only.
 *
 * Pure helpers (unit-tested): the settings.json merge, agy's env, the key's shape, redaction.
 * The key itself lives encrypted in [com.jarves.mh.data.ApiKeyVault] (Android Keystore AES-GCM).
 */
object AgyKeyMode {
    /** Guest path of agy's settings file (agy's own changelog and `agy --help`). */
    const val SETTINGS_GUEST_PATH = "/root/.gemini/antigravity-cli/settings.json"
    const val SETTINGS_KEY = "modelProvider"
    const val PROVIDER_GEMINI = "gemini"
    const val ENV_KEY = "GEMINI_API_KEY"
    /** Vault slot for the key (separate from the Claude/OpenAI provider keys). */
    const val VAULT_ID = "agy-gemini-api-key"
    const val GET_KEY_URL = "https://aistudio.google.com/apikey"

    /** settings.json on the host side of the PRoot root. */
    fun settingsFile(rootfs: File): File = File(rootfs, SETTINGS_GUEST_PATH.removePrefix("/"))

    /**
     * The new settings.json text for [keyMode], or null when nothing has to change. Every other key the
     * person (or agy) wrote is kept. Turning key mode off removes `modelProvider` only when it is ours
     * ("gemini"). A file that is not a JSON object is left alone when turning off, and replaced (the
     * caller keeps a backup) when turning on.
     */
    fun mergedSettings(current: String?, keyMode: Boolean): String? {
        val text = current?.trim().orEmpty()
        val parsed = if (text.isEmpty()) JSONObject() else runCatching { JSONObject(text) }.getOrNull()
        if (parsed == null) return if (keyMode) JSONObject().put(SETTINGS_KEY, PROVIDER_GEMINI).toString(2) + "\n" else null
        val provider = parsed.optString(SETTINGS_KEY, "")
        if (keyMode) {
            if (provider == PROVIDER_GEMINI) return null
            parsed.put(SETTINGS_KEY, PROVIDER_GEMINI)
        } else {
            if (!parsed.has(SETTINGS_KEY) || provider != PROVIDER_GEMINI) return null
            parsed.remove(SETTINGS_KEY)
        }
        return parsed.toString(2) + "\n"
    }

    /** Whether agy's settings currently select the Gemini API (read back after a write, and in tests). */
    fun isKeyModeIn(settings: String?): Boolean = runCatching {
        JSONObject(settings.orEmpty()).optString(SETTINGS_KEY, "") == PROVIDER_GEMINI
    }.getOrDefault(false)

    /**
     * Writes the switch into agy's settings.json atomically (temp file + rename in the same folder).
     * Never touches the Google credential file next to it (0.1.2 sign-in fix: switching modes is not a
     * sign-out). Returns true when the file now says what [keyMode] asks.
     */
    fun writeSettings(rootfs: File, keyMode: Boolean): Boolean = writeSettingsFile(settingsFile(rootfs), keyMode)

    internal fun writeSettingsFile(target: File, keyMode: Boolean): Boolean {
        val current = target.takeIf(File::isFile)?.readText()
        val next = mergedSettings(current, keyMode) ?: return true
        target.parentFile?.mkdirs()
        if (current != null && runCatching { JSONObject(current.trim().ifEmpty { "{}" }) }.isFailure) {
            runCatching { target.copyTo(File(target.parentFile, target.name + ".outlaw-backup"), overwrite = true) }
        }
        val temp = File(target.parentFile, ".${target.name}.outlaw-tmp")
        temp.writeText(next)
        if (!temp.renameTo(target)) {
            target.writeText(next)
            temp.delete()
        }
        return isKeyModeIn(target.readText()) == keyMode
    }

    /** Extra environment for agy's process only. Empty in Google mode, so no stale key can leak in. */
    fun environment(keyMode: Boolean, key: String?): Map<String, String> {
        val clean = key?.let(::cleanKey).orEmpty()
        return if (keyMode && clean.isNotEmpty()) mapOf(ENV_KEY to clean) else emptyMap()
    }

    /** Keys never contain whitespace; pasting from a browser can add spaces, quotes or line breaks. */
    fun cleanKey(raw: String): String = raw.trim().trim('"', '\'').filterNot(Char::isWhitespace)

    /** AI Studio keys today start with "AIza" (39 characters). Other shapes are accepted, only hinted. */
    fun looksLikeGeminiKey(raw: String): Boolean = GEMINI_KEY.matches(cleanKey(raw))

    /** The last 4 characters, for "Clé ····abcd" (never more). */
    fun hint(key: String?): String? = key?.let(::cleanKey)?.takeIf { it.length >= 12 }?.takeLast(4)

    private val GEMINI_KEY = Regex("AIza[0-9A-Za-z_-]{30,}")

    /** Why a key check (or a key-mode turn) failed, typed from agy's words (`AGY_ERROR: {...}`, exit 3). */
    enum class KeyError { INVALID_KEY, PERMISSION, QUOTA, REGION, NETWORK, TIMEOUT, NOT_SUPPORTED, UNKNOWN }

    /**
     * Types agy's output for a key-mode failure. agy 1.3.x prints a structured `AGY_ERROR:` line with the
     * HTTP or gRPC status for GEMINI_API_KEY errors; the Gemini API's own words ("API key not valid",
     * "User location is not supported") are matched too. Reads the text only; the caller redacts.
     */
    fun classify(output: String, timedOut: Boolean = false): KeyError {
        val t = output.lowercase()
        return when {
            "api_key_invalid" in t || "api key not valid" in t || "api key expired" in t ||
                "invalid api key" in t || Regex("\\b(400|401)\\b").containsMatchIn(errorLine(t)) &&
                ("api key" in t || "invalid_argument" in t || "unauthenticated" in t) -> KeyError.INVALID_KEY
            "user location is not supported" in t || "not available in your country" in t ||
                "failed_precondition" in t && "location" in t -> KeyError.REGION
            "resource_exhausted" in t || "quota" in t || "429" in errorLine(t) || "rate limit" in t ||
                "spend cap" in t || "prepaid credits" in t -> KeyError.QUOTA
            "permission_denied" in t || Regex("\\b403\\b").containsMatchIn(errorLine(t)) ||
                "api has not been used" in t || "is disabled" in t -> KeyError.PERMISSION
            "unknown flag" in t || "unknown command" in t || "flag provided but not defined" in t -> KeyError.NOT_SUPPORTED
            timedOut || "deadline exceeded" in t || "timed out" in t -> KeyError.TIMEOUT
            StopReasonsNetwork.any(t::contains) -> KeyError.NETWORK
            else -> KeyError.UNKNOWN
        }
    }

    private fun errorLine(lower: String): String =
        lower.lineSequence().filter { "agy_error" in it || "error" in it || "status" in it }.joinToString("\n")

    private val StopReasonsNetwork = listOf(
        "no such host", "connection refused", "connection reset", "network is unreachable",
        "temporary failure in name resolution", "tls handshake", "unexpected eof",
    )

    /** A real answer came back: agy exited 0 and said something that is not an error line. */
    fun probeSucceeded(exitCode: Int, output: String): Boolean =
        exitCode == 0 && "agy_error" !in output.lowercase() && output.isNotBlank()
}
