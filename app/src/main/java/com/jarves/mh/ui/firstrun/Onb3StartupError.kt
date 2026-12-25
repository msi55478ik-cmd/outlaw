package com.jarves.mh.ui.firstrun

/*
 * Onboarding V3, round 2 (critic CRITIC_ONB_R1 M2): the Ubuntu install's error reached Guest as the runtime's raw
 * message inside « Raison : … » — English exception text (ENOSPC, SSL, checksum…) in a French or Arabic screen. The
 * screen now says one plain, localized sentence per cause; the raw text only sits behind « Détails » (with « Copier »).
 * Pure Kotlin so the mapping is unit-tested (FirstRunV3ErrorsTest).
 */

/**
 * The causes the Ubuntu screen names in plain words; [FRIENDLY] = the runtime already wrote a sentence for people.
 * [CERTIFICATE] (critic R2-S2): a refused secure connection, usually the phone's date and time or a Wi-Fi login page,
 * is not a dropped connection, and « Réessaie » alone would never fix it.
 */
enum class StartupErrorKind { OFFLINE, NO_SPACE, NETWORK, CERTIFICATE, SERVER, CORRUPT, FRIENDLY, OTHER }

/** One classified error: its [kind], the sizes a « not enough space » message carried (bytes, null when unknown). */
data class StartupErrorInfo(val kind: StartupErrorKind, val neededBytes: Long? = null, val freeBytes: Long? = null)

/**
 * The runtime's own localized sentences the classifier recognises, read from resources by the screen: the
 * no-space format (rt_install_no_space, `%1$d` MB needed / `%2$d` MB free), the integrity formats (rt_bundle_checksum_mismatch, rt_install_verify_failed),
 * the network sentences (rt_setup_network_dropped, rt_setup_offline, vm_setup_offline) and other sentences already
 * written for people (rt_setup_dpkg_interrupted…), shown as they are.
 */
data class StartupErrorTexts(
    val noSpaceFormat: String? = null,
    val corruptFormats: List<String> = emptyList(),
    val network: Set<String> = emptySet(),
    val friendly: Set<String> = emptySet(),
)

object StartupErrors {
    private const val MB = 1_048_576L

    private val SPACE = Regex("""enospc|no space left|not enough (free )?(space|storage)|insufficient storage|disk full|disk quota exceeded|edquot""", RegexOption.IGNORE_CASE)
    private val CORRUPT = Regex(
        """checksum|integrity|sha-?256|sha-?1\b|md5|digest|hash mismatch|corrupt|not in gzip format|zlib|unexpected end of (zlib|gzip|archive)|invalid (tar|archive|zip)|truncated|xz (error|format)|bad (archive|magic)""",
        RegexOption.IGNORE_CASE,
    )
    private val SERVER = Regex(
        """\bhttp(/\d(\.\d)?)?\s*:?\s*[45]\d\d\b|\b(server returned|response code|status code)\b|service unavailable|bad gateway|gateway time-?out|connection refused|econnrefused|failed to connect to|host unreachable|ehostunreach|no route to host""",
        RegexOption.IGNORE_CASE,
    )
    private val CERTIFICATE = Regex(
        """certificate|certpath|cert path|trust anchor|chain validation|not yet valid|has expired|sslpeerunverified|hostname \S+ not verified""",
        RegexOption.IGNORE_CASE,
    )
    private val NET_DOWN = Regex("""network is unreachable|enetunreach""", RegexOption.IGNORE_CASE)
    private val NETWORK = Regex(
        """sockettimeout|socketexception|connect timed out|read timed out|connection (reset|abort|closed)|broken pipe|unexpected end of stream|unknownhost|unable to resolve host|no address associated|ssl ?exception|connection dropped""",
        RegexOption.IGNORE_CASE,
    )

    fun classify(raw: String?, offline: Boolean, texts: StartupErrorTexts = StartupErrorTexts()): StartupErrorInfo {
        if (offline) return StartupErrorInfo(StartupErrorKind.OFFLINE)
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return StartupErrorInfo(StartupErrorKind.OTHER)
        texts.noSpaceFormat?.let { format -> sizesFrom(format, text)?.let { (needed, free) -> return StartupErrorInfo(StartupErrorKind.NO_SPACE, needed, free) } }
        if (SPACE.containsMatchIn(text)) return StartupErrorInfo(StartupErrorKind.NO_SPACE)
        if (texts.corruptFormats.any { matchesFormat(it, text) } || CORRUPT.containsMatchIn(text)) return StartupErrorInfo(StartupErrorKind.CORRUPT)
        if (text in texts.network) return StartupErrorInfo(StartupErrorKind.NETWORK)
        if (text in texts.friendly) return StartupErrorInfo(StartupErrorKind.FRIENDLY)
        if (NET_DOWN.containsMatchIn(text)) return StartupErrorInfo(StartupErrorKind.NETWORK)
        if (CERTIFICATE.containsMatchIn(text)) return StartupErrorInfo(StartupErrorKind.CERTIFICATE)
        if (SERVER.containsMatchIn(text)) return StartupErrorInfo(StartupErrorKind.SERVER)
        if (NETWORK.containsMatchIn(text)) return StartupErrorInfo(StartupErrorKind.NETWORK)
        return StartupErrorInfo(StartupErrorKind.OTHER)
    }

    /** The pattern a format string (`%1$d`, `%2$d`, `%1$s`…) matches, with each argument as a capture group, in order. */
    private fun formatRegex(format: String): Pair<Regex, List<Int>>? {
        val arg = Regex("""%(\d+)\$[ds]""")
        val order = mutableListOf<Int>()
        val pattern = StringBuilder()
        var last = 0
        for (m in arg.findAll(format)) {
            pattern.append(Regex.escape(format.substring(last, m.range.first)))
            pattern.append(if (m.value.endsWith("d")) """(\d+)""" else "(.+?)")
            order += m.groupValues[1].toInt()
            last = m.range.last + 1
        }
        if (order.isEmpty()) return null
        pattern.append(Regex.escape(format.substring(last)))
        return Regex(pattern.toString()) to order
    }

    private fun matchesFormat(format: String, text: String): Boolean {
        val (regex, _) = formatRegex(format) ?: return text.contains(format)
        return regex.containsMatchIn(text)
    }

    /** « needed » (%1$d MB) and « free » (%2$d MB) in bytes, when [text] is [format] filled in; null otherwise. */
    private fun sizesFrom(format: String, text: String): Pair<Long?, Long?>? {
        val (regex, order) = formatRegex(format) ?: return null
        val m = regex.find(text) ?: return null
        fun mbOf(index: Int): Long? = order.indexOf(index).takeIf { it >= 0 }?.let { m.groupValues[it + 1].toLongOrNull() }?.times(MB)
        return mbOf(1) to mbOf(2)
    }
}
