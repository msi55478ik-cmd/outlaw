package com.jarves.mh.ui.approval

import com.jarves.mh.hooks.ActionKind
import com.jarves.mh.tools.ApprovalKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OUTLAW 0.2.2 B: the approval card's words (Guest 2026-11-03: « L'agent veut utiliser un outil », « Risque moyen » and a
 * raw path are gone). One specific question per kind, a grey detail that is a name or a host only, « Sensible » only for
 * payments, sends and secrets, and « Toujours pour ce projet » never for payments or sends.
 */
class V022BApprovalSentenceTest {
    private val S = ApprovalSentence

    @Test fun eachKindHasItsOwnPlainQuestion() {
        val rm = S.of("run_command", ApprovalKind.COMMAND, "rm /root/a.txt /root/b.txt /root/c.txt", ActionKind.DELETE_OUTSIDE, canAlways = true)
        assertEquals(ApprovalSentence.What.DELETE_OUTSIDE, rm.what); assertEquals(3, rm.count); assertFalse(rm.sensitive)
        val mail = S.of("mcp__gmail__send_email", ApprovalKind.OTHER, "to: lea@example.com", ActionKind.SEND, canAlways = true)
        assertEquals(ApprovalSentence.What.SEND_MAIL, mail.what); assertEquals("lea@example.com", mail.subject); assertTrue(mail.sensitive); assertFalse(mail.alwaysOffered)
        val slack = S.of("slack_post_message", ApprovalKind.OTHER, "", ActionKind.SEND, canAlways = true)
        assertEquals(ApprovalSentence.What.SEND_VIA, slack.what); assertEquals("Slack", slack.subject)
        val pay = S.of("stripe_create_payment", ApprovalKind.OTHER, "https://api.stripe.com/v1/charges", ActionKind.PAYMENT, canAlways = true)
        assertEquals(ApprovalSentence.What.PAY, pay.what); assertTrue(pay.sensitive); assertFalse(pay.alwaysOffered); assertEquals("api.stripe.com", pay.detail)
        val net = S.of("run_command", ApprovalKind.COMMAND, "curl -H 'X: 1' https://api.github.com/user", ActionKind.NETWORK, canAlways = true)
        assertEquals(ApprovalSentence.What.NETWORK_HOST, net.what); assertEquals("api.github.com", net.subject); assertFalse("the network is never remembered", net.alwaysOffered)
        val inst = S.of("run_command", ApprovalKind.COMMAND, "npm install lodash", ActionKind.INSTALL_IN_PROOT, canAlways = true)
        assertEquals(ApprovalSentence.What.INSTALL, inst.what); assertEquals("lodash", inst.subject)
        val cmd = S.of("run_command", ApprovalKind.COMMAND, "npm run deploy --prod", ActionKind.OTHER, canAlways = false)
        assertEquals(ApprovalSentence.What.COMMAND, cmd.what); assertEquals("npm run deploy", cmd.subject)
        val outside = S.of("write_to_file", ApprovalKind.FILE_EDIT, "/root/.bashrc", ActionKind.WRITE_OUTSIDE_PROJECT, canAlways = true)
        assertEquals(ApprovalSentence.What.WRITE_OUTSIDE, outside.what); assertEquals(".bashrc", outside.detail)
        val key = S.of("request_secret", ApprovalKind.OTHER, "OPENAI_API_KEY", ActionKind.VAULT_READ, canAlways = true)
        assertEquals(ApprovalSentence.What.SECRET, key.what); assertTrue(key.sensitive); assertEquals("OPENAI_API_KEY", key.detail)
        val push = S.of("run_command", ApprovalKind.COMMAND, "git push origin main", ActionKind.GIT_PUSH, canAlways = true)
        assertEquals(ApprovalSentence.What.PUSH, push.what)
    }

    @Test fun neverTheWordToolNorARawWorkspacePath() {
        val photo = S.of("look_at", ApprovalKind.OTHER, "/workspace/quiet-lovelace/.outlaw/attachments/c7/IMG-0048.jpg", ActionKind.OTHER, canAlways = false)
        assertEquals("IMG-0048.jpg", photo.detail)
        assertFalse(photo.detail!!.contains("/workspace"))
        // The full path is only behind « Détails ».
        assertTrue(photo.full.startsWith("/workspace/"))
    }

    @Test fun everyWhatHasWords() {
        for (w in ApprovalSentence.What.entries) if (w != ApprovalSentence.What.DELETE_OUTSIDE) assertTrue("$w", S.titleRes(w) != 0)
        assertTrue(S.DELETE_OUTSIDE_PLURAL != 0)
    }

    @Test fun programOfKeepsTheSubCommandOnly() {
        assertEquals("git push", S.programOf("git push --force origin main"))
        assertEquals("python3", S.programOf("python3 scripts/x.py"))
        assertEquals("npm run build", S.programOf("npm run build"))
    }
}
