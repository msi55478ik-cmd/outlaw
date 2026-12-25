package com.jarves.mh.harness

import com.jarves.mh.model.PhoneNetworkCut
import com.jarves.mh.model.StopReason
import com.jarves.mh.runtime.ANTIGRAVITY_PHONE_NETWORK_ERROR
import com.jarves.mh.runtime.antigravityFailure
import com.jarves.mh.session.AgyDropRecovery
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v2j (Guest 2026-10-25 10:30Z): ECONNABORTED / ECONNRESET / EPIPE are « réseau du téléphone », in every engine path and locale. */
class PhoneNetworkCutTest {
    private val guest = "agent executor error: generating and executing: request failed: Post \"https://daily-cloudcode-pa.googleapis.com/v1internal:streamGenerateContent?…\": " +
        "write tcp 10.137.241.64:60060->172.217.115.4:443: write: software caused connection abort"

    @Test fun theThreeErrnosInGosAndCsWords() {
        listOf(
            guest,
            "read tcp [2c0f:…]:56710->[2001:4860:…]:443: read: software caused connection abort",
            "read tcp 10.0.2.15:43120->142.250.184.170:443: read: connection reset by peer",
            "write tcp 10.0.2.15:43120->142.250.184.170:443: write: broken pipe",
            "java.net.SocketException: Connection reset",
            "java.net.SocketException: Broken pipe (Write failed)",
            "sendto failed: EPIPE (Broken pipe)",
            "recvfrom failed: ECONNRESET (Connection reset by peer)",
            "write failed: ECONNABORTED (Software caused connection abort)",
        ).forEach { raw ->
            assertTrue(raw, PhoneNetworkCut.matches(raw))
            assertEquals(raw, StopReason.PHONE_NETWORK, StopReasons.classify(raw))
        }
    }

    @Test fun notTheseCuts_keepTheirClass() {
        assertFalse(PhoneNetworkCut.matches("dial tcp: lookup cloudcode-pa.googleapis.com: no such host"))
        assertFalse("a word that merely contains the letters", PhoneNetworkCut.matches("epipeline failed"))
        assertEquals(StopReason.NETWORK, StopReasons.classify("dial tcp 142.250.184.170:443: connect: no route to host"))
        assertEquals(StopReason.UNREACHABLE, StopReasons.classify("Antigravity could not reach Google. Check your internet or DNS connection, then try again."))
        assertEquals(StopReason.AUTH, StopReasons.classify("Please sign in. connection reset by peer"))
        assertEquals(StopReason.TIMEOUT, StopReasons.classify("context deadline exceeded"))
    }

    @Test fun agyFailure_isThePhonesNetwork_andIsRetriedLikeANetworkDrop() {
        val f = antigravityFailure(guest)
        assertEquals(StopReason.PHONE_NETWORK, f.reason)
        assertEquals(ANTIGRAVITY_PHONE_NETWORK_ERROR, f.message)
        assertTrue(f.raw.contains(":60060->"))
        // Re-thrown through a check, the English sentence keeps its class.
        assertEquals(StopReason.PHONE_NETWORK, antigravityFailure(ANTIGRAVITY_PHONE_NETWORK_ERROR).reason)
        // A blank result whose log says the phone cut the line.
        assertEquals(StopReason.PHONE_NETWORK, antigravityFailure("", "E1025 10:30:00 $guest").reason)
        assertTrue(StopReason.PHONE_NETWORK in AgyDropRecovery.NETWORK_STOPS)
        assertTrue(StopReason.PHONE_NETWORK in AgyDropRecovery.DROPPED)
        assertTrue(com.jarves.mh.outlaw.run.ResumePolicy.isNetworkDrop(StopReason.PHONE_NETWORK))
    }

    @Test fun theNativeEngineSaysItToo() {
        val map = com.jarves.mh.outlaw.core.EngineEventMapping
        val net = com.jarves.mh.outlaw.core.ProviderErrorKind.NETWORK
        assertEquals(StopReason.PHONE_NETWORK, map.stopReasonFor(net, "java.net.SocketException: Software caused connection abort"))
        assertEquals(StopReason.NETWORK, map.stopReasonFor(net, "java.net.UnknownHostException: api.anthropic.com"))
        assertEquals(StopReason.NETWORK, map.stopReasonFor(com.jarves.mh.outlaw.core.ProviderErrorKind.RATE_LIMIT, "connection reset"))
    }

    @Test fun theMessageExistsInAllSevenLocales_inGuestsWords() {
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val texts = listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh").associateWith { dir ->
            val xml = File(res, "$dir/strings_v2j.xml").readText()
            Regex("""<string name="v2j_stop_phone_network">([^<]+)</string>""").find(xml)?.groupValues?.get(1).orEmpty()
        }
        texts.forEach { (dir, t) -> assertTrue("$dir: $t", t.isNotBlank() && t.contains("Wi-Fi") && t.contains("4G")) }
        assertEquals("Le réseau du téléphone a coupé la connexion — réessaie, ou bascule Wi-Fi/4G.", texts["values-fr"])
        assertEquals(7, texts.values.toSet().size)
    }
}
