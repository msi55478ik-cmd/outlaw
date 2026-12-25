package com.jarves.mh.outlaw.connect

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * 2.0.0-beta2 « Boîtes mail » (Guest 2026-10-25 08:55Z « on doit pouvoir leur donner des boîtes mail »): a minimal IMAP4rev1
 * and SMTP client over plain streams (the app has no JavaMail / Jakarta Mail dependency). [MailNet] opens the TLS sockets;
 * everything here is stream-in / stream-out so the protocol parsing is unit-tested against scripted server transcripts.
 * The password is written only to the socket (LOGIN / AUTH); no line that carries it is ever kept, logged or returned.
 */
class MailProtocolException(message: String) : Exception(message)

/** One untagged or tagged IMAP response line, with the literals ({n} blocks) it carried, in order. */
data class ImapLine(val text: String, val literals: List<ByteArray> = emptyList())

/** A tagged command's result: the untagged lines before it, the status word and the status text. */
data class ImapResult(val untagged: List<ImapLine>, val status: String, val text: String) {
    val ok: Boolean get() = status == "OK"
}

/** The header summary of one message (list view). */
data class MailSummary(val uid: Long, val from: String, val to: String, val subject: String, val date: String, val seen: Boolean, val flagged: Boolean, val messageId: String = "")

/** A full message as text (body = the text/plain part, or the text/html part stripped of its tags). */
data class MailMessage(val uid: Long, val from: String, val to: String, val subject: String, val date: String, val body: String, val messageId: String = "")

class ImapClient(private val input: InputStream, private val output: OutputStream) {
    private var tagN = 0

    /** Reads the server greeting (« * OK … »). */
    fun greeting(): ImapLine {
        val l = readResponseLine()
        if (!l.text.startsWith("* OK") && !l.text.startsWith("* PREAUTH")) throw MailProtocolException("IMAP greeting refused: " + l.text.take(120))
        return l
    }

    fun command(cmd: String, secret: Boolean = false): ImapResult {
        val tag = "A" + (++tagN).toString().padStart(3, '0')
        output.write((tag + " " + cmd + "\r\n").toByteArray(Charsets.UTF_8))
        output.flush()
        val untagged = ArrayList<ImapLine>()
        while (true) {
            val l = readResponseLine()
            if (l.text.startsWith("$tag ")) {
                val rest = l.text.substring(tag.length + 1)
                val status = rest.substringBefore(' ').uppercase(Locale.ROOT)
                val text = rest.substringAfter(' ', "")
                if (status != "OK" && secret) return ImapResult(untagged, status, text.take(200))
                return ImapResult(untagged, status, text)
            }
            if (l.text.startsWith("+")) throw MailProtocolException("IMAP server asked for a continuation")
            untagged += l
        }
    }

    fun login(user: String, password: CharArray) {
        val r = command("LOGIN " + quote(user) + " " + quote(String(password)), secret = true)
        if (!r.ok) throw MailProtocolException("IMAP login refused: " + r.text.take(160))
    }

    /** SELECT (or EXAMINE when [readOnly]); returns the EXISTS count. */
    fun select(mailbox: String = "INBOX", readOnly: Boolean = true): Int {
        val r = command((if (readOnly) "EXAMINE " else "SELECT ") + quote(mailbox))
        if (!r.ok) throw MailProtocolException("IMAP select refused: " + r.text.take(160))
        return r.untagged.firstNotNullOfOrNull { EXISTS.find(it.text)?.groupValues?.get(1)?.toIntOrNull() } ?: 0
    }

    /** UID SEARCH [criteria] (« ALL », « UNSEEN »…); UIDs ascending. */
    fun searchUids(criteria: String = "ALL"): List<Long> {
        val r = command("UID SEARCH $criteria")
        if (!r.ok) throw MailProtocolException("IMAP search refused: " + r.text.take(160))
        return parseSearch(r.untagged)
    }

