package com.jarves.mh.runtime.mausbot

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** ENG-M3 (RV-ENGM MUST-1): the session-less allow-list patch, its exact-once edits and its second sha256 pin. */
class MausBotPatchTest {
    private val hex64 = Regex("^[0-9a-f]{64}$")

    /** What another app on the phone must no longer reach without a session (RV-ENGM MUST-1). */
    private val dropped = listOf(
        "GET" to "/api/bots",
        "GET" to "/api/threads/t-1/messages",
        "GET" to "/api/attachments/a.png",
        "POST" to "/api/bots/b-1/tasks",
        "POST" to "/api/bots/b-1/messages/guarded",
        "GET" to "/api/bots/b-1/requests/r-1",
        "POST" to "/api/bots/b-1/requests/r-1/interrupt",
        "DELETE" to "/api/bots/b-1/queue/q-1",
        "POST" to "/api/threads/t-1/respond",
        "POST" to "/api/testing/internal-capability",
    )

    @Test fun patchedAllowListsDropEveryDataAndActionRoute() {
        for (block in listOf(MausBotPatch.INDEX_ALLOW_PATCHED, MausBotPatch.AUTH_ALLOW_PATCHED)) {
            val rules = MausBotPatch.allowRegexes(block)
            assertEquals(5, rules.size)
            for ((_, path) in dropped) assertTrue("still allowed: $path", rules.none { it.containsMatchIn(path) })
            for (kept in MausBotPatch.SESSIONLESS_KEPT) assertTrue("lost: $kept", rules.any { it.containsMatchIn(if (kept.endsWith("/")) kept + "x" else kept) })
        }
    }

    @Test fun theUpstreamListsReallyAllowedThoseRoutes_soTheTestAboveBites() {
        for (block in listOf(MausBotPatch.INDEX_ALLOW_ORIGINAL, MausBotPatch.AUTH_ALLOW_ORIGINAL)) {
            val rules = MausBotPatch.allowRegexes(block)
            assertEquals(15, rules.size)
            for ((_, path) in dropped) assertTrue("upstream did not allow $path", rules.any { it.containsMatchIn(path) })
        }
    }

    @Test fun bothFilesArePinnedTwice_andTheIndexAlsoEchoesTheNonce() {
        assertEquals(listOf("dist-server/index.js", "dist-server/server/request-auth.js"), MausBotPatch.FILES.map { it.path })
        MausBotPatch.FILES.forEach {
            assertTrue(hex64.matches(it.originalSha256)); assertTrue(hex64.matches(it.patchedSha256))
            assertNotEquals(it.originalSha256, it.patchedSha256)
        }
        assertTrue(MausBotPatch.INDEX_HEALTH_PATCHED.contains("process.env.${MausBotStartChecks.NONCE_ENV}"))
        assertTrue(MausBotPatch.INDEX.edits.any { it.patched == MausBotPatch.INDEX_HEALTH_PATCHED })
    }

    /** 0.2.5 item 7 (OPENMAUSBOT_ANALYSE §11.1): MausBot 0.1.144, whose server bundle is minified — same 15 → 5 rules. */
    @Test fun pinnedTo0144_minifiedBundle() {
        assertEquals("0.1.144", MausBotPins.VERSION)
        assertTrue(MausBotPins.PACKAGE_URL.endsWith("/openmausbot-0.1.144.tgz"))
        assertEquals("ce76ff384d053fa22e138cd8b8c9094bffabe62e902e9a8db427f88d2e35f39b", MausBotPins.PACKAGE_SHA256)
        assertEquals(18_452_101L, MausBotPins.PACKAGE_BYTES)
        assertTrue("minified: no space after « path: »", MausBotPatch.INDEX_ALLOW_ORIGINAL.startsWith("SERVICE_ALLOW=[{methods:"))
        assertEquals(15, MausBotPatch.allowRegexes(MausBotPatch.INDEX_ALLOW_ORIGINAL).size)
        assertEquals(5, MausBotPatch.allowRegexes(MausBotPatch.INDEX_ALLOW_PATCHED).size)
        assertEquals("311abcedad62220d00970d627a5ab82bf2ed069b6749d6708c08137bce1c091d", MausBotPatch.INDEX.originalSha256)
        assertEquals("cd36862b2bf1d1481521e175fecfcc51139efba7bb4fe63f74ee1e5bc3a4b3e1", MausBotPatch.REQUEST_AUTH.originalSha256)
    }

    @Test fun applyReplacesEachEditExactlyOnce() {
        val text = "head\n" + MausBotPatch.INDEX_ALLOW_ORIGINAL + "mid\n" + MausBotPatch.INDEX_HEALTH_ORIGINAL + "tail"
        val out = String(MausBotPatch.apply(text.toByteArray(), MausBotPatch.INDEX))
        assertEquals("head\n" + MausBotPatch.INDEX_ALLOW_PATCHED + "mid\n" + MausBotPatch.INDEX_HEALTH_PATCHED + "tail", out)
    }

    @Test fun applyRefusesAMissingOrDuplicatedEdit() {
        val missing = "head\n" + MausBotPatch.INDEX_ALLOW_ORIGINAL + "tail"
        assertThrows { MausBotPatch.apply(missing.toByteArray(), MausBotPatch.INDEX) }
        val twice = MausBotPatch.AUTH_ALLOW_ORIGINAL + MausBotPatch.AUTH_ALLOW_ORIGINAL
        assertThrows { MausBotPatch.apply(twice.toByteArray(), MausBotPatch.REQUEST_AUTH) }
    }

    @Test fun patchInPlaceRefusesAFileThatIsNotThePinnedOriginal_andVerifyFailsClosed() {
        val root = Files.createTempDirectory("omb").toFile()
        try {
            val auth = File(root, "dist-server/server/request-auth.js").apply { parentFile!!.mkdirs(); writeText(MausBotPatch.AUTH_ALLOW_ORIGINAL) }
            File(root, "dist-server/index.js").writeText(MausBotPatch.INDEX_ALLOW_ORIGINAL + MausBotPatch.INDEX_HEALTH_ORIGINAL)
            val before = auth.readBytes()
            assertThrows { MausBotPatch.patchInPlace(root) }
            assertArrayEquals(before, auth.readBytes())
            assertFalse(MausBotPatch.verify(root))
            assertFalse(MausBotPatch.verify(File(root, "absent")))
        } finally { root.deleteRecursively() }
    }

    @Test fun byteSearchFindsOnlyWholeMatches() {
        val hay = "abcabd".toByteArray()
        assertEquals(3, MausBotPatch.indexOf(hay, "abd".toByteArray(), 0))
        assertEquals(-1, MausBotPatch.indexOf(hay, "abe".toByteArray(), 0))
        assertEquals(-1, MausBotPatch.indexOf(hay, "abc".toByteArray(), 1))
    }

    private fun assertThrows(block: () -> Unit) {
        try { block(); fail("expected a refusal") } catch (expected: MausBotPatch.PatchException) { assertTrue(expected.message != null) }
    }
}
