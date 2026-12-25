package com.jarves.mh.runtime

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * App-private, bounded diagnostics log for the Antigravity sign-in and status checks.
 * The person can read and copy it from the Google account card, so it must never contain
 * secrets: OAuth codes, tokens and URL query strings are redacted before writing.
 */
object AgentDiagnostics {
    private const val MAX_BYTES = 96 * 1024
    private const val KEEP_BYTES = 64 * 1024
    private val lock = Any()

    private fun file(context: Context) = File(context.filesDir, "diagnostics/antigravity.log")

    fun log(context: Context, tag: String, message: String) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())
        val line = "$stamp [$tag] ${redactDiagnostic(message).trimEnd()}\n"
        synchronized(lock) {
            runCatching {
                val target = file(context)
                target.parentFile?.mkdirs()
                target.appendText(line)
                if (target.length() > MAX_BYTES) {
                    val text = target.readText()
                    target.writeText(text.takeLast(KEEP_BYTES).substringAfter('\n'))
                }
            }
        }
    }

    fun read(context: Context): String = synchronized(lock) {
        runCatching { file(context).takeIf(File::isFile)?.readText().orEmpty() }.getOrDefault("")
    }

    fun clear(context: Context) = synchronized(lock) { runCatching { file(context).delete() } }
}

private val SECRET_KEY_VALUE = Regex("(?i)(api[_-]?key|token|secret|password|auth_code|authorization_code)([\"']?\\s*[=:]\\s*[\"']?)([^\\s'\",&]+)")
private val URL_QUERY = Regex("(https?://[^\\s?\"']+)\\?[^\\s\"']*")
private val OAUTH_CODE = Regex("\\b4/[0-9A-Za-z_-]{10,}")
private val BEARER = Regex("(?i)(bearer\\s+)[^\\s'\"]+")
/** v2j (critic R3 N5): HTTP Basic credentials and cookies are cut too, to the end of the header. */
private val BASIC_AUTH = Regex("(?i)(authorization[\"']?\\s*[:=]\\s*[\"']?basic\\s+)[^\\s\"']+")
private val COOKIE_HEADER = Regex("(?i)\\b((?:set-)?cookie:\\s*)[^\\n]+")
/** v2j (critic R4 S4): a user and password inside a URL (`https://x-access-token:ghp_…@github.com/…`). */
private val URL_USERINFO = Regex("(?i)(\\b[a-z][a-z0-9+.-]*://)[^/\\s:@]+:[^/\\s@]+@")
private val LONG_SECRETISH = Regex("\\bya29\\.[0-9A-Za-z._-]+|\\b1//[0-9A-Za-z_-]{20,}")

/**
 * FL5: Google's account verification / appeal links (accounts.google.com, support.google.com) stay
 * whole: they are what the person must open, and they carry no credential. OAuth sign-in URLs
 * (the `o/oauth2` paths) and anything else keep their query redacted.
 */
private fun keepsQuery(base: String): Boolean {
    val lower = base.lowercase()
    val host = lower.substringAfter("://").substringBefore('/')
    val google = host == "google.com" || host.endsWith(".google.com")
    return google && "/o/oauth2" !in lower && "oauth" !in lower.substringAfter(host)
}

/** Removes values that could let someone use the account; keeps everything useful for support. */
internal fun redactDiagnostic(text: String): String {
    // FL5: a Google verification link is set aside whole (its single-use code lives in the query),
    // the rest is redacted as before, then the link is put back.
    val kept = mutableListOf<String>()
    val masked = text.replace(URL_USERINFO, "$1…@").replace(URL_QUERY) { m ->
        when {
            keepsQuery(m.groupValues[1]) && !SECRET_IN_QUERY.containsMatchIn(m.value) -> {
                kept += m.value
                "\u0000${kept.size - 1}\u0000"
            }
            else -> "${m.groupValues[1]}?…"
        }
    }
    val redacted = masked
        .replace(OAUTH_CODE, "4/…")
        .replace(LONG_SECRETISH, "…")
        .replace(BEARER, "$1…")
        .replace(BASIC_AUTH, "$1…")
        .replace(COOKIE_HEADER, "$1…")
        .replace(SECRET_KEY_VALUE, "$1$2…")
    return redactKnownSecrets(KEPT_SLOT.replace(redacted) { m -> kept[m.groupValues[1].toInt()] })
}

/** FL6: Gemini API keys (AI Studio "AIza…") are cut wherever they appear, links included. */
private val GEMINI_API_KEY_VALUE = Regex("AIza[0-9A-Za-z_-]{20,}")

/**
 * FL6: secrets the app holds and hands to agy's process only (the Gemini API key). Registered when the
 * key is read or saved, so the exact value is redacted even in a shape the patterns don't know.
 */
object DiagnosticSecrets {
    private val values = java.util.concurrent.CopyOnWriteArraySet<String>()
    fun register(secret: String?) {
        secret?.trim()?.takeIf { it.length >= 8 }?.let(values::add)
    }
    fun forget(secret: String?) { secret?.trim()?.let(values::remove) }
    internal fun all(): Set<String> = values
}

/** Cuts the Gemini key shape and every registered secret (also used for crash text and copied logs). */
internal fun redactKnownSecrets(text: String): String {
    var out = text.replace(GEMINI_API_KEY_VALUE, "AIza…")
    DiagnosticSecrets.all().forEach { secret -> if (secret in out) out = out.replace(secret, "…") }
    return out
}

private val KEPT_SLOT = Regex("\u0000(\\d+)\u0000")
/** Credentials that never ride in a verification link: such a URL is redacted after all. */
private val SECRET_IN_QUERY = Regex("(?i)[?&](access_token|id_token|refresh_token|code|key|api_key|client_secret)=")