    fun fetchSummaries(uids: List<Long>): List<MailSummary> {
        if (uids.isEmpty()) return emptyList()
        val r = command("UID FETCH " + uids.joinToString(",") + " (UID FLAGS BODY.PEEK[HEADER.FIELDS (FROM TO SUBJECT DATE MESSAGE-ID)])")
        if (!r.ok) throw MailProtocolException("IMAP fetch refused: " + r.text.take(160))
        return parseSummaries(r.untagged)
    }

    /** The whole message (up to [maxBytes]) without setting \Seen. */
    fun fetchMessage(uid: Long, maxBytes: Int = 256 * 1024): MailMessage? {
        val r = command("UID FETCH $uid (UID BODY.PEEK[]<0.$maxBytes>)")
        if (!r.ok) throw MailProtocolException("IMAP fetch refused: " + r.text.take(160))
        val line = r.untagged.firstOrNull { FETCH.containsMatchIn(it.text) && it.literals.isNotEmpty() } ?: return null
        val raw = line.literals.last()
        return MimeText.message(uid, raw)
    }

    /** UID STORE: +FLAGS / -FLAGS (\Seen, \Flagged). Needs a SELECT (not EXAMINE). */
    fun store(uid: Long, add: Boolean, flag: String) {
        val r = command("UID STORE $uid " + (if (add) "+" else "-") + "FLAGS.SILENT ($flag)")
        if (!r.ok) throw MailProtocolException("IMAP store refused: " + r.text.take(160))
    }

    fun logout() { runCatching { command("LOGOUT") } }

    private fun readResponseLine(): ImapLine {
        val sb = StringBuilder()
        val lits = ArrayList<ByteArray>()
        while (true) {
            val line = readCrlfLine(input) ?: throw MailProtocolException("IMAP connection closed")
            sb.append(line)
            val m = LITERAL.find(line) ?: break
            val n = m.groupValues[1].toInt()
            if (n > MAX_LITERAL) throw MailProtocolException("IMAP literal too large")
            lits += readExactly(input, n)
            sb.append("\u0000")
        }
        return ImapLine(sb.toString(), lits)
    }

    companion object {
        const val MAX_LITERAL = 4 * 1024 * 1024
        private val LITERAL = Regex("\\{(\\d+)\\}$")
        private val EXISTS = Regex("^\\* (\\d+) EXISTS", RegexOption.IGNORE_CASE)
        private val FETCH = Regex("^\\* \\d+ FETCH", RegexOption.IGNORE_CASE)
        private val UID = Regex("\\bUID (\\d+)", RegexOption.IGNORE_CASE)
        private val FLAGS = Regex("\\bFLAGS \\(([^)]*)\\)", RegexOption.IGNORE_CASE)

        /** An IMAP quoted string; CR/LF can never be sent inside one. */
        fun quote(s: String): String {
            require('\r' !in s && '\n' !in s) { "line breaks are not allowed" }
            return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        }

        fun parseSearch(lines: List<ImapLine>): List<Long> = lines.filter { it.text.startsWith("* SEARCH", ignoreCase = true) }
            .flatMap { it.text.substring(8).trim().split(' ').mapNotNull(String::toLongOrNull) }.sorted()

        fun parseSummaries(lines: List<ImapLine>): List<MailSummary> = lines.filter { FETCH.containsMatchIn(it.text) }.mapNotNull { l ->
            val uid = UID.find(l.text)?.groupValues?.get(1)?.toLongOrNull() ?: return@mapNotNull null
            val flags = FLAGS.find(l.text)?.groupValues?.get(1).orEmpty()
            val headers = l.literals.firstOrNull()?.let { MimeText.headers(String(it, Charsets.ISO_8859_1)) }.orEmpty()
            MailSummary(
                uid = uid,
                from = headers["from"].orEmpty(),
                to = headers["to"].orEmpty(),
                subject = headers["subject"].orEmpty(),
                date = headers["date"].orEmpty(),
                seen = flags.contains("\\Seen", ignoreCase = true),
                flagged = flags.contains("\\Flagged", ignoreCase = true),
                messageId = headers["message-id"].orEmpty(),
            )
        }.sortedByDescending { it.uid }
    }
}

