package com.jarves.mh.outlaw.connect

import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** How the SMTP side is secured: implicit TLS (465) or STARTTLS (587). Plain text is never offered. */
enum class SmtpSecurity { SSL, STARTTLS }

/**
 * One mailbox the person connected (no secret here: the password is in the Coffre at [passwordRef]).
 * IMAP is always implicit TLS (993).
 */
data class MailAccount(
    val id: String,
    val label: String,
    val address: String,
    val displayName: String,
    val username: String,
    val imapHost: String,
    val imapPort: Int = 993,
    val smtpHost: String,
    val smtpPort: Int = 465,
    val smtpSecurity: SmtpSecurity = SmtpSecurity.SSL,
    val passwordRef: String,
    val provider: MailPreset = MailPreset.CUSTOM,
)

/** The presets « Gmail », « Outlook », « Autre » (servers documented by each provider). */
enum class MailPreset(val imapHost: String, val imapPort: Int, val smtpHost: String, val smtpPort: Int, val smtpSecurity: SmtpSecurity) {
    GMAIL("imap.gmail.com", 993, "smtp.gmail.com", 465, SmtpSecurity.SSL),
    OUTLOOK("outlook.office365.com", 993, "smtp-mail.outlook.com", 587, SmtpSecurity.STARTTLS),
    CUSTOM("", 993, "", 465, SmtpSecurity.SSL),
}

/** Opens the two TLS conversations. A seam: tests pass scripted streams instead. */
interface MailNet {
    class Conn(val input: InputStream, val output: OutputStream, val close: () -> Unit, val startTls: (() -> Pair<InputStream, OutputStream>)? = null)
    fun imap(host: String, port: Int): Conn
    fun smtp(host: String, port: Int, security: SmtpSecurity): Conn

    object Tls : MailNet {
        private const val TIMEOUT_MS = 20_000

        override fun imap(host: String, port: Int): Conn {
            val s = SSLSocketFactory.getDefault().createSocket() as SSLSocket
            s.connect(InetSocketAddress(host, port), TIMEOUT_MS); s.soTimeout = TIMEOUT_MS
            s.sslParameters = s.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            s.startHandshake()
            return Conn(BufferedInputStream(s.inputStream), s.outputStream, { runCatching { s.close() } })
        }

        override fun smtp(host: String, port: Int, security: SmtpSecurity): Conn = when (security) {
            SmtpSecurity.SSL -> imap(host, port)
            SmtpSecurity.STARTTLS -> {
                val plain = Socket()
                plain.connect(InetSocketAddress(host, port), TIMEOUT_MS); plain.soTimeout = TIMEOUT_MS
                var tls: SSLSocket? = null
                Conn(BufferedInputStream(plain.inputStream), plain.outputStream, { runCatching { tls?.close() }; runCatching { plain.close() } }) {
                    val t = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, host, port, true) as SSLSocket
                    t.sslParameters = t.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                    t.startHandshake(); tls = t
                    BufferedInputStream(t.inputStream) to t.outputStream
                }
            }
        }
    }
}

/**
 * The mailbox operations agents and the « Tester la connexion » button use. Every call opens, works and closes (no
 * long-lived session). [password] is asked from the vault per call and zero-filled after use; error texts never
 * carry it (they come from the server's own words, which never echo a LOGIN argument; the callers mask with VaultMask anyway).
 */
class MailService(private val net: MailNet = MailNet.Tls, private val password: (MailAccount) -> CharArray?) {

    private inline fun <T> withImap(a: MailAccount, readOnly: Boolean, body: (ImapClient) -> T): T {
        val pw = password(a) ?: throw MailProtocolException("no password in the vault for ${a.address}")
        val c = net.imap(a.imapHost, a.imapPort)
        try {
            val imap = ImapClient(c.input, c.output)
            imap.greeting()
            try { imap.login(a.username, pw) } finally { pw.fill('\u0000') }
            imap.select("INBOX", readOnly)
            val r = body(imap)
            imap.logout()
            return r
        } finally { c.close() }
    }

    /** IMAP login + INBOX, and SMTP login (no message sent). Returns the INBOX size. */
    fun test(a: MailAccount): Int {
        val pw = password(a) ?: throw MailProtocolException("no password in the vault for ${a.address}")
        try {
            val c = net.imap(a.imapHost, a.imapPort)
            val count = try {
                val imap = ImapClient(c.input, c.output)
                imap.greeting(); imap.login(a.username, pw)
                val n = imap.select("INBOX", true)
                imap.logout(); n
            } finally { c.close() }
            smtpSession(a, pw) { }
            return count
        } finally { pw.fill('\u0000') }
    }

    fun list(a: MailAccount, unreadOnly: Boolean, max: Int): List<MailSummary> = withImap(a, readOnly = true) { imap ->
        val uids = imap.searchUids(if (unreadOnly) "UNSEEN" else "ALL").takeLast(max.coerceIn(1, 50))
        imap.fetchSummaries(uids)
    }

    fun read(a: MailAccount, uid: Long): MailMessage? = withImap(a, readOnly = true) { it.fetchMessage(uid) }

    /** Triage: \Seen / \Flagged on or off. */
    fun flag(a: MailAccount, uid: Long, flag: String, on: Boolean) = withImap(a, readOnly = false) { it.store(uid, on, flag) }

    /** Sends one message (only ever called from the person's « Envoyer » tap or their auto-send choice). */
    fun send(a: MailAccount, mail: OutgoingMail): String {
        val pw = password(a) ?: throw MailProtocolException("no password in the vault for ${a.address}")
        try { return smtpSession(a, pw) { it.sendMail(mail) } } finally { pw.fill('\u0000') }
    }

    private fun <T> smtpSession(a: MailAccount, pw: CharArray, body: (SmtpClient) -> T): T {
        val c = net.smtp(a.smtpHost, a.smtpPort, a.smtpSecurity)
        try {
            val smtp = SmtpClient(c.input, c.output)
            smtp.greeting()
            var ehlo = smtp.ehlo()
            if (a.smtpSecurity == SmtpSecurity.STARTTLS) {
                if (!SmtpClient.supports(ehlo, "STARTTLS")) throw MailProtocolException("SMTP server does not offer STARTTLS")
                smtp.startTls()
                val up = c.startTls?.invoke() ?: throw MailProtocolException("STARTTLS unavailable")
                smtp.upgrade(up.first, up.second)
                ehlo = smtp.ehlo()
            }
            if (SmtpClient.supports(ehlo, "PLAIN")) smtp.authPlain(a.username, pw) else smtp.authLogin(a.username, pw)
            val r = body(smtp)
            smtp.quit()
            return r
        } finally { c.close() }
    }
}
