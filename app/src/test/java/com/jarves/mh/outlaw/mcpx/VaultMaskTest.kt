package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.vault.InMemorySecretVault
import com.jarves.mh.outlaw.vault.MissingSecretException
import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.outlaw.vault.VaultHeaders
import com.jarves.mh.outlaw.vault.VaultMask
import com.jarves.mh.outlaw.vault.lastFour
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.URLEncoder
import java.util.Base64

class VaultMaskTest {
    private val secret = "tok+live/9x8y7z6w5v4u3t2s1r0q=AbCd"

    @Before fun setUp() = VaultMask.clearForTest()
    @After fun tearDown() = VaultMask.clearForTest()

    @Test fun masksExactBase64AndUrlEncodedForms() {
        VaultMask.remember(secret)
        val b64 = Base64.getEncoder().encodeToString(secret.toByteArray())
        val url = URLEncoder.encode(secret, "UTF-8")
        val out = VaultMask.maskKnown("a=$secret b=$b64 c=$url")
        assertFalse(out.contains(secret)); assertFalse(out.contains(b64)); assertFalse(out.contains(url))
        assertEquals(3, Regex(VaultMask.MASK).findAll(out).count())
    }

    @Test fun streamMasksASecretSplitAcrossChunks() {
        VaultMask.remember(secret)
        val s = VaultMask.Stream()
        val text = "data: {\"echo\":\"Bearer $secret\"}\n\n"
        val emitted = StringBuilder()
        text.chunked(5).forEach { emitted.append(s.feed(it)) }
        emitted.append(s.flush())
        assertFalse(emitted.contains(secret))
        assertTrue(emitted.contains("Bearer " + VaultMask.MASK))
    }

    @Test fun vaultStoreZeroFillsAndRegistersAndHeadersResolveAtTheEdgeOnly() {
        val v = InMemorySecretVault { 1L }
        val input = secret.toCharArray()
        val h = v.store("outlaw.mcp", "remote.higgsfield", "Higgsfield", input, "Higgsfield")
        assertTrue(input.all { it == '\u0000' })
        assertTrue(VaultMask.containsKnown(secret))
        assertEquals("AbCd", v.lastFour(h))
        val headers = mapOf("Authorization" to "Bearer $h", "Accept" to "x")
        assertEquals(mapOf("Authorization" to "Bearer $secret", "Accept" to "x"), VaultHeaders.resolve(headers, v))
        v.remove(h)
        assertNull(v.resolve(h))
        val missing = runCatching { VaultHeaders.resolve(headers, v) }.exceptionOrNull()
        assertTrue(missing is MissingSecretException)
        assertFalse(missing!!.message!!.contains(secret))
        assertEquals(SecretHandle.of("outlaw.mcp", "remote.higgsfield"), h)
    }
}
