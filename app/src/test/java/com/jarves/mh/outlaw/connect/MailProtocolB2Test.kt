package com.jarves.mh.outlaw.connect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.Date

/**
 * 2.0.0-beta2 « Boîtes mail »: the IMAP / SMTP clients against scripted server transcripts (the server lines are
 * shaped like RFC 3501 / RFC 5321 examples and Gmail's answers; they are fixtures, not a live server).
 */
class MailProtocolB2Test {
    private fun server(vararg lines: String) = ByteArrayInputStream(lines.joinToString("") { "$it\r\n" }.toByteArray(Charsets.ISO_8859_1))

    @Test fun imapLoginSelectSearchAndFetchHeaders() {
        val headers1 = "From: =?UTF-8?B?w4lsb2RpZQ==?= <elodie@example.com>\r\nSubject: =?UTF-8?Q?R=C3=A9union_demain?=\r\nDate: Sat, 24 Oct 2026 18:00:00 +0000\r\nMessage-ID: <a1@example.com>\r\n\r\n"
        val headers2 = "From: Bob <bob@example.com>\r\nSubject: Facture\r\n\r\n"
        val input = ByteArrayInputStream((
            "* OK [CAPABILITY IMAP4rev1] ready\r\n" +
                "A001 OK LOGIN completed\r\n" +
                "* 2 EXISTS\r\n* 0 RECENT\r\nA002 OK [READ-ONLY] EXAMINE completed\r\n" +
                "* SEARCH 41 42\r\nA003 OK SEARCH completed\r\n" +
                "* 1 FETCH (UID 41 FLAGS (\\Seen) BODY[HEADER.FIELDS (FROM TO SUBJECT DATE MESSAGE-ID)] {${headers1.toByteArray(Charsets.ISO_8859_1).size}}\r\n" + headers1 + ")\r\n" +
                "* 2 FETCH (UID 42 FLAGS () BODY[HEADER.FIELDS (FROM TO SUBJECT DATE MESSAGE-ID)] {${headers2.length}}\r\n" + headers2 + ")\r\n" +
                "A004 OK FETCH completed\r\n"
            ).toByteArray(Charsets.ISO_8859_1))
        val out = ByteArrayOutputStream()
        val imap = ImapClient(input, out)
        imap.greeting()
        imap.login("me@example.com", "app pass \"x\"".toCharArray())
        assertEquals(2, imap.select("INBOX"))
        assertEquals(listOf(41L, 42L), imap.searchUids("UNSEEN"))
        val list = imap.fetchSummaries(listOf(41L, 42L))
        assertEquals(listOf(42L, 41L), list.map { it.uid })
        val m41 = list.first { it.uid == 41L }
        assertEquals("Élodie <elodie@example.com>", m41.from)
        assertEquals("Réunion demain", m41.subject)
        assertTrue(m41.seen)
        assertFalse(list.first { it.uid == 42L }.seen)
        val sent = out.toString("UTF-8")
        assertTrue(sent, sent.startsWith("A001 LOGIN \"me@example.com\" \"app pass \\\"x\\\"\"\r\nA002 EXAMINE \"INBOX\"\r\nA003 UID SEARCH UNSEEN\r\n"))
        assertTrue(sent.contains("A004 UID FETCH 41,42 (UID FLAGS BODY.PEEK[HEADER.FIELDS"))
    }

    @Test fun imapRefusedLoginNeverEchoesThePassword() {
        val imap = ImapClient(server("* OK hi", "A001 NO [AUTHENTICATIONFAILED] Invalid credentials (Failure)"), ByteArrayOutputStream())
        imap.greeting()
        try {
            imap.login("me@example.com", "s3cret-app-password".toCharArray())
            fail("login must fail")
        } catch (e: MailProtocolException) {
            assertTrue(e.message!!, e.message!!.contains("Invalid credentials"))
            assertFalse(e.message!!.contains("s3cret"))
        }
    }

    @Test fun quotingRefusesLineBreaks() {
        try { ImapClient.quote("a\r\nA9 DELETE INBOX"); fail() } catch (_: IllegalArgumentException) { }
    }

    @Test fun fetchMessagePicksThePlainPartAndDecodesQuotedPrintable() {
        val raw = "From: a@b.c\r\nTo: d@e.f\r\nSubject: Hi\r\nContent-Type: multipart/alternative; boundary=\"XX\"\r\n\r\n" +
            "--XX\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Transfer-Encoding: quoted-printable\r\n\r\nBonjour =C3=A0 toi,=\r\n la suite.\r\n" +
            "--XX\r\nContent-Type: text/html\r\n\r\n<p>Bonjour</p>\r\n--XX--\r\n"
        val n = raw.toByteArray(Charsets.ISO_8859_1).size
        val imap = ImapClient(ByteArrayInputStream(("* 1 FETCH (UID 7 BODY[]<0> {$n}\r\n$raw)\r\nA001 OK done\r\n").toByteArray(Charsets.ISO_8859_1)), ByteArrayOutputStream())
        val m = imap.fetchMessage(7)!!
        assertEquals("Hi", m.subject)
        assertEquals("Bonjour à toi, la suite.", m.body)
    }

