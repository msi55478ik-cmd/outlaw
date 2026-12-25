package com.jarves.mh.harness

/**
 * FL5 (first real-phone result): agy's "account not eligible / verify your account" refusal.
 * Google blocks the signed-in account until it is verified; retrying cannot help, signing out is
 * the person's choice only, and agy prints the verification (or appeal) link next to the words.
 * Pure, unit-tested in AgyAccountErrorsTest. Strings come from agy itself (1.3.x binary):
 * "Eligibility check failed: %w", "Please verify your account in your browser to continue:",
 * "Verification required. Please complete verification in your browser to continue.",
 * the error details' validation_url / appeal_url.
 */
object AgyAccountErrors {
    /** Where "Vérifier mon compte" goes when agy printed no link: the Google account itself (the card says so). */
    const val FALLBACK_URL = "https://accounts.google.com/"

    /** Wording that only an account refusal uses. */
    private val strong = listOf(
        Regex("not\\s+eligible\\s+for\\s+antigravity"),
        Regex("account\\s+(?:is\\s+)?not\\s+eligible"),
        Regex("verify\\s+your\\s+(?:google\\s+)?account"),
        Regex("verify\\s+your\\s+identity"),
        Regex("verification[\\s_]+required"),
        Regex("complete\\s+verification"),
        Regex("terms\\s+of\\s+service\\s+block"),
        Regex("appeal_url|validation_url"),
    )

    /** "Eligibility check failed: %w" also wraps network errors; alone it counts only without them. */
    private val weak = Regex("eligibility\\s+check\\s+failed")
    private val network = listOf(
        "dial tcp", "i/o timeout", "context deadline exceeded", "connection reset", "connection refused",
        "no such host", "tls handshake", "network is unreachable", "temporary failure in name resolution",
        "client.timeout exceeded", "unexpected eof", "broken pipe", "server misbehaving",
    )

    private fun normalize(text: String): String = unescape(text).replace(Regex("\\s+"), " ").lowercase()

    /** Whether [text] is agy's account refusal. Case-insensitive, robust to line breaks. */
    fun isAccountNotEligible(text: String, allowWeak: Boolean = true): Boolean {
        if (text.isBlank()) return false
        val value = normalize(text)
        if (strong.any { it.containsMatchIn(value) }) return true
        return allowWeak && weak.containsMatchIn(value) && network.none(value::contains)
    }

    /** Whether agy's words ask to verify the account (the card's title says "vérifier" only then). */
    fun mentionsVerification(text: String): Boolean {
        val value = normalize(text)
        return Regex("verif(?:y|ication)").containsMatchIn(value)
    }

    /** JSON escapes Go writes into URLs (`\u0026` for &, `\/`). */
    private fun unescape(text: String): String = text
        .replace("\\u0026", "&").replace("\\u003d", "=").replace("\\u003D", "=")
        .replace("\\u003c", "<").replace("\\u003e", ">").replace("\\/", "/")

    private const val URL_CHARS = "A-Za-z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%"
    private val urlStart = Regex("https://[$URL_CHARS]+")
    private val continuation = Regex("^[$URL_CHARS]+")
    private val trailing = ".,;:!?)]'\""

    /**
     * Every https URL in [text], in order, de-duplicated. A URL a terminal wrapped onto the next
     * line is joined back when that line goes on with URL characters that look like a URL's
     * (a slash, a query, a percent escape, a digit…), never with a plain next word.
     */
    fun urls(text: String): List<String> {
        val source = unescape(text).replace("\r\n", "\n")
        val out = LinkedHashSet<String>()
        for (match in urlStart.findAll(source)) {
            var url = match.value
            var end = match.range.last + 1
            while (end < source.length && source[end] == '\n') {
                val next = continuation.find(source.substring(end + 1)) ?: break
                val piece = next.value
                val urlLike = piece.any { it in "/?=&%#_~" } || piece.any(Char::isDigit)
                if (!urlLike || piece.length < 2) break
                url += piece
                end += 1 + piece.length
            }
            url = url.trimEnd { it in trailing }
            if (url.length > "https://".length + 3) out += url
        }
        return out.toList()
    }

    private fun score(url: String): Int {
        val u = url.lowercase()
        val host = allowedHost(url) ?: return Int.MIN_VALUE
        var s = 0
        if (host == "accounts.google.com") s += 8
        if ("verif" in u || "challenge" in u || "appeal" in u || "validation" in u) s += 4
        if ("antigravity" in u) s += 2
        if (host == "google.com" || host.endsWith(".google.com")) s += 2
        if ("support" in u) s += 1
        return s
    }