/** One outgoing message. */
data class OutgoingMail(val fromAddress: String, val fromName: String, val to: List<String>, val subject: String, val body: String, val inReplyTo: String? = null)

class SmtpClient(private var input: InputStream, private var output: OutputStream) {
    data class Reply(val code: Int, val lines: List<String>) {
        val text: String get() = lines.joinToString(" ")
    }

    fun readReply(): Reply {
        val lines = ArrayList<String>()
        while (true) {
            val l = readCrlfLine(input) ?: throw MailProtocolException("SMTP connection closed")
            if (l.length < 3) throw MailProtocolException("SMTP malformed reply")
            val code = l.substring(0, 3).toIntOrNull() ?: throw MailProtocolException("SMTP malformed reply")
            lines += l.drop(4)
            if (l.length == 3 || l[3] == ' ') return Reply(code, lines)
        }
    }

    fun send(line: String): Reply {
        output.write((line + "\r\n").toByteArray(Charsets.UTF_8)); output.flush()
        return readReply()
    }

    private fun expect(r: Reply, vararg ok: Int, what: String): Reply {
        if (r.code !in ok) throw MailProtocolException("SMTP $what refused: ${r.code} " + r.text.take(160))
        return r
    }

    fun greeting() = expect(readReply(), 220, what = "greeting")

    fun ehlo(domain: String = "outlaw.local"): Reply = expect(send("EHLO $domain"), 250, what = "EHLO")

    /** STARTTLS: the caller swaps the streams with [upgrade] once this answers 220. */
    fun startTls(): Reply = expect(send("STARTTLS"), 220, what = "STARTTLS")

    fun upgrade(input: InputStream, output: OutputStream) { this.input = input; this.output = output }

    fun authPlain(user: String, password: CharArray) {
        val token = Base64.getEncoder().encodeToString(("\u0000" + user + "\u0000" + String(password)).toByteArray(Charsets.UTF_8))
        val r = send("AUTH PLAIN $token")
        if (r.code != 235) throw MailProtocolException("SMTP login refused: ${r.code} " + r.text.take(160))
    }

    fun authLogin(user: String, password: CharArray) {
        expect(send("AUTH LOGIN"), 334, what = "AUTH LOGIN")
        expect(send(Base64.getEncoder().encodeToString(user.toByteArray(Charsets.UTF_8))), 334, what = "AUTH LOGIN")
        val r = send(Base64.getEncoder().encodeToString(String(password).toByteArray(Charsets.UTF_8)))
        if (r.code != 235) throw MailProtocolException("SMTP login refused: ${r.code} " + r.text.take(160))
    }

    fun sendMail(mail: OutgoingMail, now: Date = Date(), messageId: String = MimeText.newMessageId(mail.fromAddress)): String {
        expect(send("MAIL FROM:<" + MimeText.bare(mail.fromAddress) + ">"), 250, what = "MAIL FROM")
        mail.to.forEach { expect(send("RCPT TO:<" + MimeText.bare(it) + ">"), 250, 251, what = "RCPT TO") }
        expect(send("DATA"), 354, what = "DATA")
        val data = MimeText.compose(mail, now, messageId)
        val stuffed = data.split("\r\n").joinToString("\r\n") { if (it.startsWith(".")) ".$it" else it }
        output.write((stuffed + "\r\n.\r\n").toByteArray(Charsets.UTF_8)); output.flush()
        expect(readReply(), 250, what = "message")
        return messageId
    }

    fun quit() { runCatching { send("QUIT") } }

    companion object {
        fun supports(ehlo: Reply, word: String): Boolean = ehlo.lines.any { it.uppercase(Locale.ROOT).split(' ', '=').contains(word.uppercase(Locale.ROOT)) }
    }
}

