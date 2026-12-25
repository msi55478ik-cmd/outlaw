package com.jarves.mh.outlaw.run

import com.jarves.mh.outlaw.connect.MailSummary

/** 0.2.0 X3: the « nouveau mail qui correspond à… » trigger — which mails match, read from the connected box. */
object MailTrigger {
    private fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    /** Every word of [words] (2 letters or more, accents ignored) appears in the sender or the subject. */
    fun matches(words: String, from: String, subject: String): Boolean {
        val w = norm(words).split(Regex("[\\s,;]+")).filter { it.length >= 2 }
        if (w.isEmpty()) return false
        val hay = norm("$from $subject")
        return w.all { it in hay }
    }

    /** The mail's date (RFC 1123 / 2822), or null when it cannot be read. */
    fun dateOf(m: MailSummary): Long? = runCatching {
        java.time.ZonedDateTime.parse(m.date.trim().replace(Regex("\\s+\\(.*\\)$"), ""), java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    }.getOrNull()

    /** New = a uid above [afterUid]; with no uid yet, a mail dated at or after [since]. */
    fun newMatches(list: List<MailSummary>, words: String, afterUid: Long?, since: Long): MailHits {
        val fresh = list.filter { m -> if (afterUid != null) m.uid > afterUid else (dateOf(m)?.let { it >= since } ?: false) }
        return MailHits(fresh.filter { matches(words, it.from, it.subject) }.map { it.subject.ifBlank { it.from } }, list.maxOfOrNull { it.uid })
    }

    /** The production check: the connected mailbox's last 30 mails (null when no mailbox is connected). */
    suspend fun check(context: android.content.Context, words: String, afterUid: Long?, since: Long): MailHits? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val env = com.jarves.mh.outlaw.connect.ConnectorEnv.forApp(context)
                val account = env.mailAccount(null) ?: return@runCatching null
                newMatches(env.mail.list(account, unreadOnly = false, max = 30), words, afterUid, since)
            }.getOrNull()
        }

    /** Whether a mailbox is connected (the routine sheet offers the mail field only then). */
    fun available(context: android.content.Context): Boolean =
        runCatching { com.jarves.mh.outlaw.connect.ConnectorEnv.forApp(context).mailAccount(null) != null }.getOrDefault(false)
}