    @Test fun htmlOnlyMessageIsStripped() {
        val raw = "Subject: x\r\nContent-Type: text/html; charset=utf-8\r\nContent-Transfer-Encoding: base64\r\n\r\n" +
            Base64.getMimeEncoder().encodeToString("<html><style>p{}</style><p>Salut&nbsp;Guest</p><br>fin</html>".toByteArray())
        val m = MimeText.message(1, raw.toByteArray(Charsets.ISO_8859_1))
        assertEquals("Salut Guest\n\nfin", m.body.trim())
    }

    @Test fun smtpStartTlsAuthAndSendWithDotStuffing() {
        val out1 = ByteArrayOutputStream()
        val smtp = SmtpClient(server("220 smtp.example.com ESMTP", "250-smtp.example.com", "250-STARTTLS", "250 8BITMIME", "220 2.0.0 Ready"), out1)
        smtp.greeting()
        val e1 = smtp.ehlo()
        assertTrue(SmtpClient.supports(e1, "STARTTLS"))
        smtp.startTls()
        val out2 = ByteArrayOutputStream()
        smtp.upgrade(server("250-smtp.example.com", "250 AUTH LOGIN PLAIN", "235 2.7.0 Accepted", "250 OK", "250 OK", "354 Go", "250 2.0.0 queued", "221 bye"), out2)
        val e2 = smtp.ehlo()
        assertTrue(SmtpClient.supports(e2, "PLAIN"))
        smtp.authPlain("me@example.com", "pw".toCharArray())
        val id = smtp.sendMail(OutgoingMail("me@example.com", "Jules · Outlaw", listOf("Bob <bob@example.com>"), "Résumé", "ligne 1\n.ligne point\nfin"), Date(0), "<id1@example.com>")
        smtp.quit()
        assertEquals("<id1@example.com>", id)
        assertEquals("EHLO outlaw.local\r\nSTARTTLS\r\n", out1.toString("UTF-8"))
        val s = out2.toString("UTF-8")
        assertTrue(s, s.contains("AUTH PLAIN " + Base64.getEncoder().encodeToString("\u0000me@example.com\u0000pw".toByteArray())))
        assertTrue(s.contains("MAIL FROM:<me@example.com>\r\nRCPT TO:<bob@example.com>\r\nDATA\r\n"))
        assertTrue(s.contains("Subject: =?UTF-8?B?"))
        assertTrue(s.contains("\r\n.\r\nQUIT\r\n"))
        val body64 = s.substringAfter("Content-Transfer-Encoding: base64\r\n\r\n").substringBefore("\r\n.\r\n")
        assertEquals("ligne 1\r\n.ligne point\r\nfin", String(Base64.getMimeDecoder().decode(body64)))
    }

    @Test fun smtpRefusedLoginIsAnError() {
        val smtp = SmtpClient(server("535 5.7.8 Username and Password not accepted"), ByteArrayOutputStream())
        try { smtp.authPlain("u", "pw-secret".toCharArray()); fail() } catch (e: MailProtocolException) {
            assertTrue(e.message!!.contains("535")); assertFalse(e.message!!.contains("pw-secret"))
        }
    }

    @Test fun headerInjectionIsImpossible() {
        val s = MimeText.compose(OutgoingMail("me@example.com", "A\r\nBcc: x@y.z", listOf("b@c.d"), "S\r\nBcc: evil@x.y", "b"), Date(0), "<i@x>")
        assertFalse(s, s.contains("\r\nBcc:"))
        try { MimeText.bare("a@b.c>\r\nRCPT TO:<x@y.z"); fail() } catch (_: IllegalArgumentException) { }
    }

    @Test fun mailServiceTestsImapThenSmtpAndWipesThePassword() {
        val pw = "app-password-123".toCharArray()
        val net = object : MailNet {
            override fun imap(host: String, port: Int) = MailNet.Conn(server("* OK hi", "A001 OK", "* 3 EXISTS", "A002 OK", "A003 OK bye"), ByteArrayOutputStream(), {})
            override fun smtp(host: String, port: Int, security: SmtpSecurity) = MailNet.Conn(server("220 hi", "250 AUTH PLAIN", "235 ok", "221 bye"), ByteArrayOutputStream(), {})
        }
        val acc = MailAccount("a", "Perso", "me@example.com", "Me", "me@example.com", "imap.example.com", 993, "smtp.example.com", 465, SmtpSecurity.SSL, "vault:connect/mail.a")
        assertEquals(3, MailService(net) { pw }.test(acc))
        assertTrue(pw.all { it == '\u0000' })
    }
}
