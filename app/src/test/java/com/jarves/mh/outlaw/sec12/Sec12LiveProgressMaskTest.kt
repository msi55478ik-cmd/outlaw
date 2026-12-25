package com.jarves.mh.outlaw.sec12

import com.jarves.mh.outlaw.agent.NativeRunFactory
import com.jarves.mh.outlaw.agent.OutlawRuntimeBridge
import com.jarves.mh.outlaw.vault.VaultMask
import com.jarves.mh.model.RuntimeEvent
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** SEC12 (RV-MCPX S-9): a vault value a shell command echoes never reaches the live « sortie en direct » line. */
class Sec12LiveProgressMaskTest {
    private val secret = "Cacao#Ebrie-2026!" // no pattern the generic redaction knows: only the vault mask catches it
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Before fun setUp() { VaultMask.clearForTest(); VaultMask.remember(secret) }
    @After fun tearDown() { VaultMask.clearForTest(); scope.cancel() }

    private fun lines(vararg chunks: String): List<String> {
        val bridge = OutlawRuntimeBridge(scope = scope, factory = NativeRunFactory { _, _, _, _, _, _, _ -> error("unused") }, answers = { _, _ -> true })
        val got = Collections.synchronizedList(mutableListOf<String>())
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { if (it is RuntimeEvent.ToolProgress) got += it.toString() } }
        chunks.forEach { bridge.toolProgress("run-1", "call-1", it) }
        job.cancel()
        return got.toList()
    }

    private fun assertNoPiece(lines: List<String>) {
        assertTrue("a progress line is emitted", lines.isNotEmpty())
        for (l in lines) {
            assertFalse("whole secret leaked: $l", l.contains(secret))
            for (k in VaultMask.PARTIAL_MIN until secret.length) {
                assertFalse("secret head leaked ($k): $l", l.contains(secret.substring(0, k) + "\n") || l.trimEnd().endsWith(secret.substring(0, k)))
            }
        }
    }

    @Test fun anEchoedVaultValueIsMaskedInTheLiveLine() {
        // Bare echo: no key name the generic redaction knows, so only the vault mask can hide it (and must show « ‹secret› »).
        val l = lines("echo $secret\n")
        assertNoPiece(l)
        assertTrue("vault mask shown: ${l.single()}", l.single().contains(VaultMask.MASK))
    }

    @Test fun aKeyedEchoLeaksNoPieceEither() {
        // « TOKEN=… »: the generic keyed redaction runs after the vault mask and replaces it with its own marker; no piece leaks.
        assertNoPiece(lines("export TOKEN=$secret\n"))
    }

    @Test fun theLastCharactersWindowNeverShowsTheTailOfACutSecret() {
        val l = lines(secret + "y".repeat(OutlawRuntimeBridge.PROGRESS_CHARS - 6))
        val tail = secret.takeLast(6)
        assertFalse("cut secret tail leaked: ${l.single()}", l.single().contains(tail))
    }

    @Test fun aSecretSplitAcrossTwoChunksShowsNoPiece() {
        val cut = secret.length / 2
        val l = lines("token: " + secret.substring(0, cut), secret.substring(cut) + " ok")
        assertNoPiece(l)
        assertFalse(l.any { it.contains(secret.substring(cut)) })
    }
}
