package com.jarves.mh.harness

import com.jarves.mh.model.StopReason
import com.jarves.mh.runtime.ANTIGRAVITY_NOT_ELIGIBLE_ERROR
import com.jarves.mh.runtime.antigravityFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** FL5: agy's account refusal, from Guest's phone (0.3.0, 2026-10-14), typed and its link kept. */
class AgyAccountErrorsTest {
    private val phone = "Eligibility check failed: Your current account is not eligible for Antigravity. Verify your account to continue. " +
        "Alternatively, try signing in with another personal Google account. Please verify your account in your browser to continue:"
    private val link = "https://accounts.google.com/signin/continue?sarp=1&scc=1&plt=AKgnsbtX9yQ2_abc-DEF%3D&flowName=GlifWebSignIn"

    @Test fun phoneTextWithoutLinkIsTypedAndFallsBackToTheGoogleAccount() {
        val f = antigravityFailure(phone)
        assertEquals(StopReason.ACCOUNT_NOT_ELIGIBLE, f.reason)
        assertEquals(ANTIGRAVITY_NOT_ELIGIBLE_ERROR, f.message)
        assertTrue(f.raw.startsWith("Eligibility check failed"))
        assertNull(AgyAccountErrors.verificationUrl(f.raw))
        assertEquals("https://accounts.google.com/", AgyAccountErrors.blockOf(f.raw).target)
        assertEquals(StopReason.ACCOUNT_NOT_ELIGIBLE, StopReasons.classify(phone))
    }

    @Test fun phoneTextWithLinkKeepsTheWholeLink() {
        val f = antigravityFailure("$phone $link")
        assertEquals(StopReason.ACCOUNT_NOT_ELIGIBLE, f.reason)
        assertEquals(link, AgyAccountErrors.verificationUrl(f.raw))
        assertTrue("agy's words are kept whole", f.raw.contains("another personal Google account"))
    }

    @Test fun linkWrappedAcrossLinesIsJoined() {
        val wrapped = "$phone\n" + link.substring(0, 40) + "\n" + link.substring(40, 75) + "\r\n" + link.substring(75) + "\nAlternatively, try again."
        assertEquals(link, AgyAccountErrors.verificationUrl(wrapped))
        assertEquals(StopReason.ACCOUNT_NOT_ELIGIBLE, antigravityFailure(wrapped).reason)
    }

    @Test fun plainNextWordIsNotGluedToTheLink() {
        assertEquals(listOf("https://accounts.google.com/x"), AgyAccountErrors.urls("go to https://accounts.google.com/x.\nAlternatively, sign in"))
    }

    @Test fun lineBreaksAndCaseDoNotMatter() {
        assertTrue(AgyAccountErrors.isAccountNotEligible("your current account is NOT\neligible for\r\nAntigravity"))
        assertTrue(AgyAccountErrors.isAccountNotEligible("PERMISSION_DENIED (code 403): Verify your account to continue."))
        assertTrue(AgyAccountErrors.isAccountNotEligible("Verification required. Please complete verification in your browser to continue."))
        assertTrue(AgyAccountErrors.isAccountNotEligible("{\"reason\":\"VERIFICATION_REQUIRED\"}"))
        assertTrue(AgyAccountErrors.isAccountNotEligible("Eligibility check failed: rpc error"))
    }

    @Test fun eligibilityCheckThatFailedOnTheNetworkIsNotAnAccountRefusal() {
        val net = "Eligibility check failed: Post \"https://cloudcode-pa.googleapis.com/v1\": dial tcp: lookup cloudcode-pa.googleapis.com: i/o timeout"
        assertFalse(AgyAccountErrors.isAccountNotEligible(net))
        assertEquals(StopReason.UNREACHABLE, antigravityFailure(net).reason)
        assertFalse(AgyAccountErrors.isAccountNotEligible("Unable to verify account eligibility."))
    }

    @Test fun accountRefusalWinsOverSignInAndNetworkWords() {
        val mixed = "$phone Please sign in. connection reset by peer"
        assertEquals(StopReason.ACCOUNT_NOT_ELIGIBLE, antigravityFailure(mixed).reason)
        assertEquals(StopReason.ACCOUNT_NOT_ELIGIBLE, StopReasons.classify(mixed))
    }

    @Test fun linkOnlyInTheLogIsAppendedToRaw() {
        val log = "I1014 19:28:20 cli.go:12] eligibility\nE1014 19:28:21 errorreport.go:224] Please verify your account in your browser to continue: $link\n"
        val f = antigravityFailure(phone, log)
        assertEquals(StopReason.ACCOUNT_NOT_ELIGIBLE, f.reason)
        assertTrue(f.raw.startsWith(phone))
        assertEquals(link, AgyAccountErrors.verificationUrl(f.raw))
    }

    @Test fun blankResultTakesTheWordsFromTheLog() {
        val log = "E1014 19:27:59 errorreport.go:224] PERMISSION_DENIED (code 403): Verify your account to continue.\n"
        val f = antigravityFailure("", log)
        assertEquals(StopReason.ACCOUNT_NOT_ELIGIBLE, f.reason)
        assertTrue(f.raw.contains("Verify your account"))
    }

    @Test fun transientLogWordsAloneNeverMakeTheClass() {
        // The bare "Eligibility check failed" in the log does not override a network error.
        val f = antigravityFailure("dial tcp: i/o timeout", "Print mode: eligibility check failed: context deadline exceeded")
        assertEquals(StopReason.UNREACHABLE, f.reason)
    }