/** RFC 5322 / 2045 / 2047 helpers (pure). */
object MimeText {
    private val ENCODED_WORD = Regex("=\\?([^?]+)\\?([BbQq])\\?([^?]*)\\?=")
    private val ADDRESS = Regex("<([^<>\\s]+@[^<>\\s]+)>")

    /** Unfolded headers, lower-case names, decoded words; the first occurrence wins. */
    fun headers(block: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val unfolded = block.replace(Regex("\r?\n[ \t]+"), " ")
        for (line in unfolded.split(Regex("\r?\n"))) {
            if (line.isBlank()) break
            val i = line.indexOf(':'); if (i <= 0) continue
            val name = line.substring(0, i).trim().lowercase(Locale.ROOT)
            if (name !in out) out[name] = decodeWords(line.substring(i + 1).trim())
        }
        return out
    }

    fun decodeWords(s: String): String {
        val joined = s.replace(Regex("\\?=\\s+=\\?"), "?==?")
        return ENCODED_WORD.replace(joined) { m ->
            val cs = runCatching { Charset.forName(m.groupValues[1]) }.getOrDefault(Charsets.UTF_8)
            val bytes = when (m.groupValues[2].uppercase(Locale.ROOT)) {
                "B" -> runCatching { Base64.getMimeDecoder().decode(m.groupValues[3]) }.getOrDefault(ByteArray(0))
                else -> qp(m.groupValues[3].replace('_', ' '))
            }
            String(bytes, cs)
        }
    }