    /**
     * 0.4.1 N-M1 (critic 5): the only hosts Outlaw opens from agy's words, on "Vérifier mon compte"
     * or as a tappable link: Google's own. Everything else (a lookalike, a userinfo trick such as
     * https://accounts.google.com@evil.example, a percent-escaped or non-ASCII host, http, another
     * port) is refused, so a prompt-injected repo cannot dress a phishing page in Outlaw's trusted card.
     */
    private val allowedExact = setOf("google.com", "antigravity.google", "g.co")

    /** The lower-case host of [url] when Outlaw may open it, else null. */
    fun allowedHost(url: String): String? {
        val text = url.trim()
        if (!text.startsWith("https://", ignoreCase = true)) return null
        if (text.any { it.code <= 0x20 || it.code >= 0x7f || it == '\\' }) return null
        val uri = runCatching { java.net.URI(text) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        val authority = uri.rawAuthority ?: return null
        if ('@' in authority || '%' in authority || uri.rawUserInfo != null) return null
        if (uri.port != -1 && uri.port != 443) return null
        val host = uri.host?.lowercase() ?: return null
        if (host.isEmpty() || host.startsWith('.') || host.endsWith('.') || ".." in host) return null
        if (host.any { !(it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '.') }) return null
        val ok = host in allowedExact || host.endsWith(".google.com")
        return host.takeIf { ok }
    }

    /** Whether Outlaw may open [url] (see [allowedHost]). */
    fun isAllowed(url: String): Boolean = allowedHost(url) != null

    /**
     * agy's stream-json events that carry the model's own words or a tool's output (step_update,
     * text/thinking deltas, the user's echo). A link in them is the assistant's, never agy's:
     * N-M1 takes the verification link only from stderr, agy's error JSON and its cli log.
     */
    private val streamMarkers = listOf("\"step_update\"", "\"text_delta\"", "\"thinking_delta\"", "\"thinkingDelta\"", "\"tool_info\"", "\"event\":\"user\"", "\"event\": \"user\"")

    /** [text] without the lines of agy's assistant stream (see [streamMarkers]). */
    fun withoutAssistantStream(text: String): String =
        text.lineSequence().filterNot { line -> streamMarkers.any { it in line } }.joinToString("\n")

    /**
     * The most relevant allow-listed link across agy's outputs (stderr, error JSON, log tail), else
     * null. Links on lines of the assistant stream and links to other hosts are never taken.
     */
    fun verificationUrl(vararg texts: String): String? {
        val all = texts.map(::withoutAssistantStream).flatMap(::urls).distinct().filter(::isAllowed)
        if (all.isEmpty()) return null
        return all.withIndex().maxWith(compareBy<IndexedValue<String>> { score(it.value) }.thenByDescending { it.index }).value
    }

    /** What "Vérifier mon compte" opens: agy's allow-listed link, else [FALLBACK_URL]. */
    fun verificationTarget(vararg texts: String): String = verificationUrl(*texts) ?: FALLBACK_URL

    /**
     * The block to show (chat stop card, Agent screen) from agy's whole words. [repeated]: the same
     * refusal came back (a second stop, or "J'ai vérifié, réessayer" failed), so the card leads with
     * the Gemini API key (N-M2).
     */
    fun blockOf(raw: String, repeated: Boolean = false): AgyAccountBlock =
        AgyAccountBlock(url = verificationUrl(raw), raw = raw.trim(), repeated = repeated)
}

/**
 * FL5: set when "Vérifier mon compte" sends the person to the browser; the view model takes it when
 * the app comes back to the front and re-runs the model sync (a verified account may list more models).
 */
object AgyVerifyReturn {
    private val opened = java.util.concurrent.atomic.AtomicBoolean(false)
    fun markOpened() = opened.set(true)
    /** True once after a verification link was opened. */
    fun takeReturned(): Boolean = opened.getAndSet(false)
}

/** FL5: Google refuses this account until it is verified; [url] is agy's link (null = use [AgyAccountErrors.FALLBACK_URL]). */
data class AgyAccountBlock(val url: String?, val raw: String, val repeated: Boolean = false) {
    /** Never anything but an allow-listed Google link (N-M1), even for a block built by hand. */
    val target: String get() = url?.takeIf(AgyAccountErrors::isAllowed) ?: AgyAccountErrors.FALLBACK_URL

    /** The host "Vérifier mon compte" opens, shown under the button ("Le lien s'ouvre sur …"). */
    val host: String get() = AgyAccountErrors.allowedHost(target) ?: "accounts.google.com"
}
