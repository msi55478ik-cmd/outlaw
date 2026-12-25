package com.jarves.mh.outlaw.vault

import com.jarves.mh.outlaw.context.SecretRedaction
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.CopyOnWriteArraySet

/**
 * MCPX-A (plan §3.2): exact-value masking of every secret the vault has handed out or stored in this process (OAuth
 * tokens included), in its plain, Base64 (standard, no padding, URL-safe) and URL-encoded forms. [scrub] adds the
 * pattern masking of [SecretRedaction]; [maskKnown] is the exact-only pass (journal lines, where pattern masking
 * would rewrite ordinary data).
 */
object VaultMask {
    const val MASK = "\u2039secret\u203a"
    const val MIN_LENGTH = 8
    private val known = CopyOnWriteArraySet<String>()
    @Volatile private var forms: List<String> = emptyList()

    fun remember(secret: CharArray) { if (secret.size >= MIN_LENGTH) add(String(secret)) }
    fun remember(secret: String) { if (secret.length >= MIN_LENGTH) add(secret) }
    fun forget(secret: String) { if (known.remove(secret)) rebuild() }

    /** The longest form a secret can take here: the bound a streaming scrubber keeps back. */
    fun longestForm(): Int = forms.firstOrNull()?.length ?: 0

    fun maskKnown(text: String): String {
        if (text.isEmpty()) return text
        var out = text
        for (f in forms) if (out.contains(f)) out = out.replace(f, MASK)
        return out
    }

    fun scrub(text: String): String = SecretRedaction.redact(maskKnown(text))

    /**
     * SEC12 (RV-MCPX S-9): a live FRAGMENT of a longer output (the shell card's « sortie en direct »): exact forms masked
     * like [scrub], plus a known form's head at the end or its tail at the start (a secret cut by the chunking or by the
     * card's last-N-characters window) replaced by the mask, so no piece of a secret ever reaches the live line.
     */
    fun maskFragment(text: String): String {
        if (text.isEmpty()) return text
        var out = scrub(text)
        for (f in forms) {
            for (k in (f.length - 1) downTo PARTIAL_MIN) if (out.endsWith(f.substring(0, k))) { out = out.dropLast(k) + MASK; break }
            for (k in (f.length - 1) downTo PARTIAL_MIN) if (out.startsWith(f.substring(f.length - k))) { out = MASK + out.drop(k); break }
        }
        return out
    }

    /** The shortest piece of a secret form [maskFragment] treats as a cut secret. */
    const val PARTIAL_MIN = 4

    fun containsKnown(text: String): Boolean = forms.any { text.contains(it) }

    /** Every form [secret] is masked in (also what the invariant test searches for). */
    fun formsOf(secret: String): List<String> {
        val b = secret.toByteArray(Charsets.UTF_8)
        return listOf(
            secret,
            Base64.getEncoder().encodeToString(b),
            Base64.getEncoder().withoutPadding().encodeToString(b),
            Base64.getUrlEncoder().withoutPadding().encodeToString(b),
            URLEncoder.encode(secret, "UTF-8"),
        ).filter { it.length >= MIN_LENGTH }.distinct()
    }

    internal fun clearForTest() { known.clear(); rebuild() }

    private fun add(s: String) { if (known.add(s)) rebuild() }
    private fun rebuild() { forms = known.flatMap { formsOf(it) }.distinct().sortedByDescending { it.length } }

    /**
     * A secret split across SSE chunks: [feed] returns only the text that can no longer be part of a secret form,
     * masked; [flush] the rest at the end of the stream.
     */
    class Stream {
        private val buf = StringBuilder()
        fun feed(chunk: String): String {
            buf.append(chunk)
            val masked = maskKnown(buf.toString())
            val keep = (longestForm() - 1).coerceAtLeast(0)
            if (masked.length <= keep) { buf.setLength(0); buf.append(masked); return "" }
            val cut = masked.length - keep
            buf.setLength(0); buf.append(masked, cut, masked.length)
            return masked.substring(0, cut)
        }
        fun flush(): String { val out = maskKnown(buf.toString()); buf.setLength(0); return out }
    }
}