    fun qp(s: String): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '=') {
                if (i + 1 < s.length && s[i + 1] == '\n') { i += 2; continue }
                if (i + 2 < s.length && s[i + 1] == '\r' && s[i + 2] == '\n') { i += 3; continue }
                if (i + 2 < s.length) {
                    val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                    if (v != null) { out.write(v); i += 3; continue }
                }
            }
            out.write(c.code and 0xFF)
            i++
        }
        return out.toByteArray()
    }

    /** The parameter [name] of a header value (« text/plain; charset=utf-8 »). */
    fun param(value: String, name: String): String? = Regex("(?i)(?:^|;)\\s*" + Regex.escape(name) + "\\s*=\\s*(\"([^\"]*)\"|[^;\\s]+)").find(value)?.let { m ->
        m.groupValues[2].ifEmpty { m.groupValues[1] }
    }

    /** The readable text of a raw message: its first text/plain part, else its text/html part without tags. */
    fun message(uid: Long, raw: ByteArray): MailMessage {
        val s = String(raw, Charsets.ISO_8859_1)
        val split = splitHead(s)
        val h = headers(split.first)
        val body = bodyText(h, split.second, 0)
        return MailMessage(uid, h["from"].orEmpty(), h["to"].orEmpty(), h["subject"].orEmpty(), h["date"].orEmpty(), body.trim(), h["message-id"].orEmpty())
    }

    private fun splitHead(s: String): Pair<String, String> {
        val i = s.indexOf("\r\n\r\n").takeIf { it >= 0 }?.let { it to 4 } ?: s.indexOf("\n\n").takeIf { it >= 0 }?.let { it to 2 }
        return if (i == null) s to "" else s.substring(0, i.first) to s.substring(i.first + i.second)
    }

    private fun bodyText(h: Map<String, String>, body: String, depth: Int): String {
        val type = h["content-type"].orEmpty().ifEmpty { "text/plain" }
        val lower = type.lowercase(Locale.ROOT)
        if (lower.startsWith("multipart/") && depth < 6) {
            val boundary = param(type, "boundary") ?: return ""
            val parts = body.split("--$boundary").drop(1).filterNot { it.startsWith("--") }.map { p -> splitHead(p.removePrefix("\r\n").removePrefix("\n")) }
            val plain = parts.firstOrNull { (ph, _) -> headers(ph)["content-type"].orEmpty().lowercase(Locale.ROOT).let { it.isEmpty() || it.startsWith("text/plain") } }
            if (plain != null) return bodyText(headers(plain.first), plain.second, depth + 1)
            for ((ph, pb) in parts) {
                val t = bodyText(headers(ph), pb, depth + 1)
                if (t.isNotBlank()) return t
            }
            return ""
        }
        if (!lower.startsWith("text/")) return ""
        val cs = param(type, "charset")?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
        val bytes = when (h["content-transfer-encoding"].orEmpty().trim().lowercase(Locale.ROOT)) {
            "base64" -> runCatching { Base64.getMimeDecoder().decode(body.trim()) }.getOrDefault(ByteArray(0))
            "quoted-printable" -> qp(body)
            else -> body.toByteArray(Charsets.ISO_8859_1)
        }
        val text = String(bytes, cs)
        return if (lower.startsWith("text/html")) stripHtml(text) else text
    }

    fun stripHtml(html: String): String = html
        .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), "")
        .replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</tr>"), "\n")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
        .replace(Regex("[ \t]+"), " ").replace(Regex("\n\\s*\n\\s*\n+"), "\n\n")

    /** « Alice <a@b.c> » -> « a@b.c »; a bare address passes through. */
    fun bare(address: String): String {
        val a = ADDRESS.find(address)?.groupValues?.get(1) ?: address.trim()
        require(a.matches(Regex("[^\\s<>@,;\"]+@[^\\s<>@,;\"]+"))) { "not an e-mail address" }
        return a
    }

    fun encodeWord(s: String): String =
        if (s.all { it.code in 0x20..0x7e }) s else "=?UTF-8?B?" + Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8)) + "?="

    fun newMessageId(from: String): String {
        val host = runCatching { bare(from).substringAfter('@') }.getOrDefault("outlaw.local")
        return "<" + UUID.randomUUID().toString() + "@" + host + ">"
    }

    fun compose(mail: OutgoingMail, now: Date, messageId: String): String {
        val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US).apply { timeZone = TimeZone.getDefault() }
        val from = bare(mail.fromAddress)
        val name = mail.fromName.replace(Regex("[\r\n\"]"), " ").trim()
        val subject = mail.subject.replace(Regex("[\r\n]+"), " ").trim()
        val body64 = Base64.getMimeEncoder(76, "\r\n".toByteArray()).encodeToString(mail.body.replace("\r\n", "\n").replace("\n", "\r\n").toByteArray(Charsets.UTF_8))
        return buildString {
            append("From: ").append(if (name.isEmpty()) from else encodeWord(name) + " <" + from + ">").append("\r\n")
            append("To: ").append(mail.to.joinToString(", ") { bare(it) }).append("\r\n")
            append("Subject: ").append(encodeWord(subject)).append("\r\n")
            append("Date: ").append(fmt.format(now)).append("\r\n")
            append("Message-ID: ").append(messageId).append("\r\n")
            mail.inReplyTo?.takeIf { it.isNotBlank() && '\n' !in it && '\r' !in it }?.let { append("In-Reply-To: ").append(it).append("\r\n") }
            append("MIME-Version: 1.0\r\n")
            append("Content-Type: text/plain; charset=UTF-8\r\n")
            append("Content-Transfer-Encoding: base64\r\n")
            append("\r\n")
            append(body64)
        }
    }
}

internal fun readCrlfLine(input: InputStream): String? {
    val out = ByteArrayOutputStream()
    while (true) {
        val b = input.read()
        if (b < 0) return if (out.size() == 0) null else String(out.toByteArray(), Charsets.UTF_8)
        if (b == '\n'.code) {
            val bytes = out.toByteArray()
            val n = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
            return String(bytes, 0, n, Charsets.UTF_8)
        }
        out.write(b)
        if (out.size() > 1_000_000) throw MailProtocolException("line too long")
    }
}

internal fun readExactly(input: InputStream, n: Int): ByteArray {
    val buf = ByteArray(n)
    var off = 0
    while (off < n) {
        val r = input.read(buf, off, n - off)
        if (r < 0) throw MailProtocolException("connection closed inside a literal")
        off += r
    }
    return buf
}