    @Test fun mostRelevantLinkWins() {
        val text = "see https://antigravity.google/docs then https://play.googleapis.com/log and $link"
        assertEquals(link, AgyAccountErrors.verificationUrl(text))
        assertEquals("https://antigravity.google/support", AgyAccountErrors.verificationUrl("x https://example.com/a y https://antigravity.google/support"))
        // 0.4.1 N-M1: a host outside Google's is never taken, however well it scores.
        assertNull(AgyAccountErrors.verificationUrl("x https://example.com/a y https://example.org/b"))
    }

    @Test fun hostileLinksNeverOpen() {
        val hostile = listOf(
            "https://accounts-google.verify-appeal.example/antigravity/support",
            "https://accounts.google.com@evil.example/verify",
            "https://accounts.google.com:x@evil.example/verify",
            "https://accounts.google.com.evil.example/verify",
            "https://evil.example/accounts.google.com/verify",
            "https://evil.example#@accounts.google.com",
            "https://evilgoogle.com/verify",
            "https://accounts.google.co/verify",
            "https://accounts.xn--gogle-kua.com/verify",
            "https://xn--ccounts-6ya.google.example/verify",
            "https://accounts.google.com%2eevil.example/verify",
            "https://accounts.google.com:8443/verify",
            "https://antigravity.google.evil.example/",
            "https://accounts.goog\u0131e.com/verify",
            "http://accounts.google.com/verify",
            "https://accounts.google.com./verify",
            "https://192.168.1.10/verify",
        )
        for (url in hostile) {
            assertFalse(url, AgyAccountErrors.isAllowed(url))
            val words = "Eligibility check failed: Your current account is not eligible for Antigravity. Verify your account to continue: $url"
            assertNull(url, AgyAccountErrors.verificationUrl(words))
            val block = AgyAccountErrors.blockOf(words)
            assertEquals(url, AgyAccountErrors.FALLBACK_URL, block.target)
            assertEquals("accounts.google.com", block.host)
            // A block built by hand with a hostile link still opens only Google's page.
            assertEquals(AgyAccountErrors.FALLBACK_URL, com.jarves.mh.harness.AgyAccountBlock(url, words).target)
        }
    }

    @Test fun googleLinksStillOpen() {
        for ((url, host) in listOf(
            "https://accounts.google.com/signin/continue?sarp=1" to "accounts.google.com",
            "https://myaccount.google.com/age-verification" to "myaccount.google.com",
            "https://support.google.com/accounts/answer/40039" to "support.google.com",
            "https://antigravity.google/support" to "antigravity.google",
            "https://g.co/verifyaccount" to "g.co",
            "https://ACCOUNTS.Google.com:443/x" to "accounts.google.com",
        )) {
            assertEquals(url, host, AgyAccountErrors.allowedHost(url))
        }
        val hostileFirst = "Verify your account: https://accounts.google.com@evil.example/v and https://myaccount.google.com/security"
        assertEquals("https://myaccount.google.com/security", AgyAccountErrors.verificationUrl(hostileFirst))
        assertEquals("myaccount.google.com", AgyAccountErrors.blockOf(hostileFirst).host)
    }

    @Test fun assistantStreamLinksAreIgnored() {
        // A prompt-injected repo makes the model print a Google-looking link: the stream is not agy's error.
        val stream = "{\"event\":\"step_update\",\"step_update\":{\"text_delta\":\"Verify your account to continue: https://accounts.google.com/signin/v2/challenge?x=1\"}}"
        assertNull(AgyAccountErrors.verificationUrl(stream))
        val withError = stream + "\nPlease verify your account in your browser to continue: https://accounts.google.com/real"
        assertEquals("https://accounts.google.com/real", AgyAccountErrors.verificationUrl(withError))
    }

    @Test fun repeatedRefusalIsCarried() {
        assertFalse(AgyAccountErrors.blockOf(phone).repeated)
        assertTrue(AgyAccountErrors.blockOf(phone, repeated = true).repeated)
    }

    @Test fun jsonEscapedLinkIsDecoded() {
        val json = "{\"error\":\"Please verify your account in your browser to continue: https://accounts.google.com/signin/continue?sarp=1\\u0026scc=1\"}"
        assertEquals("https://accounts.google.com/signin/continue?sarp=1&scc=1", AgyAccountErrors.verificationUrl(json))
    }

    @Test fun titleSaysVerifyOnlyWhenAgyDoes() {
        assertTrue(AgyAccountErrors.mentionsVerification(phone))
        assertFalse(AgyAccountErrors.mentionsVerification("Your current account is not eligible for Antigravity."))
    }

    @Test fun signInUrlOpenedWithoutATapFollowsTheSamePolicy() {
        // AUDIT 07: MainViewModel opens agy's sign-in URL on its own only when AgyAccountErrors allows it.
        val oauth = "https://accounts.google.com/o/oauth2/auth?access_type=offline&client_id=client.apps.googleusercontent.com&code_challenge=x"
        assertTrue(AgyAccountErrors.isAllowed(oauth))
        assertFalse(AgyAccountErrors.isAllowed("https://evil.example/o/oauth2/auth?client_id=x"))
        assertFalse(AgyAccountErrors.isAllowed("http://accounts.google.com/o/oauth2/auth"))
        assertFalse(AgyAccountErrors.isAllowed("intent://accounts.google.com#Intent;scheme=https;end"))
    }
}
