package com.jarves.mh.hooks

import com.jarves.mh.model.RiskLevel
import com.jarves.mh.model.ToolRequest
import java.security.MessageDigest

/**
 * 0.2.5 item 6 (Hermes « Bot mode » approvals, Guest 11:01 AM Nov 6): a dangerous allow — a high-risk tool call, a forced
 * push, a wipe, a pipe to a shell, a payment — first asks the phone's own lock (fingerprint, face or code), and that
 * unlock is bound to the EXACT request it was shown for: a ticket keyed by the request id and a fingerprint of the tool,
 * the command and the paths, redeemed once. A request that changed while the lock was up, or a second redeem, is refused.
 * Pure logic; the prompt itself is DeviceAuth.
 */
object DangerousApproval {
    private val PATTERNS = listOf(
        Regex("""\brm\s+(-[a-zA-Z]*[rf][a-zA-Z]*\s+)+"""),
        Regex("""\bgit\s+push\b.*(--force\b|--force-with-lease\b|\s-f\b)"""),
        Regex("""\bgit\s+(reset\s+--hard|clean\s+-[a-z]*f)"""),
        Regex("""\b(mkfs|fdisk|dd\s+if=)"""),
        Regex("""\bchmod\s+-R\s+777\b"""),
        Regex("""\b(curl|wget)\b[^|]*\|\s*(sudo\s+)?(ba|z)?sh\b"""),
        Regex("""\bsudo\b"""),
        Regex("""(?i)\bdrop\s+(table|database)\b"""),
        Regex("""\b(shutdown|reboot)\b"""),
    )

    fun needsUnlock(r: ToolRequest): Boolean {
        if (r.risk == RiskLevel.HIGH) return true
        val cmd = r.commandPreview.orEmpty()
        if (PATTERNS.any { it.containsMatchIn(cmd) }) return true
        return com.jarves.mh.outlaw.agents.BuzzGates.kindOf(r.toolName + " " + cmd) == com.jarves.mh.outlaw.agents.BuzzGates.Kind.PAY
    }

    /** What the lock was shown for: tool, command and paths, nothing else. */
    fun fingerprint(r: ToolRequest): String {
        val raw = r.toolName + "\u0000" + r.commandPreview.orEmpty() + "\u0000" + r.affectedPaths.joinToString("\u0001")
        return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    /**
     * No screen lock on the phone (root steer, Nov 7): one tap is too weak for a risky step, so the person types the
     * confirm word shown (case and outer spaces ignored). An empty word never confirms.
     */
    fun typedConfirms(typed: String, word: String): Boolean {
        val w = word.trim()
        return w.isNotEmpty() && typed.trim().uppercase(java.util.Locale.ROOT) == w.uppercase(java.util.Locale.ROOT)
    }

    /** One ticket per request shown under the lock; each redeems once, for that exact request. */
    class Tickets {
        private val issued = HashMap<String, String>()

        @Synchronized fun issue(r: ToolRequest) { issued[r.approvalId] = fingerprint(r) }

        /** True once: the unlock was for [current], unchanged. Any other answer burns the ticket. */
        @Synchronized fun redeem(current: ToolRequest?, id: String): Boolean {
            val f = issued.remove(id) ?: return false
            return current != null && current.approvalId == id && fingerprint(current) == f
        }

        @Synchronized fun drop(id: String) { issued.remove(id) }
    }
}
